// Licensed to the Apache Software Foundation (ASF) under one
// or more contributor license agreements.  See the NOTICE file
// distributed with this work for additional information
// regarding copyright ownership.  The ASF licenses this file
// to you under the Apache License, Version 2.0 (the
// "License"); you may not use this file except in compliance
// with the License.  You may obtain a copy of the License at
//
//   http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing,
// software distributed under the License is distributed on an
// "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
// KIND, either express or implied.  See the License for the
// specific language governing permissions and limitations
// under the License.
package com.cloud.vm.observation;

import java.io.IOException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import javax.inject.Inject;

import org.apache.cloudstack.framework.config.ConfigKey;
import org.apache.cloudstack.framework.config.Configurable;
import org.apache.cloudstack.utils.identity.ManagementServerNode;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.cloud.agent.AgentManager;
import com.cloud.agent.api.Answer;
import com.cloud.agent.api.GetVmObservationBatchAnswer;
import com.cloud.agent.api.GetVmObservationBatchCommand;
import com.cloud.exception.AgentUnavailableException;
import com.cloud.exception.OperationTimedoutException;
import com.cloud.host.DetailVO;
import com.cloud.host.Host;
import com.cloud.host.HostVO;
import com.cloud.host.Status;
import com.cloud.host.dao.HostDao;
import com.cloud.host.dao.HostDetailsDao;
import com.cloud.hypervisor.Hypervisor.HypervisorType;
import com.cloud.utils.component.ManagerBase;
import com.cloud.utils.concurrency.NamedThreadFactory;
import com.cloud.utils.db.GlobalLock;
import com.cloud.utils.db.Transaction;
import com.cloud.utils.db.TransactionCallback;
import com.cloud.vm.dao.VmObservationDao;
import com.cloud.vm.dao.VmObservationDao.Target;
import com.cloud.vm.observation.VmObservationPage.Sample;

public class VmObservationServiceImpl extends ManagerBase implements VmObservationService, Configurable {
    private static final Logger LOGGER = LogManager.getLogger(VmObservationServiceImpl.class);
    public static final ConfigKey<Boolean> ENABLED = new ConfigKey<>("Advanced", Boolean.class,
            "vm.observation.enabled", "false", "Collect read-only KVM VM observations from explicitly enabled hosts.", true);
    public static final ConfigKey<String> HOST_IDS = new ConfigKey<>("Advanced", String.class,
            "vm.observation.host.ids", "", "Comma-separated host database IDs. Empty or malformed lists allow no agents.", true);
    public static final ConfigKey<Integer> STALE_SECONDS = new ConfigKey<>("Advanced", Integer.class,
            "vm.observation.stale.seconds", "150", "Maximum usable age of a VM observation in seconds.", true);
    private static final int MAX_PAGES = 4;

    @Inject
    private VmObservationDao dao;
    @Inject
    private HostDao hostDao;
    @Inject
    private HostDetailsDao hostDetailsDao;
    @Inject
    private AgentManager agentManager;

    private final VmObservationState observations = new VmObservationState(new VmObservationEvents());
    private final Set<Long> active = ConcurrentHashMap.newKeySet();
    private final Map<Long, Cursor> cursors = new ConcurrentHashMap<>();
    private ScheduledExecutorService scheduler;
    private ExecutorService workers;

    // Losing this process-local cursor only causes a replay of unacknowledged
    // pages. A per-VM high watermark can never acknowledge a whole host page.
    private static final class Cursor {
        final long hostRevision;
        final String epoch;
        final long sequence;
        final long skipped;

        Cursor(long hostRevision, String epoch, long sequence, long skipped) {
            this.hostRevision = hostRevision;
            this.epoch = epoch;
            this.sequence = sequence;
            this.skipped = skipped;
        }
    }

    @Override
    public ConfigKey<?>[] getConfigKeys() {
        return new ConfigKey<?>[] {ENABLED, HOST_IDS, STALE_SECONDS};
    }

    @Override
    public String getConfigComponentName() {
        return VmObservationServiceImpl.class.getSimpleName();
    }

    @Override
    public boolean isEnabled() {
        return Boolean.TRUE.equals(ENABLED.value());
    }

    static Set<Long> parseHosts(String value) {
        Set<Long> result = new LinkedHashSet<>();
        if (value != null && !value.isBlank()) {
            for (String token : value.split(",", -1)) {
                String id = token.trim();
                if (!id.matches("[1-9][0-9]{0,17}")) {
                    return Collections.emptySet();
                }
                result.add(Long.valueOf(id));
            }
        }
        return result;
    }

    Set<Long> allowedHosts() {
        return isEnabled() ? parseHosts(HOST_IDS.value()) : Collections.emptySet();
    }

    long ttl() {
        Integer seconds = STALE_SECONDS.value();
        return TimeUnit.SECONDS.toMillis(seconds != null && seconds > 0 ? seconds : 150);
    }

    <T> T inTransaction(Supplier<T> work) {
        return Transaction.execute((TransactionCallback<T>) status -> work.get());
    }

    @Override
    public Map<Long, Map<String, Object>> listSummaries(Map<Long, Long> authorizedOwners, boolean detailed, boolean admin) {
        if (authorizedOwners == null || authorizedOwners.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<Long, Map<String, Object>> result = new LinkedHashMap<>();
        Set<Long> hosts = allowedHosts();
        if (hosts.isEmpty()) {
            authorizedOwners.keySet().forEach(id -> result.put(id, Map.of("availability", "DISABLED")));
            return result;
        }
        try {
            long now = System.currentTimeMillis();
            long stale = ttl();
            for (Target target : inTransaction(() -> dao.summaries(authorizedOwners, GetVmObservationBatchCommand.CAPABILITY,
                    GetVmObservationBatchCommand.VERSION))) {
                result.put(target.vmId, observations.summary(target, hosts, now, stale, detailed, admin));
            }
        } catch (RuntimeException failed) {
            LOGGER.warn("VM observation summaries unavailable ({})", failed.getClass().getSimpleName());
            result.clear();
            authorizedOwners.keySet().forEach(id -> result.put(id, Map.of("availability", "UNAVAILABLE")));
        }
        return result;
    }

    @Override
    public boolean start() {
        workers = new ThreadPoolExecutor(4, 4, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(64),
                new NamedThreadFactory("VmObservation-Host"), new ThreadPoolExecutor.AbortPolicy());
        scheduler = Executors.newSingleThreadScheduledExecutor(new NamedThreadFactory("VmObservation-Scheduler"));
        scheduler.scheduleWithFixedDelay(this::schedule, 10, 30, TimeUnit.SECONDS);
        return true;
    }

    @Override
    public boolean stop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
        if (workers != null) {
            workers.shutdownNow();
        }
        cursors.clear();
        return true;
    }

    void schedule() {
        try {
            Set<Long> allowed = allowedHosts();
            cursors.keySet().retainAll(allowed);
            for (long host : allowed) {
                if (!active.add(host)) {
                    continue;
                }
                try {
                    workers.execute(() -> {
                        try {
                            collect(host);
                        } catch (Exception e) {
                            Throwable cause = e;
                            while (cause.getCause() != null && cause.getCause() != cause) {
                                cause = cause.getCause();
                            }
                            String code = cause instanceof java.sql.SQLException
                                    ? ((java.sql.SQLException) cause).getSQLState() : cause.getClass().getSimpleName();
                            LOGGER.warn("VM observation collection deferred for host {} ({} / {})", host, e.getClass().getSimpleName(), code);
                        } finally {
                            active.remove(host);
                        }
                    });
                } catch (RejectedExecutionException e) {
                    active.remove(host);
                    LOGGER.warn("VM observation queue full for host {}", host);
                }
            }
        } catch (RuntimeException e) {
            LOGGER.warn("VM observation scheduling deferred ({})", e.getClass().getSimpleName());
        }
    }

    private boolean supported(HostVO host) {
        if (host == null || host.getRemoved() != null || host.getType() != Host.Type.Routing
                || host.getHypervisorType() != HypervisorType.KVM) {
            return false;
        }
        DetailVO capability = hostDetailsDao.findDetail(host.getId(), GetVmObservationBatchCommand.CAPABILITY);
        return capability != null && GetVmObservationBatchCommand.VERSION.equals(capability.getValue());
    }

    long managementId() {
        return ManagementServerNode.getManagementServerId();
    }

    private boolean owner(HostVO host) {
        return host.getStatus() == Status.Up && host.getManagementServerId() != null
                && host.getManagementServerId() == managementId();
    }

    void collect(long hostId) throws AgentUnavailableException, OperationTimedoutException, IOException {
        GlobalLock lock = GlobalLock.getInternLock("VmObservation." + hostId);
        try {
            if (lock.lock(1)) {
                try {
                    poll(hostId);
                } finally {
                    lock.unlock();
                }
            }
        } finally {
            lock.releaseRef();
        }
    }

    void poll(long hostId) throws AgentUnavailableException, OperationTimedoutException, IOException {
        if (!allowedHosts().contains(hostId)) {
            return;
        }
        HostVO host = hostDao.findById(hostId, true);
        if (!supported(host)) {
            cursors.remove(hostId);
            return;
        }
        // Disconnected hosts still require expiry even without incoming samples.
        if (host.getStatus() != Status.Up || owner(host)) {
            expire(hostId);
        }
        if (!owner(host)) {
            cursors.remove(hostId);
            return;
        }
        Cursor cursor = cursors.get(hostId);
        if (cursor == null || cursor.hostRevision != host.getUpdated()) {
            cursor = new Cursor(host.getUpdated(), null, 0, 0);
        }
        for (int attempt = 0; attempt < MAX_PAGES && allowedHosts().contains(hostId); attempt++) {
            GetVmObservationBatchCommand request = new GetVmObservationBatchCommand(cursor.epoch, cursor.sequence);
            request.setWait(5);
            long started = System.nanoTime();
            GetVmObservationBatchAnswer answer;
            VmObservationPage page;
            try {
                Answer raw = agentManager.send(hostId, request);
                if (!(raw instanceof GetVmObservationBatchAnswer) || !raw.getResult()) {
                    unavailable(hostId, cursor.hostRevision);
                    LOGGER.warn("VM observation batch unavailable for host {}", hostId);
                    return;
                }
                answer = (GetVmObservationBatchAnswer) raw;
                page = new VmObservationPage(answer, cursor.epoch, cursor.sequence);
            } catch (AgentUnavailableException | OperationTimedoutException | IOException | IllegalArgumentException failure) {
                unavailable(hostId, cursor.hostRevision);
                throw failure;
            }
            boolean lost = page.gap || answer.getSkipped() > cursor.skipped;
            long transit = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
            long revision = cursor.hostRevision;
            if (!inTransaction(() -> apply(hostId, revision, page, lost, transit))) {
                cursors.remove(hostId);
                return;
            }
            cursor = new Cursor(revision, page.epoch, page.lastSequence, answer.getSkipped());
            cursors.put(hostId, cursor);
            if (page.samples.isEmpty() && page.rejected == 0) {
                return;
            }
        }
    }

    private void unavailable(long hostId, long revision) {
        inTransaction(() -> {
            HostVO locked = hostDao.lockRow(hostId, false);
            if (allowedHosts().contains(hostId) && supported(locked) && owner(locked) && locked.getUpdated() == revision) {
                dao.markUnavailable(hostId);
            }
            return null;
        });
    }

    private void expire(long hostId) {
        inTransaction(() -> {
            long now = System.currentTimeMillis();
            long stale = ttl();
            for (Target target : dao.lockExpired(hostId, now, stale)) {
                if (observations.expire(target, now, stale)) {
                    dao.save(target);
                }
            }
            return null;
        });
    }

    boolean apply(long hostId, long revision, VmObservationPage page, boolean lost, long transit) {
        HostVO locked = hostDao.lockRow(hostId, false);
        if (!allowedHosts().contains(hostId) || !supported(locked) || !owner(locked) || locked.getUpdated() != revision) {
            return false;
        }
        Set<String> ids = page.samples.stream().map(item -> item.uuid).collect(Collectors.toSet());
        Map<String, Target> targets = dao.lockPage(hostId, ids).stream().collect(Collectors.toMap(item -> item.uuid, item -> item));
        int dropped = page.rejected;
        long now = System.currentTimeMillis();
        long stale = ttl();
        for (Sample item : page.samples) {
            Target target = targets.get(item.uuid);
            if (target == null || !observations.accept(target, item, page.epoch, lost, now, transit, stale)) {
                dropped++;
                continue;
            }
            dao.save(target);
        }
        if (dropped > 0) {
            LOGGER.debug("VM observation host {} skipped {} missing, invalid or duplicate items", hostId, dropped);
        }
        return true;
    }
}
