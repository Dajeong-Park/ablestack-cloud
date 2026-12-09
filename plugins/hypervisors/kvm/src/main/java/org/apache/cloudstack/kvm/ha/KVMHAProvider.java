/*
* Licensed to the Apache Software Foundation (ASF) under one
* or more contributor license agreements.  See the NOTICE file
* distributed with this work for additional information
* regarding copyright ownership.  The ASF licenses this file
* to you under the Apache License, Version 2.0 (the
* "License"); you may not use this file except in compliance
* with the License.  You may obtain a copy of the License at
*
*   http://www.apache.org/licenses/LICENSE-2.0
*
* Unless required by applicable law or agreed to in writing,
* software distributed under the License is distributed on an
* "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
* KIND, either express or implied.  See the License for the
* specific language governing permissions and limitations
* under the License.
*/

package org.apache.cloudstack.kvm.ha;

import com.cloud.agent.api.Answer;
import com.cloud.agent.api.PcsFenceHostCommand;
import com.cloud.exception.InvalidParameterValueException;
import com.cloud.host.Host;
import com.cloud.host.HostVO;
import com.cloud.host.Status;
import com.cloud.host.dao.HostDao;
import com.cloud.hypervisor.Hypervisor;
import com.cloud.resource.ResourceState;

import org.apache.cloudstack.api.response.OutOfBandManagementResponse;
import org.apache.cloudstack.framework.config.ConfigKey;
import org.apache.cloudstack.framework.config.Configurable;
import org.apache.cloudstack.ha.HAResource;
import org.apache.cloudstack.ha.HAConfig;
import org.apache.cloudstack.ha.HAManager;
import org.apache.cloudstack.ha.dao.HAConfigDao;
import org.apache.cloudstack.utils.identity.ManagementServerNode;
import org.apache.cloudstack.ha.provider.HACheckerException;
import org.apache.cloudstack.ha.provider.HAFenceException;
import org.apache.cloudstack.ha.provider.HAProvider;
import org.apache.cloudstack.ha.provider.HARecoveryException;
import org.apache.cloudstack.ha.provider.host.HAAbstractHostProvider;
import org.apache.cloudstack.outofbandmanagement.OutOfBandManagement.PowerOperation;
import org.apache.cloudstack.outofbandmanagement.OutOfBandManagementService;
import org.apache.cloudstack.outofbandmanagement.OutOfBandManagement.PowerState;
import org.joda.time.DateTime;

import javax.inject.Inject;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

public final class KVMHAProvider extends HAAbstractHostProvider implements HAProvider<Host>, Configurable {

    private static final long DIRECT_AGENT_PROBE_TIMEOUT_SECONDS = 2L;
    private static final int LIBVIRT_TCP_PROBE_TIMEOUT_MS = 800;
    private static final int[] LIBVIRT_TCP_PORTS = new int[]{16514, 16509};

    @Inject
    protected KVMHostActivityChecker hostActivityChecker;
    @Inject
    protected OutOfBandManagementService outOfBandManagementService;
    @Inject
    protected HostDao kvmHostDao;
    @Inject
    protected HAConfigDao kvmHAConfigDao;
    @Inject
    protected HAManager kvmHAManager;

    @Override
    public boolean isEligible(final Host host) {
        return outOfBandManagementService.isOutOfBandManagementEnabled(host)
                && !isInMaintenanceMode(host) && !isDisabled(host)
                && hostActivityChecker.getNeighbors(host).length > 0
                && hostActivityChecker.hasStoragePoolHeartbeatEnabled(host)
                && (Hypervisor.HypervisorType.KVM.equals(host.getHypervisorType())
                        || Hypervisor.HypervisorType.LXC.equals(host.getHypervisorType()));
    }

    @Override
    public boolean isHealthy(final Host r) throws HACheckerException {
        return hostActivityChecker.isHealthy(r);
    }

    @Override
    public PowerObservation checkPowerState(final Host host) throws HACheckerException {
        if (!isPowerOffCheckEnabled(host) || !outOfBandManagementService.isOutOfBandManagementEnabled(host)) {
            return PowerObservation.UNKNOWN;
        }
        try {
            final long budget = getHealthCheckTimeout(host);
            final long timeout = getPowerCheckTimeout(host);
            final long maxInterval = getPowerOffMaxInterval(host);
            if (budget < 2 || budget > 3600 || timeout < 1 || timeout >= budget - 1
                    || getPowerOffConfirmations(host) < 3 || maxInterval < 1 || maxInterval > 3600) {
                throw new IllegalArgumentException("Invalid single power observation configuration");
            }
            checkInterrupted();
            final long deadline = deadlineAfterSeconds(timeout);
            final OutOfBandManagementResponse response = outOfBandManagementService.queryPowerState(host, timeout);
            checkInterrupted();
            if (nanoTime() > deadline || response == null || !Boolean.TRUE.equals(response.getSuccess())) {
                return PowerObservation.UNKNOWN;
            }
            if (response.getPowerState() == PowerState.Off) {
                if (isHostDirectlyReachable(host)) {
                    return PowerObservation.UNKNOWN;
                }
                return PowerObservation.OFF;
            }
            return response.getPowerState() == PowerState.On ? PowerObservation.ON : PowerObservation.UNKNOWN;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new HACheckerException("Interrupted while observing host power state", e);
        } catch (Exception e) {
            // An unavailable BMC never proves that the host is dead. Continue the
            // independent health/activity path instead of inventing a DEAD sample.
            logger.warn("Unable to obtain a fresh power observation for {}: {}", host, e.getMessage());
            return PowerObservation.UNKNOWN;
        }
    }

    @Override
    public boolean hasActivity(final Host r, final DateTime suspectTime) throws HACheckerException {
        return hostActivityChecker.isActive(r, suspectTime);
    }

    @Override
    public boolean recover(Host r) throws HARecoveryException {
        logger.debug("Recover the host {}", r);
        try {
            if (outOfBandManagementService.isOutOfBandManagementEnabled(r)){
                logger.warn("OOBM recover operation skipped for the host " + r.getName());
                return false;
            } else {
                logger.warn("OOBM recover operation failed for the host {}", r);
                return false;
            }
        } catch (Exception e) {
            logger.warn("OOBM service is not configured or enabled for this host {} error is {}", r, e.getMessage());
            throw new HARecoveryException(String.format("OOBM service is not configured or enabled for this host %s", r), e);
        }
    }

    @Override
    public String getFenceUnavailableReason(final Host host) throws HACheckerException {
        if (isPcsConfigured(host)) {
            return null;
        }
        if (host == null || !outOfBandManagementService.isOutOfBandManagementEnabled(host)) {
            return "Out-of-band management is disabled and no Pacemaker fencing fallback is configured";
        }
        try {
            final long rawTimeout = getPowerCheckTimeout(host);
            final long timeout = (rawTimeout >= 1 && rawTimeout <= 60) ? rawTimeout : 1L;
            checkInterrupted();
            final long deadline = deadlineAfterSeconds(timeout);
            final OutOfBandManagementResponse response = outOfBandManagementService.queryPowerState(host, timeout);
            checkInterrupted();
            if (nanoTime() > deadline || response == null || !Boolean.TRUE.equals(response.getSuccess())
                    || response.getPowerState() == null) {
                return "BMC (IPMI) did not respond (power state UNKNOWN) and no Pacemaker fencing fallback is configured";
            }
            if (response.getPowerState() == PowerState.On) {
                return null;
            }
            if (response.getPowerState() == PowerState.Off) {
                if (isHostDirectlyReachable(host)) {
                    return "BMC (IPMI) reported power OFF while host agent/libvirt remained directly reachable (check OOBM/BMC IP mapping)";
                }
                return null;
            }
            return "BMC (IPMI) returned power state UNKNOWN and no Pacemaker fencing fallback is configured";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new HACheckerException("Interrupted while verifying BMC reachability before fencing", e);
        } catch (Exception e) {
            logger.warn("Unable to reach BMC before fencing {}: {}", host, e.getMessage());
            return "BMC (IPMI) did not respond (power state UNKNOWN) and no Pacemaker fencing fallback is configured";
        }
    }

    private boolean isPcsConfigured(final Host host) {
        if (host == null || host.getUuid() == null || host.getUuid().isBlank()) {
            return false;
        }
        final String pcsCluster = KVMHAConfig.KvmHAPcsFenceCluster.valueIn(host.getClusterId());
        final Map<UUID, String> pcsNodes = getPcsFenceNodes(host, pcsCluster);
        if (pcsNodes.size() <= 1) {
            return false;
        }
        try {
            return pcsNodes.get(UUID.fromString(host.getUuid())) != null;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    @Override
    public boolean confirmVerifiedPowerOff(Host host) throws HAFenceException {
        try {
            final HAConfig attempt = requireCurrentFence(host, null);
            if (!outOfBandManagementService.isOutOfBandManagementEnabled(host)) {
                return false;
            }
            if (checkPowerState(host) == PowerObservation.OFF) {
                requireCurrentFence(host, attempt);
                logger.info("Confirmed pre-verified BMC power-off for {}; Maintenance remains enabled", host);
                return true;
            }
            logger.warn("Pre-verified power-off could not be re-confirmed for {}; falling back to full fencing", host);
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new HAFenceException("Interrupted while re-confirming power-off for host " + host.getId(), e);
        } catch (Exception e) {
            logger.warn("Unable to re-confirm pre-verified power-off for {}; falling back to full fencing", host, e);
            return false;
        }
    }

    @Override
    public boolean fence(Host host) throws HAFenceException {
        try {
            final HAConfig attempt = requireCurrentFence(host, null);
            final long budget = getFenceTimeout(host);
            if (budget < 2 || budget > 3600) {
                throw new IllegalArgumentException("Fencing timeout must be between 2 and 3600 seconds");
            }
            final long deadline = deadlineAfterSeconds(budget - 1);
            final String pcsCluster = KVMHAConfig.KvmHAPcsFenceCluster.valueIn(host.getClusterId());
            final Map<UUID, String> pcsNodes = getPcsFenceNodes(host, pcsCluster);
            final String pcsTarget = pcsNodes.isEmpty() ? null : pcsNodes.get(UUID.fromString(host.getUuid()));
            final boolean pcsConfigured = pcsTarget != null && pcsNodes.size() > 1;
            if (outOfBandManagementService.isOutOfBandManagementEnabled(host)) {
                // Leave time for Pacemaker if both fencing methods are configured.
                final long ipmiDeadline = pcsConfigured ? deadline - TimeUnit.SECONDS.toNanos(budget / 2) : deadline;
                if (fenceWithIpmi(host, ipmiDeadline)) {
                    requireCurrentFence(host, attempt);
                    logger.info("Verified IPMI power-off for {}; Maintenance remains enabled", host);
                    return true;
                }
            }
            if (pcsConfigured && fenceWithPcs(host, attempt, deadline, pcsCluster, pcsTarget, pcsNodes)) {
                return true;
            }
            logger.warn("Host {} remains quarantined: power off was not confirmed", host);
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new HAFenceException("Interrupted while fencing host " + host.getId(), e);
        } catch (Exception e) {
            throw new HAFenceException("Unable to verify fencing of host " + host.getId(), e);
        }
    }

    @Override
    public void powerOnAfterFence(final Host host) {
        if (host == null) {
            return;
        }
        HostVO currentHost = null;
        try {
            currentHost = requireMaintenanceForPowerOn(host);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.warn("Interrupted before post-fence power-on for {}", host, e);
            safeSendPowerOnFailureAlert(host, e.getMessage());
            return;
        } catch (Exception e) {
            logger.warn("Skipping post-fence power-on for {}: {}", host, e.getMessage());
            return;
        }

        String failureReason = "no power-on method configured";
        try {
            final long rawBudget = getFenceTimeout(currentHost);
            final long budget = (rawBudget >= 2 && rawBudget <= 3600) ? rawBudget : 60L;
            final long deadline = deadlineAfterSeconds(budget - 1);
            final String pcsCluster = KVMHAConfig.KvmHAPcsFenceCluster.valueIn(currentHost.getClusterId());
            final Map<UUID, String> pcsNodes = getPcsFenceNodes(currentHost, pcsCluster);
            final String pcsTarget = pcsNodes.isEmpty() ? null : pcsNodes.get(UUID.fromString(currentHost.getUuid()));
            final boolean pcsConfigured = pcsTarget != null && pcsNodes.size() > 1;

            if (outOfBandManagementService.isOutOfBandManagementEnabled(currentHost)) {
                final long ipmiDeadline = pcsConfigured ? deadline - TimeUnit.SECONDS.toNanos(budget / 2) : deadline;
                if (powerOnWithIpmi(currentHost, ipmiDeadline)) {
                    logger.info("Requested IPMI power-on for {} after fencing and VM recovery registration; Maintenance remains enabled", currentHost);
                    return;
                }
                failureReason = "IPMI power-on failed";
            }
            if (pcsConfigured) {
                final HostVO targetHost = currentHost;
                if (executePcsAction(targetHost, deadline, pcsCluster, pcsTarget, pcsNodes,
                        PcsFenceHostCommand.Action.UNFENCE, () -> requireMaintenanceForPowerOn(targetHost))) {
                    logger.info("Verified Pacemaker power-on for {} (node {}) after fencing; Maintenance remains enabled",
                            currentHost, pcsTarget);
                    return;
                }
                failureReason = outOfBandManagementService.isOutOfBandManagementEnabled(currentHost)
                        ? "IPMI and Pacemaker power-on failed"
                        : "Pacemaker power-on failed";
            }
            logger.warn("Unable to power on {} after fencing ({}); host remains powered off in Maintenance", currentHost, failureReason);
            safeSendPowerOnFailureAlert(currentHost, failureReason);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.warn("Interrupted during post-fence power-on for {}; host remains powered off in Maintenance", currentHost, e);
            safeSendPowerOnFailureAlert(currentHost, "interrupted during power-on");
        } catch (Exception e) {
            logger.warn("Post-fence power-on failed for {}; host remains powered off in Maintenance", currentHost, e);
            safeSendPowerOnFailureAlert(currentHost, e.getMessage());
        }
    }

    private boolean powerOnWithIpmi(Host host, long deadline) throws InterruptedException {
        try {
            requireMaintenanceForPowerOn(host);
            final long timeout = Math.min(10L, remainingSeconds(deadline));
            if (timeout < 2) {
                logger.warn("Insufficient budget to request IPMI power-on for {}", host);
                return false;
            }
            final OutOfBandManagementResponse response = outOfBandManagementService.executePowerOperation(host, PowerOperation.ON, timeout);
            checkInterrupted();
            return response != null && Boolean.TRUE.equals(response.getSuccess()) && nanoTime() < deadline;
        } catch (InterruptedException e) {
            throw e;
        } catch (Exception e) {
            checkInterrupted();
            logger.warn("IPMI power-on failed for {}: {}", host, e.getMessage());
            return false;
        }
    }

    private boolean fenceWithIpmi(Host host, long deadline) throws InterruptedException {
        try {
            final long budget = remainingSeconds(deadline);
            final PowerCheckSettings settings = powerCheckSettings(host, budget);
            final long observationBudget = settings.confirmations * settings.timeout + (settings.confirmations - 1) * settings.interval;
            final long timeout = Math.min(10L, budget - observationBudget - 1);
            final OutOfBandManagementResponse response = outOfBandManagementService.executePowerOperation(host, PowerOperation.OFF, timeout);
            checkInterrupted();
            return response != null && Boolean.TRUE.equals(response.getSuccess()) && confirmPowerOff(host, settings, deadline);
        } catch (InterruptedException e) {
            throw e;
        } catch (Exception e) {
            checkInterrupted();
            logger.warn("IPMI could not confirm fencing for {}: {}", host, e.getMessage());
            return false;
        }
    }

    private Map<UUID, String> getPcsFenceNodes(Host host, String cluster) {
        final String nodeMap = KVMHAConfig.KvmHAPcsFenceNodeMap.valueIn(host.getClusterId());
        if (!PcsFenceHostCommand.isValidName(cluster) || nodeMap == null || nodeMap.isBlank()) {
            return Map.of();
        }
        try {
            return parsePcsNodeMap(nodeMap);
        } catch (IllegalArgumentException e) {
            logger.warn("Ignoring invalid Pacemaker node mappings for cluster {}: {}", host.getClusterId(), e.getMessage());
            return Map.of();
        }
    }

    private boolean fenceWithPcs(Host host, HAConfig attempt, long deadline, String cluster, String targetNode,
            Map<UUID, String> nodes) throws InterruptedException {
        return executePcsAction(host, deadline, cluster, targetNode, nodes,
                PcsFenceHostCommand.Action.FENCE, () -> requireCurrentFence(host, attempt));
    }

    private boolean executePcsAction(Host host, long deadline, String cluster, String targetNode,
            Map<UUID, String> nodes, PcsFenceHostCommand.Action action, FenceGuard guard) throws InterruptedException {
        final String actionLabel = action == PcsFenceHostCommand.Action.UNFENCE ? "power-on" : "fencing";
        for (long peerId : hostActivityChecker.getNeighbors(host)) {
            final HostVO peer = kvmHostDao.findById(peerId);
            if (peer == null || peerId == host.getId() || peer.getState() != Status.Up
                    || !Objects.equals(peer.getClusterId(), host.getClusterId())) {
                continue;
            }
            final String executorNode = nodes.get(UUID.fromString(peer.getUuid()));
            if (executorNode == null) {
                continue;
            }
            guard.verify();
            final long remainingMillis = TimeUnit.NANOSECONDS.toMillis(deadline - nanoTime());
            if (remainingMillis < 2000) {
                return false;
            }
            final PcsFenceHostCommand command = new PcsFenceHostCommand(cluster, targetNode, executorNode,
                    System.currentTimeMillis() + remainingMillis, action);
            final Answer answer;
            try {
                answer = hostActivityChecker.sendProbe(peerId, command, deadline);
            } catch (InterruptedException e) {
                throw e;
            } catch (Exception e) {
                checkInterrupted();
                logger.warn("Pacemaker {} request for {} via {} failed: {}", actionLabel, host, peer, e.getMessage());
                continue;
            }
            guard.verify();
            if (answer != null && answer.getResult() && nanoTime() < deadline) {
                logger.info("Verified Pacemaker {} for {} (node {}, via {}); Maintenance remains enabled", actionLabel, host, targetNode, peer);
                return true;
            }
            logger.warn("Pacemaker did not confirm {} for {} via {}: {}", actionLabel, host, peer, answer == null ? "no response" : answer.getDetails());
        }
        return false;
    }

    @FunctionalInterface
    private interface FenceGuard {
        void verify() throws InterruptedException;
    }

    private HostVO requireMaintenanceForPowerOn(Host host) throws InterruptedException {
        checkInterrupted();
        final HostVO currentHost = kvmHostDao.findById(host.getId());
        if (currentHost == null || currentHost.getRemoved() != null
                || !Objects.equals(host.getUuid(), currentHost.getUuid())
                || currentHost.getResourceState() != ResourceState.Maintenance) {
            throw new IllegalStateException("Host must remain in Maintenance before post-fence power-on");
        }
        return currentHost;
    }

    private void safeSendPowerOnFailureAlert(Host host, String reason) {
        try {
            sendPowerOnFailureAlert(host, reason);
        } catch (RuntimeException e) {
            logger.warn("Unable to send post-fence power-on failure alert for {}", host, e);
        }
    }

    private Map<UUID, String> parsePcsNodeMap(String value) {
        final Map<UUID, String> nodes = new HashMap<>();
        final Set<String> nodeNames = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (String mapping : Objects.toString(value, "").split(",", -1)) {
            final String[] pair = mapping.split("=", -1);
            if (pair.length != 2 || !PcsFenceHostCommand.isValidName(pair[1].trim())) {
                throw new IllegalArgumentException("Expected a comma-separated list of Mold host UUID=Pacemaker node mappings");
            }
            final String node = pair[1].trim();
            if (!nodeNames.add(node) || nodes.putIfAbsent(UUID.fromString(pair[0].trim()), node) != null) {
                throw new IllegalArgumentException("Duplicate host UUID or Pacemaker node in fencing mappings");
            }
        }
        return nodes;
    }

    private HAConfig requireCurrentFence(Host host, HAConfig attempt) throws InterruptedException {
        checkInterrupted();
        final HostVO currentHost = kvmHostDao.findById(host.getId());
        final HAConfig current = kvmHAConfigDao.findHAResource(host.getId(), HAResource.ResourceType.Host);
        if (currentHost == null || currentHost.getResourceState() != ResourceState.Maintenance
                || !Objects.equals(host.getUuid(), currentHost.getUuid()) || current == null
                || !kvmHAManager.isHAEligible(currentHost) || !current.isEnabled() || current.getState() != HAConfig.HAState.Fencing
                || !Objects.equals(current.getManagementServerId(), ManagementServerNode.getManagementServerId())
                || attempt != null && (current.getId() != attempt.getId() || current.getUpdateCount() != attempt.getUpdateCount())) {
            throw new IllegalStateException("Host must remain in Maintenance with the same active fencing operation");
        }
        return current;
    }

    private boolean confirmPowerOff(Host host, PowerCheckSettings settings, long deadline) throws InterruptedException {
        long consecutiveOff = 0;
        while (remainingSeconds(deadline) >= settings.timeout) {
            checkInterrupted();
            PowerState state = PowerState.Unknown;
            try {
                final OutOfBandManagementResponse response = outOfBandManagementService.executePowerOperation(host, PowerOperation.STATUS, settings.timeout);
                if (response != null && Boolean.TRUE.equals(response.getSuccess()) && response.getPowerState() != null) {
                    state = response.getPowerState();
                }
            } catch (Exception e) {
                logger.debug("Fresh BMC status unavailable for {}: {}", host, e.getMessage());
            }
            checkInterrupted();
            if (remainingSeconds(deadline) < 0) {
                return false;
            }
            if (state == PowerState.Off) {
                if (isHostDirectlyReachable(host)) {
                    consecutiveOff = 0;
                } else if (remainingSeconds(deadline) < 0) {
                    return false;
                } else {
                    consecutiveOff++;
                    logger.debug("Fresh power-off confirmation for {}: {}/{}", host, consecutiveOff, settings.confirmations);
                    if (consecutiveOff >= settings.confirmations) {
                        return true;
                    }
                }
            } else {
                consecutiveOff = 0;
            }
            if (remainingSeconds(deadline) < settings.interval + settings.timeout) {
                return false;
            }
            waitForPowerObservation(settings.interval);
        }
        return false;
    }

    private PowerCheckSettings powerCheckSettings(Host host, long budget) {
        final long confirmations = getFencePowerOffConfirmations(host);
        final long interval = getPowerCheckInterval(host);
        final long timeout = getPowerCheckTimeout(host);
        if (budget < 2 || budget > 3600 || confirmations < 3 || interval < 1 || timeout < 1) {
            throw new IllegalArgumentException("Invalid KVM HA power observation configuration");
        }
        final long observationBudget = Math.addExact(Math.multiplyExact(confirmations, timeout), Math.multiplyExact(confirmations - 1, interval));
        // The OFF operation first queries STATUS and needs at least two seconds to send both requests.
        if (observationBudget >= budget - 2) {
            throw new IllegalArgumentException("The HA timeout must allow the OFF operation and repeated power observations");
        }
        return new PowerCheckSettings(confirmations, interval, timeout);
    }

    protected boolean isLibvirtPortReachable(final String hostIp, final int port, final int timeoutMs) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(hostIp, port), timeoutMs);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    protected boolean isHostDirectlyReachable(final Host host) throws InterruptedException {
        checkInterrupted();
        if (host == null) {
            return false;
        }
        if (hostActivityChecker != null && hostActivityChecker.isHostAgentResponding(host, DIRECT_AGENT_PROBE_TIMEOUT_SECONDS)) {
            logger.warn("BMC reported power OFF for {}, but CloudStack agent responded alive; rejecting power-off observation (check OOBM/BMC IP mapping or firmware)", host);
            return true;
        }
        checkInterrupted();
        final String rawIp = host.getPrivateIpAddress();
        if (rawIp != null && !rawIp.trim().isEmpty()) {
            final String hostIp = rawIp.trim();
            for (final int port : LIBVIRT_TCP_PORTS) {
                checkInterrupted();
                if (isLibvirtPortReachable(hostIp, port, LIBVIRT_TCP_PROBE_TIMEOUT_MS)) {
                    logger.warn("BMC reported power OFF for {}, but Libvirt TCP port {}:{} accepted connection; rejecting power-off observation (check OOBM/BMC IP mapping or firmware)",
                            host, hostIp, port);
                    return true;
                }
            }
        }
        return false;
    }

    protected boolean isPowerOffCheckEnabled(Host host) {
        return Boolean.TRUE.equals(KVMHAConfig.KvmHAPowerOffCheckEnabled.valueIn(host.getClusterId()));
    }

    @Override
    public long getPowerOffConfirmations(Host host) {
        return KVMHAConfig.KvmHAPowerOffConfirmations.valueIn(host.getClusterId());
    }

    @Override
    public long getPowerOffMaxInterval(Host host) {
        return KVMHAConfig.KvmHAPowerOffMaxInterval.valueIn(host.getClusterId());
    }

    protected long getFencePowerOffConfirmations(Host host) {
        return KVMHAConfig.KvmHAFencePowerOffConfirmations.valueIn(host.getClusterId());
    }

    protected long getPowerCheckInterval(Host host) {
        return KVMHAConfig.KvmHAPowerCheckInterval.valueIn(host.getClusterId());
    }

    protected long getPowerCheckTimeout(Host host) {
        return KVMHAConfig.KvmHAPowerCheckTimeout.valueIn(host.getClusterId());
    }

    protected long getHealthCheckTimeout(Host host) {
        return KVMHAConfig.KvmHAHealthCheckTimeout.valueIn(host.getClusterId());
    }

    protected long getFenceTimeout(Host host) {
        return KVMHAConfig.KvmHAFenceTimeout.valueIn(host.getClusterId());
    }

    protected void waitForPowerObservation(long seconds) throws InterruptedException {
        TimeUnit.SECONDS.sleep(seconds);
    }

    protected long nanoTime() {
        return System.nanoTime();
    }

    private long deadlineAfterSeconds(long seconds) {
        return nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
    }

    private long remainingSeconds(long deadline) {
        return Math.floorDiv(deadline - nanoTime(), TimeUnit.SECONDS.toNanos(1));
    }

    private void checkInterrupted() throws InterruptedException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedException("HA power operation interrupted");
        }
    }

    private static final class PowerCheckSettings {
        final long confirmations;
        final long interval;
        final long timeout;

        PowerCheckSettings(long confirmations, long interval, long timeout) {
            this.confirmations = confirmations;
            this.interval = interval;
            this.timeout = timeout;
        }
    }

    @Override
    public HAResource.ResourceSubType resourceSubType() {
        return HAResource.ResourceSubType.KVM;
    }

    @Override
    public Object getConfigValue(final HAProviderConfig name, final Host host) {
        final Long clusterId = host.getClusterId();
        switch (name) {
            case HealthCheckTimeout:
                return KVMHAConfig.KvmHAHealthCheckTimeout.valueIn(clusterId);
            case ActivityCheckTimeout:
                return KVMHAConfig.KvmHAActivityCheckTimeout.valueIn(clusterId);
            case MaxActivityCheckInterval:
                return KVMHAConfig.KvmHAActivityCheckInterval.valueIn(clusterId);
            case ActivityCheckFailureThreshold:
                return KVMHAConfig.KvmHAActivityCheckFailureThreshold.valueIn(clusterId);
            case ActivityCheckSuccessThreshold:
                return KVMHAConfig.KvmHAActivityCheckSuccessThreshold.valueIn(clusterId);
            case RecoveryWaitTimeout:
                return KVMHAConfig.KvmHARecoverWaitPeriod.valueIn(clusterId);
            case RecoveryTimeout:
                return KVMHAConfig.KvmHARecoverTimeout.valueIn(clusterId);
            case FenceTimeout:
                return KVMHAConfig.KvmHAFenceTimeout.valueIn(clusterId);
            case MaxRecoveryAttempts:
                return KVMHAConfig.KvmHARecoverAttemptThreshold.valueIn(clusterId);
            case MaxDegradedWaitTimeout:
                return KVMHAConfig.KvmHADegradedMaxPeriod.valueIn(clusterId);
            default:
                throw new InvalidParameterValueException("Unknown HAProviderConfig " + name.toString());
        }
    }

    @Override
    public String getConfigComponentName() {
        return KVMHAConfig.class.getSimpleName();
    }

    @Override
    public ConfigKey<?>[] getConfigKeys() {
        return new ConfigKey<?>[] {
            KVMHAConfig.KvmHAHealthCheckTimeout,
            KVMHAConfig.KvmHAActivityCheckTimeout,
            KVMHAConfig.KvmHARecoverTimeout,
            KVMHAConfig.KvmHAFenceTimeout,
            KVMHAConfig.KvmHAPcsFenceCluster,
            KVMHAConfig.KvmHAPcsFenceNodeMap,
            KVMHAConfig.KvmHAActivityCheckInterval,
            KVMHAConfig.KvmHAActivityCheckFailureThreshold,
            KVMHAConfig.KvmHAActivityCheckSuccessThreshold,
            KVMHAConfig.KvmHADegradedMaxPeriod,
            KVMHAConfig.KvmHARecoverWaitPeriod,
            KVMHAConfig.KvmHARecoverAttemptThreshold,
            KVMHAConfig.KvmHAPowerOffCheckEnabled,
            KVMHAConfig.KvmHAPowerOffConfirmations,
            KVMHAConfig.KvmHAPowerOffMaxInterval,
            KVMHAConfig.KvmHAFencePowerOffConfirmations,
            KVMHAConfig.KvmHAPowerCheckInterval,
            KVMHAConfig.KvmHAPowerCheckTimeout,
        };
    }
}
