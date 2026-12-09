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
package com.cloud.dr;

import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import javax.inject.Inject;
import com.cloud.agent.AgentManager;
import com.cloud.agent.api.Answer;
import com.cloud.agent.api.FtctlDrActionAnswer;
import com.cloud.agent.api.FtctlDrActionCommand;
import com.cloud.dr.adapter.ftctl.DrRemoteAgentClient;
import com.cloud.dr.adapter.ftctl.FtctlDrUnifiedActionAdapter;
import com.cloud.dr.cluster.DisasterRecoveryClusterService;
import com.cloud.dr.dao.DrEventDao;
import com.cloud.dr.dao.DrPlanDao;
import com.cloud.dr.dao.DrRestorePointDao;
import com.cloud.dr.dao.DrRunDao;
import com.cloud.dr.dao.DrSyncCycleDao;
import com.cloud.dr.dao.DrTestSessionDao;
import com.cloud.exception.InvalidParameterValueException;
import com.cloud.host.HostVO;
import com.cloud.host.dao.HostDao;
import com.cloud.utils.component.ManagerBase;
import com.cloud.utils.concurrency.NamedThreadFactory;
import com.cloud.utils.db.GlobalLock;
import com.cloud.utils.db.Transaction;
import com.cloud.utils.db.TransactionCallback;
import com.cloud.utils.exception.CloudRuntimeException;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.apache.cloudstack.managed.context.ManagedContextRunnable;

public class DrCheckpointCleanupService extends ManagerBase {
    private static final String POLICY_EVENT = "DR_RETENTION_POLICY";
    private static final String AUTO_EVENT = "DR_CHECKPOINT_AUTO_CLEANUP";
    private static final String MANUAL_EVENT = "DR_CHECKPOINT_MANUAL_CLEANUP_V2";
    private static final int DEFAULT_KEEP_COUNT = 24;
    private static final int DEFAULT_INTERVAL_MINUTES = 1440;
    private static final int DEFAULT_MAX_SETS = 1;
    private static final int HISTORY_PURGE_BATCH_SIZE = 1000;
    private static final int HISTORY_PLAN_LOCK_SECONDS = 1;
    private static final long RETRY_MILLIS = TimeUnit.SECONDS.toMillis(30);
    private ScheduledExecutorService autoExecutor;

    @Override
    public boolean start() {
        autoExecutor = Executors.newSingleThreadScheduledExecutor(new NamedThreadFactory("DrCheckpointRetention"));
        autoExecutor.scheduleWithFixedDelay(new ManagedContextRunnable() {
            @Override
            protected void runInContext() {
                try {
                    if (Boolean.TRUE.equals(DisasterRecoveryClusterService.DisasterRecoveryServiceEnabled.value())) {
                        for (DrPlanVO plan : plans.listActive()) {
                            try {
                                cleanupDue(plan, System.currentTimeMillis());
                            } catch (RuntimeException e) {
                                logger.warn("Failed to reconcile automatic checkpoint cleanup for " + plan.getUuid(), e);
                            }
                            try {
                                purgeSyncHistory(plan);
                            } catch (RuntimeException e) {
                                logger.warn("Failed to purge synchronization history for " + plan.getUuid(), e);
                            }
                        }
                    }
                } catch (RuntimeException e) {
                    logger.warn("Failed to evaluate automatic DR checkpoint cleanup", e);
                }
            }
        }, 15, 15, TimeUnit.SECONDS);
        return true;
    }

    @Override
    public boolean stop() {
        if (autoExecutor != null) {
            autoExecutor.shutdownNow();
        }
        return true;
    }

    @Inject private DrPlanDao plans;
    @Inject private DrRunDao runs;
    @Inject private DrTestSessionDao tests;
    @Inject private DrSyncCycleDao syncCycles;
    @Inject private DrSyncHistoryRetentionService syncHistoryRetention;
    @Inject private DrRestorePointDao checkpoints;
    @Inject private DrEventDao events;
    @Inject private DrWorkerPlacementService placement;
    @Inject private FtctlDrUnifiedActionAdapter adapter;
    @Inject private AgentManager agents;
    @Inject private HostDao hosts;
    @Inject private DrExportOwnershipStore exportOwnership;
    @Inject private DrRemoteAgentClient remote;

    void purgeSyncHistory(DrPlanVO plan) {
        if (!DrConstants.DIRECTION_KVM_TO_KVM.equalsIgnoreCase(plan.getDirection())
                || !DrConstants.AUTHORITY_SIDE_SOURCE.equals(plan.getActiveSide())
                || plans.acquireInLockTable(plan.getId(), HISTORY_PLAN_LOCK_SECONDS) == null) {
            return;
        }
        try {
            Transaction.execute((TransactionCallback<Void>) status -> {
                DrPlanVO current = plans.findById(plan.getId());
                if (current == null || !DrConstants.AUTHORITY_SIDE_SOURCE.equals(current.getActiveSide())
                        || runs.findActiveByPlanId(plan.getId()) != null) {
                    return null;
                }
                DrSyncCycleVO latest = syncCycles.findLatestCompletedByPlanId(plan.getId());
                if (latest != null) {
                    var policy = syncHistoryRetention.policyForPlan(plan.getId());
                    Date cutoff = policy.cutoff(Instant.now());
                    List<DrSyncCycleVO> boundary = syncCycles.listCompletedHistory(
                            plan.getId(), cutoff, policy.maxEntries() - 1L, 1);
                    long sequence = boundary.isEmpty() ? 0 : boundary.get(0).getSequence();
                    syncCycles.purgeCompletedHistory(plan.getId(), cutoff, sequence, latest.getSequence(), HISTORY_PURGE_BATCH_SIZE);
                }
                return null;
            });
        } finally {
            plans.releaseFromLockTable(plan.getId());
        }
    }

    public JsonObject records() {
        JsonArray records = new JsonArray();
        for (DrEventVO event : events.listCleanupRecords()) {
            records.add(recordResponse(event));
        }
        JsonObject result = new JsonObject();
        result.add("records", records);
        return result;
    }

    public void preserveUnregistered(DrPlanVO plan) {
        JsonObject snapshot = new JsonObject();
        snapshot.addProperty("planUuid", plan.getUuid());
        snapshot.addProperty("planName", plan.getName());
        snapshot.addProperty("targetSiteId", plan.getTargetSiteId());
        snapshot.addProperty("sourceSiteId", plan.getSourceSiteId());
        boolean remoteSource = DrConstants.DIRECTION_KVM_TO_KVM.equals(plan.getDirection())
                && plan.getSourceVmId() == null && plan.getSourceExternalRef() != null;
        snapshot.addProperty("remoteSource", remoteSource);
        if (remoteSource) {
            snapshot.addProperty("sourceVmUuid", plan.getSourceExternalRef());
        }
        try {
            rememberCleanupWorkers(plan, snapshot);
        } catch (RuntimeException e) {
            snapshot.addProperty("workerInventory", "UNVERIFIED");
        }
        snapshot.addProperty("state", "REMOTE_CLEANUP_UNVERIFIED");
        snapshot.addProperty("disposition", "VM_AND_VOLUME_PRESERVED");
        try {
            snapshot.add("disks", inventorySpec(plan).getAsJsonArray("disks"));
        } catch (RuntimeException e) {
            snapshot.addProperty("inventoryState", "MAPPING_INCOMPLETE");
        }
        // Independent evidence: deliberately no plan_id FK or credential/profile JSON.
        DrEventVO record = new DrEventVO("DR_UNREGISTERED_RESOURCES", "WARN", "CLOUD");
        record.setMessage("Plan unregistered; remote resource cleanup is not confirmed");
        record.setDetailsJson(snapshot.toString());
        if (events.persist(record) == null) {
            throw new CloudRuntimeException("DR_CLEANUP_RECORD_PERSIST_FAILED");
        }
    }

    private void rememberCleanupWorkers(DrPlanVO plan, JsonObject snapshot) {
        Long target = placement.resolveWorkerHostId(plan, DrWorkerRole.TARGET);
        Set<Long> identities = new LinkedHashSet<>();
        identities.add(target);
        identities.add(plan.getSourceWorkerHostId());
        identities.add(plan.getCoordinatorWorkerHostId());
        identities.addAll(exportOwnership.rememberHosts(plan.getId(), Set.of()));
        identities.remove(null);
        JsonArray workers = new JsonArray();
        for (Long identity : identities) {
            HostVO host = hosts.findById(identity);
            if (host == null) {
                snapshot.addProperty("workerInventory", "UNVERIFIED");
                continue;
            }
            JsonObject worker = new JsonObject();
            worker.addProperty("hostId", identity);
            worker.addProperty("hostUuid", host.getUuid());
            worker.addProperty("targetStorage", identity.equals(target));
            workers.add(worker);
        }
        snapshot.add("workers", workers);
    }

    private JsonObject recordResponse(DrEventVO event) {
        JsonObject item = JsonParser.parseString(event.getDetailsJson()).getAsJsonObject();
        item.addProperty("id", event.getUuid());
        item.addProperty("created", event.getCreated().toInstant().toString());
        return item;
    }

    public JsonObject reconcileUnregistered(String recordUuid, String action, String selection, String reason, long operator) {
        UUID.fromString(recordUuid);
        if (!Set.of("inspect", "retire", "cleanup", "manual").contains(action)) {
            throw new InvalidParameterValueException("DR_CLEANUP_ACTION_INVALID");
        }
        if (Set.of("retire", "cleanup", "manual").contains(action)
                && (reason == null || reason.isBlank() || reason.length() > 1024)) {
            throw new InvalidParameterValueException("DR_CLEANUP_REASON_REQUIRED");
        }
        DrEventVO event = events.findByUuid(recordUuid);
        if (event == null || !"DR_UNREGISTERED_RESOURCES".equals(event.getEventType()) || event.getPlanId() != null) {
            throw new InvalidParameterValueException("DR_CLEANUP_RECORD_NOT_FOUND");
        }
        long eventId = event.getId();
        if (events.acquireInLockTable(eventId, 5) == null) {
            throw new CloudRuntimeException("DR_CLEANUP_RECORD_BUSY");
        }
        try {
            event = events.findById(eventId);
            if (event == null) {
                throw new InvalidParameterValueException("DR_CLEANUP_RECORD_NOT_FOUND");
            }
            JsonObject record = recordResponse(event);
            record.remove("id");
            record.remove("created");
            String plan = UUID.fromString(record.get("planUuid").getAsString()).toString();
            if (plans.findByUuid(plan) != null) {
                throw new InvalidParameterValueException("DR_CLEANUP_PLAN_STILL_REGISTERED");
            }
            JsonArray selected = validateCleanupSelection(plan, selection);
            if ("cleanup".equals(action) != (selected.size() > 0)) {
                throw new InvalidParameterValueException("DR_CLEANUP_SELECTION_REQUIRED");
            }
            String run = UUID.nameUUIDFromBytes(("detached:" + recordUuid).getBytes(StandardCharsets.UTF_8)).toString();
            JsonObject journal = new JsonObject();
            journal.addProperty("action", action);
            journal.addProperty("operatorId", operator);
            journal.addProperty("updatedAt", Instant.now().toString());
            journal.addProperty("reason", reason);
            if (selected.size() > 0) {
                journal.add("selected", selected);
            }
            record.add("journal", journal);
            saveCleanupRecord(event, record, journal, "RUNNING");
            boolean retiring = "retire".equals(action);
            JsonArray workers = record.has("workers") ? record.getAsJsonArray("workers") : new JsonArray();
            boolean allRetired = workers.size() > 0 && !hasValue(record, "workerInventory", "UNVERIFIED");
            boolean anyUnverified = !allRetired;
            Long target = null;
            for (JsonElement item : workers) {
                JsonObject worker = item.getAsJsonObject();
                Long id = worker.get("hostId").getAsLong();
                HostVO host = hosts.findById(id);
                String state = host == null || host.getRemoved() != null || !hasValue(worker, "hostUuid", host.getUuid())
                        ? "UNVERIFIED" : localCleanupWorker(plan, run, id, retiring);
                worker.addProperty("state", state);
                allRetired &= "RETIRED".equals(state);
                anyUnverified |= "UNVERIFIED".equals(state);
                if (worker.get("targetStorage").getAsBoolean() && !"UNVERIFIED".equals(state)) {
                    target = id;
                }
                saveCleanupRecord(event, record, journal, "RUNNING");
            }
            if (record.has("remoteSource") && record.get("remoteSource").getAsBoolean()) {
                String sourceState = remoteCleanupWorker(record, plan, run, retiring);
                record.addProperty("sourceState", sourceState);
                allRetired &= "RETIRED".equals(sourceState);
                anyUnverified |= "UNVERIFIED".equals(sourceState);
                saveCleanupRecord(event, record, journal, "RUNNING");
            } else if (!record.has("remoteSource")) {
                allRetired = false;
                anyUnverified = true;
            }
            JsonArray sets = null;
            if (target != null && record.has("disks") && (selected.size() == 0 || allRetired)) {
                sets = inspectDetachedCheckpoints(plan, run, target, record.getAsJsonArray("disks"),
                        allRetired, selected, reason);
                if (sets == null && selected.size() > 0) {
                    sets = inspectDetachedCheckpoints(plan, run, target, record.getAsJsonArray("disks"),
                            true, new JsonArray(), null);
                }
            }
            boolean hasProgress = false;
            boolean hasRemaining = false;
            if (sets != null) {
                record.add("sets", sets);
                for (JsonElement element : sets) {
                    boolean deleted = hasValue(element.getAsJsonObject(), "state", "DELETED");
                    hasProgress |= deleted || hasValue(element.getAsJsonObject(), "state", "DELETING");
                    hasRemaining |= !deleted;
                }
            }
            record.addProperty("canCleanup", allRetired && sets != null);
            record.addProperty("lastCheckedAt", Instant.now().toString());
            String state = anyUnverified || sets == null ? "REMOTE_CLEANUP_UNVERIFIED"
                    : allRetired && !hasRemaining ? "COMPLETE"
                    : hasProgress ? "PARTIAL" : "PENDING";
            record.addProperty("state", state);
            if ("manual".equals(action)) {
                JsonObject audit = journal.deepCopy();
                audit.addProperty("state", state);
                record.add("manual", audit);
            }
            saveCleanupRecord(event, record, journal, state);
            return recordResponse(event);
        } finally {
            events.releaseFromLockTable(eventId);
        }
    }

    private void saveCleanupRecord(DrEventVO event, JsonObject record, JsonObject journal, String state) {
        journal.addProperty("state", state);
        event.setDetailsJson(record.toString());
        if (!events.update(event.getId(), event)) {
            throw new CloudRuntimeException("DR_CLEANUP_RECORD_PERSIST_FAILED");
        }
    }

    private JsonArray validateCleanupSelection(String plan, String selection) {
        if (selection == null) {
            return new JsonArray();
        }
        if (selection.length() > 8192) {
            throw new InvalidParameterValueException("DR_CLEANUP_SELECTION_INVALID");
        }
        try {
            JsonArray selected = JsonParser.parseString(selection).getAsJsonArray();
            if (selected.size() > 10) {
                throw new InvalidParameterValueException("DR_CHECKPOINT_SELECTION_LIMIT");
            }
            Set<String> refs = new LinkedHashSet<>();
            for (JsonElement item : selected) {
                JsonObject choice = item.getAsJsonObject();
                String ref = choice.get("checkpointRef").getAsString();
                String sha = choice.get("manifestSha256").getAsString();
                if (choice.size() != 2 || ref.length() > 255 || !ref.startsWith("ftctl:" + plan + ":")
                        || !sha.matches("[0-9a-f]{64}") || !refs.add(ref)) {
                    throw new InvalidParameterValueException("DR_CLEANUP_SELECTION_INVALID");
                }
            }
            return selected;
        } catch (IllegalStateException | NullPointerException | com.google.gson.JsonParseException e) {
            throw new InvalidParameterValueException("DR_CLEANUP_SELECTION_INVALID");
        }
    }

    private String localCleanupWorker(String plan, String run, long host, boolean retire) {
        try {
            return cleanupWorkerState(agents.easySend(host, retireCommand(plan, run, "target", retire)), plan, run);
        } catch (RuntimeException e) {
            return "UNVERIFIED";
        }
    }

    private String remoteCleanupWorker(JsonObject record, String plan, String run, boolean retire) {
        try {
            long site = record.get("sourceSiteId").getAsLong();
            FtctlDrActionAnswer answer = remote.executeAtSite(site,
                    retire ? "DETACHED_RETIRE" : "DETACHED_INSPECT",
                    retireCommand(plan, run, "source", retire), null, FtctlDrActionAnswer.class);
            return cleanupWorkerState(answer, plan, run);
        } catch (RuntimeException e) {
            return "UNVERIFIED";
        }
    }

    private FtctlDrActionCommand retireCommand(String plan, String run, String role, boolean retire) {
        FtctlDrActionCommand command = new FtctlDrActionCommand(null, plan, run);
        command.setActionName("DETACHED_RETIRE");
        command.setCliCommand("dr-retire-detached-plan");
        command.setRole(role);
        command.setDryRun(!retire);
        command.setWait(retire ? 45 : 7);
        return command;
    }

    private String cleanupWorkerState(Answer answer, String plan, String run) {
        if (!(answer instanceof FtctlDrActionAnswer)) {
            return "UNVERIFIED";
        }
        FtctlDrActionAnswer typed = (FtctlDrActionAnswer) answer;
        if (!plan.equals(typed.getPlanUuid()) || !run.equals(typed.getRunUuid())) {
            return "UNVERIFIED";
        }
        if (typed.getResult() && "RELEASED".equals(typed.getState())
                && "detached-plan-retired".equals(typed.getStep())) {
            return "RETIRED";
        }
        return "PENDING".equals(typed.getState()) && "detached-plan-retirement-pending".equals(typed.getStep())
                ? "PENDING" : "UNVERIFIED";
    }

    private JsonArray inspectDetachedCheckpoints(String plan, String run, long target, JsonArray disks,
            boolean detached, JsonArray selection, String reason) {
        JsonObject spec = new JsonObject();
        spec.addProperty("planUuid", plan);
        spec.add("disks", disks);
        spec.addProperty("detached", detached);
        spec.addProperty("keepCount", detached ? 0 : 2);
        spec.add("selected", selection);
        spec.addProperty("reason", reason);
        FtctlDrActionCommand command = new FtctlDrActionCommand(null, plan, run);
        command.setActionName("CHECKPOINT_MANAGE");
        command.setCliCommand("dr-checkpoint-manage");
        command.setArtifactSpecJson(spec.toString());
        command.setWait(45);
        try {
            Answer answer = agents.easySend(target, command);
            if (answer instanceof FtctlDrActionAnswer && answer.getResult()) {
                JsonObject value = JsonParser.parseString(((FtctlDrActionAnswer) answer).getStatusJson()).getAsJsonObject();
                return hasValue(value, "planUuid", plan) ? value.getAsJsonArray("sets") : null;
            }
        } catch (RuntimeException e) {
            return null;
        }
        return null;
    }

    private static boolean hasValue(JsonObject object, String key, String value) {
        return object.has(key) && object.get(key).isJsonPrimitive() && value.equals(object.get(key).getAsString());
    }

    JsonObject inventorySpec(DrPlanVO plan) {
        JsonObject spec = JsonParser.parseString(adapter.buildCheckpointInventorySpec(plan)).getAsJsonObject();
        for (JsonElement element : spec.getAsJsonArray("disks")) {
            JsonObject disk = element.getAsJsonObject();
            if ("FILE".equals(disk.get("provider").getAsString())) {
                disk.addProperty("storageRoot", Paths.get(disk.get("canonicalLocator").getAsString().substring(5)).getParent().toString());
            }
        }
        return spec;
    }

    public JsonObject manage(String planUuid, Integer keepCount, Integer keepDays, String selection, String reason, boolean savePolicy) {
        return manage(planUuid, keepCount, keepDays, selection, reason, savePolicy, null, null, null, null);
    }

    public JsonObject manage(String planUuid, Integer keepCount, Integer keepDays, String selection, String reason,
            boolean savePolicy, Boolean automatic, Integer intervalMinutes, Integer maxSets, Long operatorId) {
        return manage(planUuid, keepCount, keepDays, selection, reason, savePolicy, automatic, intervalMinutes,
                maxSets, operatorId, null, null, null);
    }

    public JsonObject manage(String planUuid, Integer keepCount, Integer keepDays, String selection, String reason,
            boolean savePolicy, Boolean automatic, Integer intervalMinutes, Integer maxSets, Long operatorId,
            String view, Integer page, Integer pageSize) {
        UUID.fromString(planUuid);
        DrPlanVO plan = plans.findByUuid(planUuid);
        if (plan == null) {
            throw new InvalidParameterValueException("DR_PLAN_NOT_FOUND");
        }
        if (!savePolicy && (automatic != null || intervalMinutes != null || maxSets != null)) {
            throw new InvalidParameterValueException("DR_CHECKPOINT_AUTO_POLICY_SAVE_REQUIRED");
        }
        JsonObject policy = savePolicy ? savePolicy(plan, keepCount, keepDays, automatic, intervalMinutes, maxSets, operatorId)
                : effectivePolicy(plan, readEvent(events.findLatestByPlanIdAndEventType(plan.getId(), POLICY_EVENT)),
                        keepCount, keepDays, null, null, null);
        JsonArray selected = selection == null ? new JsonArray() : JsonParser.parseString(selection).getAsJsonArray();
        if (selected.size() > 10) {
            throw new InvalidParameterValueException("DR_CHECKPOINT_SELECTION_LIMIT: select at most 10 sets");
        }
        if (selected.size() > 0) {
            if (reason == null || reason.trim().isEmpty() || reason.length() > 1024) {
                throw new InvalidParameterValueException("DR_CHECKPOINT_REASON_REQUIRED");
            }
            if (cleanupBlocked(plan)) {
                throw new InvalidParameterValueException("DR_CHECKPOINT_IN_USE: finish the active recovery/test operation first");
            }
        }
        if (usesVersionedRetention(plan)) {
            return manageVersioned(plan, policy, selected, reason, savePolicy, operatorId, view, page, pageSize);
        }
        JsonObject spec = cleanupSpec(plan, policy, selected);
        spec.addProperty("reason", reason);
        JsonObject result;
        try {
            result = dispatchCleanup(plan, spec);
        } catch (CloudRuntimeException e) {
            if (!savePolicy || selected.size() > 0) {
                throw e;
            }
            // Policy changes, especially disabling, do not require a reachable storage worker.
            result = new JsonObject();
            result.addProperty("inventoryError", e.getMessage());
        }
        result.add("policy", policy);
        result.add("lastAutomaticCleanup", readEvent(events.findLatestByPlanIdAndEventType(plan.getId(), AUTO_EVENT)));
        if (selected.size() > 0) {
            expireDeleted(plan, result);
            DrEventVO event = new DrEventVO("DR_CHECKPOINT_CLEANUP", "INFO", "CLOUD");
            event.setPlanId(plan.getId());
            event.setMessage(reason);
            event.setDetailsJson(spec.toString());
            events.persist(event);
        }
        return result;
    }

    private JsonObject readEvent(DrEventVO event) {
        return event == null ? new JsonObject() : JsonParser.parseString(event.getDetailsJson()).getAsJsonObject();
    }

    private JsonObject effectivePolicy(DrPlanVO plan, JsonObject saved, Integer keepCount, Integer keepDays, Boolean automatic,
            Integer intervalMinutes, Integer maxSets) {
        int inherited = usesVersionedRetention(plan) ? scheduledCount(plan.getScheduleJson()) : 5;
        int count = keepCount == null ? policyNumber(saved, "keepCount", inherited) : keepCount;
        int days = keepDays == null ? policyNumber(saved, "keepDays", 0) : keepDays;
        int interval = intervalMinutes == null ? policyNumber(saved, "automaticIntervalMinutes", DEFAULT_INTERVAL_MINUTES) : intervalMinutes;
        int budget = maxSets == null ? policyNumber(saved, "automaticMaxSets", DEFAULT_MAX_SETS) : maxSets;
        if (count < 2 || count > 10000 || days < 0 || days > 36500 || interval < 1 || interval > 10080 || budget < 1 || budget > 10) {
            throw new InvalidParameterValueException("DR_CHECKPOINT_POLICY_INVALID");
        }
        JsonObject policy = saved.deepCopy();
        policy.addProperty("keepCountSource", saved.has("keepCount") ? "SAVED_POLICY" : "PLAN_SCHEDULE");
        policy.addProperty("scheduledKeepCount", inherited);
        policy.addProperty("keepCount", count);
        policy.addProperty("keepDays", days);
        policy.addProperty("automaticCleanup", automatic == null ? enabled(saved) : automatic);
        policy.addProperty("automaticIntervalMinutes", interval);
        policy.addProperty("automaticMaxSets", budget);
        if (usesVersionedRetention(plan)) {
            JsonObject schedule = schedule(plan.getScheduleJson());
            int syncSeconds = Math.max(1, policyNumber(schedule, "intervalSeconds", 300));
            int recommended = Math.min(10, 60 / syncSeconds + 1);
            policy.addProperty("recommendedIntervalMinutes", 1);
            policy.addProperty("recommendedMaxSets", recommended);
            policy.addProperty("inputCapacityInsufficient", enabled(policy)
                    && (long) interval * 60 >= (long) budget * syncSeconds);
        }
        return policy;
    }

    private int policyNumber(JsonObject policy, String key, int defaultValue) {
        return policy != null && policy.has(key) && !policy.get(key).isJsonNull() ? policy.get(key).getAsInt() : defaultValue;
    }

    private boolean enabled(JsonObject policy) {
        return policy.has("automaticCleanup") && policy.get("automaticCleanup").getAsBoolean();
    }

    private JsonObject savePolicy(DrPlanVO plan, Integer keepCount, Integer keepDays, Boolean automatic,
            Integer intervalMinutes, Integer maxSets, Long operatorId) {
        GlobalLock lock = checkpointPolicyLock(plan);
        try {
            if (!lock.lock(2)) {
                throw new CloudRuntimeException("DR_CHECKPOINT_AUTO_POLICY_BUSY");
            }
            try {
                JsonObject saved = readEvent(events.findLatestByPlanIdAndEventType(plan.getId(), POLICY_EVENT));
                JsonObject value = effectivePolicy(plan, saved, keepCount, keepDays, automatic, intervalMinutes, maxSets);
                value.addProperty("keepCountSource", "SAVED_POLICY");
                value.addProperty("revision", saved.has("revision") ? saved.get("revision").getAsLong() + 1 : 1L);
                if (enabled(value) && !enabled(saved)) {
                    value.addProperty("activatedAt", System.currentTimeMillis());
                }
                value.addProperty("operatorId", operatorId);
                DrEventVO event = new DrEventVO(POLICY_EVENT, "INFO", "CLOUD");
                event.setPlanId(plan.getId());
                event.setMessage("Checkpoint retention policy updated");
                event.setDetailsJson(value.toString());
                if (events.persist(event) == null) {
                    throw new CloudRuntimeException("DR_CHECKPOINT_AUTO_POLICY_PERSIST_FAILED");
                }
                return value;
            } finally {
                lock.unlock();
            }
        } finally {
            lock.releaseRef();
        }
    }

    private GlobalLock checkpointPolicyLock(DrPlanVO plan) {
        return GlobalLock.getInternLock("DrCheckpointCleanup-" + plan.getId());
    }

    private boolean cleanupBlocked(DrPlanVO plan) {
        return runs.findActiveByPlanId(plan.getId()) != null || tests.findActiveByPlanId(plan.getId()) != null
                || "TARGET".equalsIgnoreCase(plan.getActiveSide());
    }

    void cleanupDue(DrPlanVO plan, long now) {
        JsonObject observed = readEvent(events.findLatestByPlanIdAndEventType(plan.getId(), POLICY_EVENT));
        boolean versioned = usesVersionedRetention(plan);
        DrEventVO pendingManual = versioned ? events.findLatestByPlanIdAndEventType(plan.getId(), MANUAL_EVENT) : null;
        DrEventVO pendingAutomatic = versioned ? events.findLatestByPlanIdAndEventType(plan.getId(), AUTO_EVENT) : null;
        boolean unresolvedAutomatic = pendingAutomatic != null && !finished(readEvent(pendingAutomatic))
                && readEvent(pendingAutomatic).has("prepared");
        if (!enabled(observed) && !unresolvedAutomatic && (pendingManual == null || finished(readEvent(pendingManual)))) {
            return;
        }
        GlobalLock lock = checkpointPolicyLock(plan);
        try {
            if (!lock.lock(1)) {
                return;
            }
            try {
                DrPlanVO current = plans.findByUuid(plan.getUuid());
                if (current != null) {
                    JsonObject policy = readEvent(events.findLatestByPlanIdAndEventType(current.getId(), POLICY_EVENT));
                    if (usesVersionedRetention(current) && continueManual(current, policy, now)) {
                        return;
                    }
                    if (usesVersionedRetention(current) && !enabled(policy) && unresolvedAutomatic) {
                        reconcilePaused(current, policy, now);
                    } else {
                        runAutomatic(current, policy, now);
                    }
                }
            } finally {
                lock.unlock();
            }
        } finally {
            lock.releaseRef();
        }
    }

    void runAutomatic(DrPlanVO plan, JsonObject policy, long now) {
        if (!enabled(policy)) {
            return;
        }
        DrEventVO event = events.findLatestByPlanIdAndEventType(plan.getId(), AUTO_EVENT);
        JsonObject attempt = readEvent(event);
        boolean pending = event != null && !hasValue(attempt, "state", "COMPLETED");
        long previous = event == null ? 0 : attempt.get("sequence").getAsLong();
        long interval = TimeUnit.MINUTES.toMillis(policyNumber(policy, "automaticIntervalMinutes", DEFAULT_INTERVAL_MINUTES));
        long activatedAt = policy.get("activatedAt").getAsLong();
        long due = pending ? Math.max(activatedAt + interval, attempt.get("nextAttemptAt").getAsLong())
                : Math.max(activatedAt, event == null ? 0 : attempt.get("finishedAt").getAsLong()) + interval;
        if (now < due) {
            return;
        }
        if (!pending) {
            attempt = new JsonObject();
            attempt.addProperty("sequence", Math.max(now, previous + 1));
            attempt.addProperty("budget", policyNumber(policy, "automaticMaxSets", DEFAULT_MAX_SETS));
            if (usesVersionedRetention(plan)) {
                JsonObject previousAttempt = readEvent(event);
                attempt.addProperty("candidateOffset", policyNumber(previousAttempt, "nextCandidateOffset", 0));
                attempt.addProperty("deletedOffset", policyNumber(previousAttempt, "deletedOffset", 0));
            }
            attempt.addProperty("startedAt", now);
            if (policy.has("operatorId")) {
                attempt.add("policyOperatorId", policy.get("operatorId"));
            }
            event = new DrEventVO(AUTO_EVENT, "INFO", "CLOUD");
            event.setPlanId(plan.getId());
        }
        attempt.addProperty("nextAttemptAt", now + RETRY_MILLIS);
        if (cleanupBlocked(plan) || !DrConstants.ADMIN_STATE_ENABLED.equals(plan.getAdminState())
                || !DrConstants.PLAN_STATE_READY.equals(plan.getState())
                || checkpoints.findLatestTargetReadyByPlanId(plan.getId()) == null) {
            attempt.addProperty("state", "WAITING");
            attempt.addProperty("reason", "DR_CHECKPOINT_ACTIVE_OPERATION_OR_REPLICA_NOT_READY");
            saveAutomatic(event, attempt);
            return;
        }

        attempt.addProperty("state", "RUNNING");
        attempt.remove("reason");
        event = saveAutomatic(event, attempt);
        try {
            if (usesVersionedRetention(plan)) {
                if (!attempt.has("prepared")) {
                    prepareAttempt(plan, policy, new JsonArray(), attempt);
                    reconcileDeletedPage(plan, policy, attempt);
                    event = saveAutomatic(event, attempt);
                }
                finishAttempt(plan, policy, attempt);
            } else {
                JsonObject spec = cleanupSpec(plan, policy, new JsonArray());
                JsonObject request = new JsonObject();
                request.add("sequence", attempt.get("sequence"));
                request.add("budget", attempt.get("budget"));
                spec.add("automatic", request);
                JsonObject result = dispatchCleanup(plan, spec);
                JsonObject receipt = result.getAsJsonObject("automaticReceipt");
                if (receipt == null || !hasValue(receipt, "state", "COMPLETED")
                        || receipt.get("sequence").getAsLong() != request.get("sequence").getAsLong()
                        || receipt.getAsJsonArray("selected").size() > request.get("budget").getAsInt()) {
                    throw new CloudRuntimeException("DR_CHECKPOINT_AUTO_RECEIPT_INVALID");
                }
                expireDeleted(plan, result);
                attempt.add("receipt", receipt);
            }
            attempt.addProperty("state", "COMPLETED");
            attempt.addProperty("finishedAt", now);
        } catch (RuntimeException e) {
            attempt.addProperty("state", "RETRY");
            attempt.addProperty("reason", e.getMessage());
            attempt.addProperty("failureCount", policyNumber(attempt, "failureCount", 0) + 1);
            attempt.addProperty("lastFailure", e.getMessage());
            if (usesVersionedRetention(plan)) {
                attempt.addProperty("nextAttemptAt", now + retryBackoff(attempt));
            }
        }
        saveAutomatic(event, attempt);
    }

    private DrEventVO saveAutomatic(DrEventVO event, JsonObject attempt) {
        event.setMessage("Checkpoint cleanup " + attempt.get("state").getAsString());
        event.setDetailsJson(attempt.toString());
        if (event.getId() == 0L) {
            DrEventVO stored = events.persist(event);
            if (stored != null) {
                return stored;
            }
        } else if (events.update(event.getId(), event)) {
            return event;
        }
        throw new CloudRuntimeException("DR_CHECKPOINT_AUTO_JOURNAL_PERSIST_FAILED");
    }

    private static boolean usesVersionedRetention(DrPlanVO plan) {
        return DrConstants.DIRECTION_KVM_TO_KVM.equalsIgnoreCase(plan.getDirection());
    }

    private static JsonObject schedule(String raw) {
        return raw == null || raw.isBlank() ? new JsonObject() : JsonParser.parseString(raw).getAsJsonObject();
    }

    private static int scheduledCount(String raw) {
        JsonObject schedule = schedule(raw);
        JsonElement value = schedule.has("retentionCount") ? schedule.get("retentionCount") : schedule.get("retention_count");
        return value == null || value.isJsonNull() ? DEFAULT_KEEP_COUNT : Math.max(2, Math.min(10000, value.getAsInt()));
    }

    public void updateScheduledCount(DrPlanVO plan, Integer count, String submittedSchedule, long operator) {
        JsonObject submitted = schedule(submittedSchedule);
        if (usesVersionedRetention(plan) && (count != null || submitted.has("retentionCount") || submitted.has("retention_count"))) {
            savePolicy(plan, scheduledCount(plan.getScheduleJson()), null, null, null, null, operator);
        }
    }

    public String effectiveSchedule(DrPlanVO plan) {
        if (!usesVersionedRetention(plan)) {
            return plan.getScheduleJson();
        }
        JsonObject current = schedule(plan.getScheduleJson());
        JsonObject policy = effectivePolicy(plan, readEvent(events.findLatestByPlanIdAndEventType(plan.getId(), POLICY_EVENT)),
                null, null, null, null, null);
        current.add("retentionCount", policy.get("keepCount"));
        return current.toString();
    }

    private JsonObject manageVersioned(DrPlanVO plan, JsonObject policy, JsonArray selected, String reason,
            boolean savePolicy, Long operatorId, String view, Integer page, Integer pageSize) {
        if (selected.size() > 0) {
            if (savePolicy) {
                throw new InvalidParameterValueException("DR_CHECKPOINT_POLICY_AND_CLEANUP_MUST_BE_SEPARATE");
            }
            JsonObject saved = readEvent(events.findLatestByPlanIdAndEventType(plan.getId(), POLICY_EVENT));
            JsonObject effective = effectivePolicy(plan, saved, null, null, null, null, null);
            runManual(plan, effective, selected, reason, operatorId);
        }
        JsonObject result;
        try {
            JsonObject spec = retentionSpec(plan, policy, "preview", new JsonArray(), 10);
            int limit = pageSize == null ? 30 : Math.max(1, Math.min(100, pageSize));
            spec.addProperty("limit", limit);
            spec.addProperty("offset", page == null ? 0 : (long) Math.max(0, page - 1) * limit);
            spec.addProperty("view", view == null ? "active" : view);
            result = dispatchVersioned(plan, spec);
        } catch (CloudRuntimeException e) {
            result = new JsonObject();
            result.addProperty("inventoryError", e.getMessage());
        }
        result.add("policy", policy);
        result.add("lastAutomaticCleanup", readEvent(events.findLatestByPlanIdAndEventType(plan.getId(), AUTO_EVENT)));
        result.add("lastManualCleanup", readEvent(events.findLatestByPlanIdAndEventType(plan.getId(), MANUAL_EVENT)));
        return result;
    }

    private long retryBackoff(JsonObject attempt) {
        return Math.min(TimeUnit.MINUTES.toMillis(5),
                RETRY_MILLIS * (1L << Math.min(4, policyNumber(attempt, "failureCount", 0))));
    }

    private boolean finished(JsonObject attempt) {
        return hasValue(attempt, "state", "COMPLETED");
    }

    private void runManual(DrPlanVO plan, JsonObject policy, JsonArray selected, String reason, Long operatorId) {
        GlobalLock lock = checkpointPolicyLock(plan);
        try {
            if (!lock.lock(2)) {
                throw new CloudRuntimeException("DR_CHECKPOINT_AUTO_POLICY_BUSY");
            }
            try {
                DrEventVO previous = events.findLatestByPlanIdAndEventType(plan.getId(), MANUAL_EVENT);
                DrEventVO automatic = events.findLatestByPlanIdAndEventType(plan.getId(), AUTO_EVENT);
                if ((previous != null && !finished(readEvent(previous))) || (automatic != null
                        && readEvent(automatic).has("prepared") && !finished(readEvent(automatic)))) {
                    throw new CloudRuntimeException("DR_CHECKPOINT_CLEANUP_ATTEMPT_PENDING");
                }
                DrPlanVO current = plans.findById(plan.getId());
                if (current == null || cleanupBlocked(current)) {
                    throw new CloudRuntimeException("DR_CHECKPOINT_IN_USE");
                }
                JsonObject attempt = new JsonObject();
                attempt.addProperty("state", "RUNNING");
                attempt.addProperty("sequence", System.currentTimeMillis());
                attempt.addProperty("startedAt", System.currentTimeMillis());
                attempt.addProperty("nextAttemptAt", System.currentTimeMillis());
                attempt.addProperty("budget", selected.size());
                attempt.addProperty("reason", reason);
                attempt.addProperty("operatorId", operatorId);
                prepareAttempt(current, policy, selected, attempt);
                if (attempt.getAsJsonArray("prepared").size() != selected.size()) {
                    throw new CloudRuntimeException("DR_CHECKPOINT_SELECTION_PROTECTED_OR_STALE");
                }
                DrEventVO event = new DrEventVO(MANUAL_EVENT, "INFO", "CLOUD");
                event.setPlanId(current.getId());
                executeManual(current, policy, saveAutomatic(event, attempt), attempt, System.currentTimeMillis());
            } finally {
                lock.unlock();
            }
        } finally {
            lock.releaseRef();
        }
    }

    private boolean continueManual(DrPlanVO plan, JsonObject policy, long now) {
        DrEventVO event = events.findLatestByPlanIdAndEventType(plan.getId(), MANUAL_EVENT);
        JsonObject attempt = readEvent(event);
        if (event == null || finished(attempt)) {
            return false;
        }
        if (attempt.get("nextAttemptAt").getAsLong() <= now && !cleanupBlocked(plan)) {
            executeManual(plan, effectivePolicy(plan, policy, null, null, null, null, null), event, attempt, now);
        }
        return true;
    }

    private void executeManual(DrPlanVO plan, JsonObject policy, DrEventVO event, JsonObject attempt, long now) {
        try {
            finishAttempt(plan, policy, attempt);
            attempt.addProperty("state", "COMPLETED");
            attempt.addProperty("finishedAt", now);
        } catch (RuntimeException e) {
            attempt.addProperty("state", "RETRY");
            attempt.addProperty("lastFailure", e.getMessage());
            attempt.addProperty("failureCount", policyNumber(attempt, "failureCount", 0) + 1);
            attempt.addProperty("nextAttemptAt", now + retryBackoff(attempt));
        }
        saveAutomatic(event, attempt);
    }

    private JsonObject retentionSpec(DrPlanVO plan, JsonObject policy, String phase, JsonArray selection, int budget) {
        JsonObject spec = cleanupSpec(plan, policy, new JsonArray());
        spec.remove("selected");
        spec.add("selection", selection);
        spec.addProperty("retentionProtocol", DrConstants.CHECKPOINT_RETENTION_PROTOCOL);
        spec.addProperty("phase", phase);
        spec.addProperty("budget", budget);
        return spec;
    }

    private JsonObject dispatchVersioned(DrPlanVO plan, JsonObject spec) {
        JsonObject result = dispatchCleanup(plan, spec);
        if (policyNumber(result, "retentionProtocol", 0) != DrConstants.CHECKPOINT_RETENTION_PROTOCOL) {
            throw new CloudRuntimeException("DR_CHECKPOINT_WAITING_ENGINE_UPGRADE");
        }
        return result;
    }

    private void prepareAttempt(DrPlanVO plan, JsonObject policy, JsonArray selected, JsonObject attempt) {
        int budget = policyNumber(attempt, "budget", DEFAULT_MAX_SETS);
        JsonObject spec = retentionSpec(plan, policy, "prepare", selected, budget);
        spec.addProperty("offset", policyNumber(attempt, "candidateOffset", 0));
        JsonObject result = dispatchVersioned(plan, spec);
        JsonArray prepared = new JsonArray();
        for (JsonElement item : result.getAsJsonArray("sets")) {
            JsonObject set = item.getAsJsonObject();
            if (set.has("eligible") && set.get("eligible").getAsBoolean()) {
                JsonObject identity = new JsonObject();
                for (String key : new String[]{"checkpointRef", "manifestSha256", "producerRunUuid", "sequence"}) {
                    identity.add(key, set.get(key));
                }
                prepared.add(identity);
            }
        }
        attempt.add("prepared", prepared);
        attempt.addProperty("nextCandidateOffset", policyNumber(result, "nextCandidateOffset", 0));
        attempt.addProperty("policyRevision", policyNumber(policy, "revision", 0));
    }

    private void reconcileDeletedPage(DrPlanVO plan, JsonObject policy, JsonObject attempt) {
        int offset = policyNumber(attempt, "deletedOffset", 0);
        JsonObject spec = retentionSpec(plan, policy, "preview", new JsonArray(), DEFAULT_MAX_SETS);
        spec.addProperty("view", "deleted");
        spec.addProperty("limit", 100);
        spec.addProperty("offset", offset);
        JsonObject result = dispatchVersioned(plan, spec);
        expireDeleted(plan, result);
        int total = policyNumber(result.getAsJsonObject("summary"), "total", 0);
        attempt.addProperty("deletedOffset", total > offset + 100 ? offset + 100 : 0);
    }

    private void reconcilePaused(DrPlanVO plan, JsonObject policy, long now) {
        DrEventVO event = events.findLatestByPlanIdAndEventType(plan.getId(), AUTO_EVENT);
        JsonObject attempt = readEvent(event);
        if (event == null || finished(attempt) || !attempt.has("prepared")
                || attempt.get("nextAttemptAt").getAsLong() > now) {
            return;
        }
        attempt.addProperty("nextAttemptAt", now + TimeUnit.MINUTES.toMillis(2));
        try {
            JsonArray prepared = attempt.getAsJsonArray("prepared");
            JsonObject spec = retentionSpec(plan, policy, "status", prepared, policyNumber(attempt, "budget", DEFAULT_MAX_SETS));
            JsonArray results = dispatchVersioned(plan, spec).getAsJsonArray("sets");
            if (!applyReceipt(plan, attempt, results)) {
                attempt.addProperty("state", "COMPLETED");
                attempt.addProperty("finishedAt", now);
            }
        } catch (RuntimeException e) {
            attempt.addProperty("lastFailure", e.getMessage());
        }
        saveAutomatic(event, attempt);
    }

    private void finishAttempt(DrPlanVO plan, JsonObject policy, JsonObject attempt) {
        JsonArray prepared = attempt.getAsJsonArray("prepared");
        JsonArray results = new JsonArray();
        if (prepared.size() > 0) {
            for (JsonElement item : prepared) {
                String ref = item.getAsJsonObject().get("checkpointRef").getAsString();
                DrRestorePointVO point = checkpoints.findByPlanIdAndSourceSnapshotRef(plan.getId(), ref);
                if (point != null && DrConstants.RESTORE_POINT_READY.equals(point.getState())
                        && !checkpoints.transitionState(point.getId(), DrConstants.RESTORE_POINT_READY, DrConstants.RESTORE_POINT_EXPIRING)) {
                    throw new CloudRuntimeException("DR_CHECKPOINT_EXPIRATION_PERSIST_FAILED");
                }
            }
            JsonObject spec = retentionSpec(plan, policy, "commit", prepared, policyNumber(attempt, "budget", DEFAULT_MAX_SETS));
            spec.addProperty("reason", attempt.has("reason") ? attempt.get("reason").getAsString()
                    : "Automatic checkpoint cleanup " + attempt.get("sequence").getAsLong());
            results = dispatchVersioned(plan, spec).getAsJsonArray("sets");
        }
        if (applyReceipt(plan, attempt, results)) {
            throw new CloudRuntimeException("DR_CHECKPOINT_CLEANUP_PENDING");
        }
    }

    private boolean applyReceipt(DrPlanVO plan, JsonObject attempt, JsonArray results) {
        JsonArray prepared = attempt.getAsJsonArray("prepared");
        JsonObject receipt = new JsonObject();
        receipt.add("selected", prepared);
        receipt.add("results", results);
        attempt.add("receipt", receipt);
        if (results.size() != prepared.size()) {
            throw new CloudRuntimeException("DR_CHECKPOINT_AUTO_RECEIPT_INVALID");
        }
        boolean retry = false;
        for (int index = 0; index < results.size(); index++) {
            JsonObject set = results.get(index).getAsJsonObject();
            JsonObject expected = prepared.get(index).getAsJsonObject();
            for (String key : new String[]{"checkpointRef", "manifestSha256", "producerRunUuid", "sequence"}) {
                if (!expected.get(key).equals(set.get(key))) {
                    throw new CloudRuntimeException("DR_CHECKPOINT_IDENTITY_MISMATCH");
                }
            }
            String state = set.get("state").getAsString();
            DrRestorePointVO point = checkpoints.findByPlanIdAndSourceSnapshotRef(
                    plan.getId(), set.get("checkpointRef").getAsString());
            if ("DELETING".equals(state) || set.has("deferred") || set.has("error") && !"UNVERIFIED".equals(state)) {
                retry = true;
                continue;
            }
            if (point == null || !DrConstants.RESTORE_POINT_EXPIRING.equals(point.getState())) {
                continue;
            }
            boolean uncertain = "UNVERIFIED".equals(state) || String.valueOf(set.get("protectedReasons")).contains("ARTIFACT_UNVERIFIED");
            String target = "DELETED".equals(state) ? DrConstants.RESTORE_POINT_EXPIRED
                    : uncertain ? DrConstants.RESTORE_POINT_UNVERIFIED : DrConstants.RESTORE_POINT_READY;
            if (!checkpoints.transitionState(point.getId(), DrConstants.RESTORE_POINT_EXPIRING, target)) {
                throw new CloudRuntimeException("DR_CHECKPOINT_EXPIRATION_PERSIST_FAILED");
            }
        }
        return retry;
    }

    private JsonObject cleanupSpec(DrPlanVO plan, JsonObject policy, JsonArray selected) {
        JsonObject spec = inventorySpec(plan);
        spec.add("keepCount", policy.get("keepCount"));
        spec.add("keepDays", policy.get("keepDays"));
        spec.add("selected", selected);
        JsonArray refs = new JsonArray();
        DrRestorePointVO latest = checkpoints.findLatestTargetReadyByPlanId(plan.getId());
        if (latest != null) {
            refs.add(latest.getSourceSnapshotRef());
        }
        spec.add("protectedRefs", refs);
        return spec;
    }

    private JsonObject dispatchCleanup(DrPlanVO plan, JsonObject spec) {
        Long host = placement.resolveWorkerHostId(plan, DrWorkerRole.TARGET);
        if (host == null) {
            throw new CloudRuntimeException("DR_CHECKPOINT_TARGET_UNREACHABLE");
        }
        FtctlDrActionCommand command = new FtctlDrActionCommand(null, plan.getUuid(), UUID.randomUUID().toString());
        command.setActionName("CHECKPOINT_MANAGE");
        command.setCliCommand("dr-checkpoint-manage");
        command.setArtifactSpecJson(spec.toString());
        command.setWait(45);
        Answer answer = agents.easySend(host, command);
        if (!(answer instanceof FtctlDrActionAnswer) || !answer.getResult()) {
            String code = answer instanceof FtctlDrActionAnswer ? ((FtctlDrActionAnswer) answer).getErrorCode() : null;
            String detail = answer == null ? null : answer.getDetails();
            throw new CloudRuntimeException((code == null ? "DR_CHECKPOINT_TARGET_UNREACHABLE" : code)
                    + (detail == null ? "" : ": " + detail.substring(0, Math.min(detail.length(), 500))));
        }
        JsonObject result = JsonParser.parseString(((FtctlDrActionAnswer) answer).getStatusJson()).getAsJsonObject();
        if (!hasValue(result, "planUuid", plan.getUuid())) {
            throw new CloudRuntimeException("DR_CHECKPOINT_IDENTITY_MISMATCH");
        }
        return result;
    }

    private void expireDeleted(DrPlanVO plan, JsonObject result) {
        for (JsonElement element : result.getAsJsonArray("sets")) {
            JsonObject set = element.getAsJsonObject();
            if (hasValue(set, "state", "DELETED")) {
                DrRestorePointVO checkpoint = checkpoints.findByPlanIdAndSourceSnapshotRef(plan.getId(), set.get("checkpointRef").getAsString());
                if (checkpoint != null && !DrConstants.RESTORE_POINT_EXPIRED.equals(checkpoint.getState())) {
                    if (!checkpoints.transitionState(checkpoint.getId(), checkpoint.getState(), DrConstants.RESTORE_POINT_EXPIRED)) {
                        throw new CloudRuntimeException("DR_CHECKPOINT_EXPIRATION_PERSIST_FAILED");
                    }
                }
            }
        }
    }
}
