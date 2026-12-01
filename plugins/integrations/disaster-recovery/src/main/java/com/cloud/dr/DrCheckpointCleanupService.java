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
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import javax.inject.Inject;
import com.cloud.agent.AgentManager;
import com.cloud.agent.api.Answer;
import com.cloud.agent.api.FtctlDrActionAnswer;
import com.cloud.agent.api.FtctlDrActionCommand;
import com.cloud.dr.adapter.ftctl.DrRemoteAgentClient;
import com.cloud.dr.adapter.ftctl.FtctlDrUnifiedActionAdapter;
import com.cloud.dr.dao.DrEventDao;
import com.cloud.dr.dao.DrPlanDao;
import com.cloud.dr.dao.DrRestorePointDao;
import com.cloud.dr.dao.DrRunDao;
import com.cloud.dr.dao.DrTestSessionDao;
import com.cloud.exception.InvalidParameterValueException;
import com.cloud.host.HostVO;
import com.cloud.host.dao.HostDao;
import com.cloud.utils.component.ManagerBase;
import com.cloud.utils.exception.CloudRuntimeException;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

public class DrCheckpointCleanupService extends ManagerBase {
    @Inject private DrPlanDao plans;
    @Inject private DrRunDao runs;
    @Inject private DrTestSessionDao tests;
    @Inject private DrRestorePointDao checkpoints;
    @Inject private DrEventDao events;
    @Inject private DrWorkerPlacementService placement;
    @Inject private FtctlDrUnifiedActionAdapter adapter;
    @Inject private AgentManager agents;
    @Inject private HostDao hosts;
    @Inject private DrExportOwnershipStore exportOwnership;
    @Inject private DrRemoteAgentClient remote;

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
            boolean anyUnverified = workers.size() == 0;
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
        UUID.fromString(planUuid);
        DrPlanVO plan = plans.findByUuid(planUuid);
        if (plan == null) throw new InvalidParameterValueException("DR_PLAN_NOT_FOUND");
        DrEventVO saved = events.findLatestByPlanIdAndEventType(plan.getId(), "DR_RETENTION_POLICY");
        JsonObject policy = saved == null ? new JsonObject() : JsonParser.parseString(saved.getDetailsJson()).getAsJsonObject();
        if (keepCount == null) keepCount = policy.has("keepCount") ? policy.get("keepCount").getAsInt() : 5;
        if (keepDays == null) keepDays = policy.has("keepDays") ? policy.get("keepDays").getAsInt() : 0;
        if (keepCount < 2 || keepCount > 10000 || keepDays < 0 || keepDays > 36500) {
            throw new InvalidParameterValueException("DR_CHECKPOINT_POLICY_INVALID");
        }
        if (savePolicy) {
            JsonObject value = new JsonObject();
            value.addProperty("keepCount", keepCount);
            value.addProperty("keepDays", keepDays);
            value.addProperty("automaticCleanup", false);
            DrEventVO event = new DrEventVO("DR_RETENTION_POLICY", "INFO", "CLOUD");
            event.setPlanId(plan.getId());
            event.setMessage("Manual checkpoint retention selection policy updated");
            event.setDetailsJson(value.toString());
            events.persist(event);
        }
        JsonArray selected = selection == null ? new JsonArray() : JsonParser.parseString(selection).getAsJsonArray();
        if (selected.size() > 10) throw new InvalidParameterValueException("DR_CHECKPOINT_SELECTION_LIMIT: select at most 10 sets");
        if (selected.size() > 0) {
            if (reason == null || reason.trim().isEmpty() || reason.length() > 1024) {
                throw new InvalidParameterValueException("DR_CHECKPOINT_REASON_REQUIRED");
            }
            if (runs.findActiveByPlanId(plan.getId()) != null || tests.findActiveByPlanId(plan.getId()) != null
                    || "TARGET".equalsIgnoreCase(plan.getActiveSide())) {
                throw new InvalidParameterValueException("DR_CHECKPOINT_IN_USE: finish the active recovery/test operation first");
            }
        }
        JsonObject spec = inventorySpec(plan);
        spec.addProperty("keepCount", keepCount);
        spec.addProperty("keepDays", keepDays);
        spec.addProperty("reason", reason);
        spec.add("selected", selected);
        JsonArray refs = new JsonArray();
        DrRestorePointVO latest = checkpoints.findLatestTargetReadyByPlanId(plan.getId());
        if (latest != null) refs.add(latest.getSourceSnapshotRef());
        spec.add("protectedRefs", refs);
        Long host = placement.resolveWorkerHostId(plan, DrWorkerRole.TARGET);
        if (host == null) throw new CloudRuntimeException("DR_CHECKPOINT_TARGET_UNREACHABLE");
        FtctlDrActionCommand command = new FtctlDrActionCommand(null, planUuid, UUID.randomUUID().toString());
        // Existing Agent forward-compatible named-command transport; no profile mutation.
        command.setActionName("CHECKPOINT_MANAGE");
        command.setCliCommand("dr-checkpoint-manage");
        command.setArtifactSpecJson(spec.toString());
        command.setWait(45);
        Answer answer = agents.easySend(host, command);
        if (!(answer instanceof FtctlDrActionAnswer) || !answer.getResult()) {
            String code = answer instanceof FtctlDrActionAnswer ? ((FtctlDrActionAnswer) answer).getErrorCode() : null;
            throw new CloudRuntimeException(code != null ? code : "DR_CHECKPOINT_TARGET_UNREACHABLE");
        }
        JsonObject result = JsonParser.parseString(((FtctlDrActionAnswer) answer).getStatusJson()).getAsJsonObject();
        if (!planUuid.equals(result.get("planUuid").getAsString())) {
            throw new CloudRuntimeException("DR_CHECKPOINT_IDENTITY_MISMATCH");
        }
        JsonObject effectivePolicy = new JsonObject();
        effectivePolicy.addProperty("keepCount", keepCount);
        effectivePolicy.addProperty("keepDays", keepDays);
        result.add("policy", effectivePolicy);
        if (selected.size() > 0) {
            for (JsonElement element : result.getAsJsonArray("sets")) {
                JsonObject set = element.getAsJsonObject();
                if ("DELETED".equals(set.get("state").getAsString())) {
                    DrRestorePointVO checkpoint = checkpoints.findByPlanIdAndSourceSnapshotRef(plan.getId(), set.get("checkpointRef").getAsString());
                    if (checkpoint != null) {
                        checkpoint.setState("EXPIRED");
                        checkpoints.update(checkpoint.getId(), checkpoint);
                    }
                }
            }
            DrEventVO event = new DrEventVO("DR_CHECKPOINT_CLEANUP", "INFO", "CLOUD");
            event.setPlanId(plan.getId());
            event.setMessage(reason);
            event.setDetailsJson(spec.toString());
            events.persist(event);
        }
        return result;
    }
}
