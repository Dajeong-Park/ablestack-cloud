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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import javax.inject.Inject;

import org.apache.cloudstack.context.CallContext;
import org.apache.cloudstack.storage.datastore.db.PrimaryDataStoreDao;
import org.apache.cloudstack.storage.datastore.db.StoragePoolVO;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.cloud.agent.AgentManager;
import com.cloud.agent.api.Answer;
import com.cloud.agent.api.FtctlDrActionAnswer;
import com.cloud.agent.api.FtctlDrActionCommand;
import com.cloud.agent.api.FtctlDrStatusAnswer;
import com.cloud.agent.api.FtctlDrStatusCommand;
import com.cloud.dr.DrVmOperationPolicy.SourceProtection;
import com.cloud.dr.cluster.DrVmOperationGuard;
import com.cloud.dr.cluster.DrVmOperationGuard.Migration;
import com.cloud.dr.cluster.DrVmOperationGuard.Operation;
import com.cloud.dr.dao.DrPlanDao;
import com.cloud.dr.dao.DrPlanRuntimeDao;
import com.cloud.dr.dao.DrRestorePointDao;
import com.cloud.dr.dao.DrRunDao;
import com.cloud.dr.inventory.DrMoldInventoryClient;
import com.cloud.dr.orchestrator.DrOrchestrator;
import com.cloud.exception.InvalidParameterValueException;
import com.cloud.host.HostVO;
import com.cloud.host.Status;
import com.cloud.host.dao.HostDao;
import com.cloud.hypervisor.Hypervisor.HypervisorType;
import com.cloud.resource.ResourceState;
import com.cloud.storage.Storage.StoragePoolType;
import com.cloud.storage.Volume;
import com.cloud.storage.VolumeVO;
import com.cloud.storage.dao.StoragePoolHostDao;
import com.cloud.storage.dao.VolumeDao;
import com.cloud.utils.db.Transaction;
import com.cloud.utils.db.TransactionCallback;
import com.cloud.vm.VMInstanceVO;
import com.cloud.vm.VirtualMachine.State;
import com.cloud.vm.dao.VMInstanceDao;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/** Keeps the former source worker quiescent until the new VM host proves the same durable baseline. */
public class DrSourceMigrationService {
    public static final String RESERVED_STEP = "source-migration-reserved";
    private static final String CONTRACT = "dr-source-migration-v1";
    private static final Logger LOGGER = LogManager.getLogger(DrSourceMigrationService.class);

    @Inject private DrVmOperationPolicy vmPolicy;
    @Inject private DrVmSourceAuthorityService sourceAuthority;
    @Inject private DrCurrentAuthorityResolver authorityResolver;
    @Inject private DrOrchestrator orchestrator;
    @Inject private DrPlanDao planDao;
    @Inject private DrPlanRuntimeDao runtimeDao;
    @Inject private DrRunDao runDao;
    @Inject private DrRestorePointDao pointDao;
    @Inject private VMInstanceDao vmDao;
    @Inject private HostDao hostDao;
    @Inject private VolumeDao volumeDao;
    @Inject private PrimaryDataStoreDao poolDao;
    @Inject private StoragePoolHostDao poolHostDao;
    @Inject private AgentManager agentManager;

    public void check(long vmId, Long destinationHostId) {
        vmPolicy.check(vmId, Operation.MIGRATE, DrVmOperationGuard.grantFor(vmId));
        if (sourceProtection(vmId) == null) {
            return;
        }
        VMInstanceVO vm = requireRunningSource(vmId);
        if (destinationHostId != null) {
            disks(vm, vm.getHostId(), destinationHostId);
        }
    }

    public Migration begin(long vmId, long sourceHostId, long destinationHostId, boolean changesStorage) {
        vmPolicy.check(vmId, Operation.MIGRATE, DrVmOperationGuard.grantFor(vmId));
        SourceProtection protection = sourceProtection(vmId);
        if (protection == null) {
            return Migration.UNPROTECTED;
        }
        if (changesStorage) {
            throw blocked("DR_MIGRATION_STORAGE_CHANGE_BLOCKED", "DR requires the same primary storage");
        }
        VMInstanceVO vm = requireRunningSource(vmId);
        if (!Objects.equals(vm.getHostId(), sourceHostId)) {
            throw blocked("DR_MIGRATION_AUTHORITY_CHANGED", "The source VM host changed before execution");
        }
        JsonArray disks = disks(vm, sourceHostId, destinationHostId);
        long workerHostId = sourceWorker(vm, protection.planUuid);
        JsonObject packet = new JsonObject();
        packet.addProperty("contractVersion", CONTRACT);
        packet.addProperty("planUuid", protection.planUuid);
        packet.addProperty("sourceVmUuid", vm.getUuid());
        packet.addProperty("sourceInstanceName", vm.getInstanceName());
        packet.addProperty("operationUuid", UUID.randomUUID().toString());
        packet.addProperty("sourceHostUuid", hostDao.findById(sourceHostId).getUuid());
        packet.addProperty("destinationHostUuid", hostDao.findById(destinationHostId).getUuid());
        packet.add("disks", disks);
        JsonObject reserved = exchange(vmId, protection, packet, "BEGIN");
        String run = text(reserved, "runUuid");
        packet.addProperty("runUuid", run);
        packet.addProperty("pauseRunUuid", run);
        packet.add("authorityGeneration", reserved.get("authorityGeneration"));
        Handoff handoff = new Handoff(vm, protection, sourceHostId, destinationHostId, workerHostId, packet);
        try {
            handoff.quiesce();
            return handoff;
        } catch (RuntimeException failure) {
            handoff.close();
            throw failure;
        }
    }

    private SourceProtection sourceProtection(long vmId) {
        List<SourceProtection> plans = vmPolicy.sourceProtections(vmId);
        if (plans.size() > 1) {
            throw blocked("DR_MIGRATION_WORKER_BUSY", "The VM has multiple active DR source relationships");
        }
        return plans.isEmpty() ? null : plans.get(0);
    }

    private VMInstanceVO requireRunningSource(long vmId) {
        VMInstanceVO vm = vmDao.findById(vmId);
        if (vm == null || vm.getHostId() == null || vm.getState() != State.Running
                || vm.getHypervisorType() != HypervisorType.KVM) {
            throw blocked("DR_MIGRATION_SOURCE_UNAVAILABLE", "The protected KVM source must be running on a known host");
        }
        return vm;
    }

    private JsonArray disks(VMInstanceVO vm, long sourceHostId, long destinationHostId) {
        HostVO source = hostDao.findById(sourceHostId);
        HostVO destination = hostDao.findById(destinationHostId);
        if (source == null || destination == null || sourceHostId == destinationHostId
                || destination.getStatus() != Status.Up || destination.getResourceState() != ResourceState.Enabled
                || destination.getHypervisorType() != HypervisorType.KVM
                || !Objects.equals(source.getClusterId(), destination.getClusterId())) {
            throw blocked("DR_MIGRATION_STORAGE_CHANGE_BLOCKED", "Both hosts must be in the same KVM cluster");
        }
        JsonArray disks = new JsonArray();
        for (VolumeVO volume : volumeDao.findByInstance(vm.getId()).stream()
                .sorted(Comparator.comparingLong(VolumeVO::getId)).collect(Collectors.toList())) {
            if (volume.getRemoved() != null) {
                continue;
            }
            StoragePoolVO pool = volume.getPoolId() == null ? null : poolDao.findById(volume.getPoolId());
            if (volume.getState() != Volume.State.Ready || volume.getSize() == null || volume.getSize() <= 0
                    || pool == null || poolHostDao.findByPoolHost(pool.getId(), destinationHostId) == null
                    || poolHostDao.findByPoolHost(pool.getId(), sourceHostId) == null) {
                throw blocked("DR_MIGRATION_STORAGE_CHANGE_BLOCKED", "The destination must access every original disk pool");
            }
            boolean rbd = pool.getPoolType() == StoragePoolType.RBD;
            if (!rbd && pool.getPoolType() != StoragePoolType.SharedMountPoint) {
                throw blocked("DR_MIGRATION_STORAGE_CHANGE_BLOCKED", "The shared disk type is unsupported for DR migration");
            }
            String path = DrMoldInventoryClient.canonicalStoragePath(pool.getPoolType().name(), pool.getPath(), volume.getPath());
            if (path == null) {
                throw blocked("DR_MIGRATION_STORAGE_CHANGE_BLOCKED", "A protected disk has no canonical storage path");
            }
            JsonObject disk = new JsonObject();
            disk.addProperty("device", rbd ? path : volume.getUuid());
            disk.addProperty("sourcePath", path);
            disk.addProperty("sizeBytes", volume.getSize());
            disk.addProperty("sourceType", rbd ? "rbd" : "file");
            disk.addProperty("poolUuid", pool.getUuid());
            disks.add(disk);
        }
        if (disks.size() == 0) {
            throw blocked("DR_MIGRATION_STORAGE_CHANGE_BLOCKED", "No protected source disks could be found");
        }
        return disks;
    }

    private long sourceWorker(VMInstanceVO vm, String plan) {
        Long owner = null;
        List<HostVO> workers = new ArrayList<>(hostDao.listAllHostsUpByZoneAndHypervisor(vm.getDataCenterId(), HypervisorType.KVM));
        // Placement excludes draining hosts. Their existing source worker still owns the checkpoint.
        HostVO source = hostDao.findById(vm.getHostId());
        if (source != null && source.getStatus() == Status.Up && source.getHypervisorType() == HypervisorType.KVM
                && source.getDataCenterId() == vm.getDataCenterId()
                && (source.getResourceState() == ResourceState.PrepareForMaintenance
                    || source.getResourceState() == ResourceState.ErrorInPrepareForMaintenance)
                && workers.stream().noneMatch(host -> host.getId() == source.getId())) {
            workers.add(source);
        }
        for (HostVO host : workers) {
            FtctlDrStatusAnswer status = status(host.getId(), plan, vm.getUuid());
            if (status != null && Boolean.TRUE.equals(status.getSchedulerPidAlive())
                    && status.getStatusJson() != null
                    && isForwardWorker(parse(status.getStatusJson()))
                    && "READY".equals(status.getLatestCompletedCheckpointState())) {
                if (owner != null) {
                    throw blocked("DR_MIGRATION_WORKER_BUSY", "More than one source worker has a durable checkpoint");
                }
                owner = host.getId();
            }
        }
        if (owner == null) {
            throw blocked("DR_MIGRATION_WORKER_BUSY", "No active source worker has published a READY checkpoint");
        }
        return owner;
    }

    private static boolean isForwardWorker(JsonObject status) {
        String side = text(status, "active_side");
        if ("SOURCE".equals(side)) {
            return true;
        }
        // A recovered forward scheduler can have no local active-side field.
        // The coordinator confirms SOURCE and QUIESCE verifies the local Plan/VM binding.
        String action = Objects.toString(text(status, "action"), "");
        return (side == null || side.isBlank())
                && List.of("dr-sync-start", "dr-sync-recover", "dr-sync-resume").contains(action);
    }

    private FtctlDrStatusAnswer status(long hostId, String plan, String vm) {
        FtctlDrStatusCommand command = new FtctlDrStatusCommand(plan, null, FtctlDrStatusCommand.StatusScope.PLAN_AUTHORITY);
        command.setSourceVmUuid(vm);
        command.setWait(5);
        command.setBypassHostMaintenance(true);
        Answer response = agentManager.easySend(hostId, command);
        if (response instanceof FtctlDrStatusAnswer && plan.equals(((FtctlDrStatusAnswer) response).getPlanUuid())) {
            return (FtctlDrStatusAnswer) response;
        }
        return null;
    }

    private JsonObject phase(long hostId, JsonObject packet, String phase) {
        JsonObject request = packet.deepCopy();
        request.addProperty("phase", phase);
        String plan = text(packet, "planUuid");
        String run = text(packet, "runUuid");
        FtctlDrActionCommand command = new FtctlDrActionCommand(FtctlDrActionCommand.Action.SOURCE_MIGRATION_CHECK, plan, run);
        command.setArtifactSpecJson(request.toString());
        command.setWaitForCompletion(true);
        command.setWait(25);
        command.setBypassHostMaintenance(true);
        Answer response = agentManager.easySend(hostId, command);
        if (!(response instanceof FtctlDrActionAnswer) || ((FtctlDrActionAnswer) response).getStatusJson() == null) {
            throw blocked("DR_MIGRATION_AGENT_UNAVAILABLE", "The host did not return migration evidence");
        }
        JsonObject proof = parse(((FtctlDrActionAnswer) response).getStatusJson());
        if (!plan.equals(text(proof, "planUuid")) || !run.equals(text(proof, "runUuid"))
                || !phase.equals(text(proof, "phase")) || !CONTRACT.equals(text(proof, "contractVersion"))) {
            throw blocked("DR_MIGRATION_AGENT_UNAVAILABLE", "The host returned evidence for a different migration");
        }
        return proof;
    }

    private static JsonObject ready(JsonObject proof) {
        if (proof.has("ready") && proof.get("ready").getAsBoolean() && proof.has("evidence")) {
            return proof.getAsJsonObject("evidence");
        }
        String error = text(proof, "error_code");
        throw blocked(error != null && error.startsWith("DR_MIGRATION_") ? error : "DR_MIGRATION_AGENT_UNAVAILABLE",
                Objects.toString(text(proof, "message"), "Source migration evidence was rejected"));
    }

    private JsonObject exchange(long vmId, SourceProtection protection, JsonObject packet, String operation) {
        JsonObject request = packet.deepCopy();
        request.addProperty("operation", operation);
        return protection.plan == null ? sourceAuthority.coordinateMigration(vmId, protection.planUuid, request)
                : parse(coordinate(request.toString()));
    }

    private final class Handoff implements Migration {
        private final VMInstanceVO before;
        private final SourceProtection protection;
        private final long source;
        private final long destination;
        private final long worker;
        private final JsonObject packet;
        private boolean moved;
        private boolean recovered;

        private Handoff(VMInstanceVO before, SourceProtection protection, long source, long destination,
                long worker, JsonObject packet) {
            this.before = before;
            this.protection = protection;
            this.source = source;
            this.destination = destination;
            this.worker = worker;
            this.packet = packet;
        }

        private void quiesce() {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(105);
            while (System.nanoTime() < deadline) {
                FtctlDrStatusAnswer status = status(worker, protection.planUuid, before.getUuid());
                if (status != null && status.getLatestCompletedCheckpointRef() != null
                        && "READY".equals(status.getLatestCompletedCheckpointState())) {
                    packet.addProperty("checkpointRef", status.getLatestCompletedCheckpointRef());
                    JsonObject proof = phase(worker, packet, "QUIESCE");
                    if (!proof.has("retryable") || !proof.get("retryable").getAsBoolean()) {
                        packet.add("worker", ready(proof));
                        packet.add("before", ready(phase(source, packet, "CAPTURE")).getAsJsonObject("disks"));
                        awaitCommittedBaseline();
                        return;
                    }
                }
                delay();
            }
            throw blocked("DR_MIGRATION_WORKER_BUSY", "The source did not reach a safe replication boundary");
        }

        private void awaitCommittedBaseline() {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(95);
            while (System.nanoTime() < deadline) {
                JsonObject result = exchange(before.getId(), protection, packet, "CHECK");
                if (result.has("checkpointCommitted") && result.get("checkpointCommitted").getAsBoolean()) {
                    return;
                }
                delay();
            }
            throw blocked("DR_MIGRATION_CHECKPOINT_PENDING", "The controller has not yet committed the verified checkpoint");
        }

        @Override
        public void complete() {
            moved = true;
            VMInstanceVO current = requireRunningSource(before.getId());
            if (!Objects.equals(current.getHostId(), destination)
                    || !disks(current, source, destination).equals(packet.get("disks"))) {
                throw blocked("DR_MIGRATION_RESEED_REQUIRED", "VM placement or the original disk set changed after migration");
            }
            awaitCommittedBaseline();
            packet.addProperty("prepareWorker", worker != destination);
            JsonObject proof = ready(phase(destination, packet, "VERIFY"));
            if (!packet.get("before").equals(proof.get("disks"))) {
                throw blocked("DR_MIGRATION_RESEED_REQUIRED", "The destination returned a different durable baseline");
            }
            if (worker != destination) {
                ready(phase(worker, packet, "RETIRE"));
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(25);
                while (System.nanoTime() < deadline) {
                    FtctlDrStatusAnswer status = status(worker, protection.planUuid, before.getUuid());
                    if (status != null && Boolean.FALSE.equals(status.getSchedulerPidAlive())) {
                        break;
                    }
                    delay();
                }
                FtctlDrStatusAnswer status = status(worker, protection.planUuid, before.getUuid());
                if (status == null || !Boolean.FALSE.equals(status.getSchedulerPidAlive())) {
                    throw blocked("DR_MIGRATION_WORKER_BUSY", "The former source worker has not stopped");
                }
            } else {
                ready(phase(worker, packet, "ABORT"));
            }
            exchange(before.getId(), protection, packet, worker == destination ? "FINISH" : "RECOVER");
            recovered = true;
        }

        @Override
        public void close() {
            if (recovered) {
                return;
            }
            boolean safe = false;
            try {
                VMInstanceVO current = vmDao.findById(before.getId());
                if (!moved && current != null && current.getState() == State.Running
                        && Objects.equals(current.getHostId(), source)) {
                    if (packet.has("before")) {
                        ready(phase(source, packet, "VERIFY"));
                    }
                    if (packet.has("checkpointRef")) {
                        ready(phase(worker, packet, "ABORT"));
                    }
                    safe = true;
                }
            } catch (RuntimeException e) {
                LOGGER.warn("DR migration {} could not restore the original worker", text(packet, "runUuid"), e);
            }
            try {
                exchange(before.getId(), protection, packet, safe ? "ABORT" : "HOLD");
            } catch (RuntimeException e) {
                LOGGER.error("DR migration {} could not release the coordinator reservation", text(packet, "runUuid"), e);
            }
        }
    }

    public String coordinate(String json) {
        JsonObject request = parse(json);
        String operation = text(request, "operation");
        String planUuid = uuid(request, "planUuid");
        String vmUuid = uuid(request, "sourceVmUuid");
        String attempt = uuid(request, "operationUuid");
        DrPlanVO plan = planDao.findByUuid(planUuid);
        if (!CONTRACT.equals(text(request, "contractVersion")) || !DrVmSourceAuthorityService.isAblestackDr(plan)
                || plan.getRemoved() != null || !vmUuid.equals(plan.getSourceExternalRef())) {
            throw blocked("DR_MIGRATION_AUTHORITY_CHANGED", "This plan does not own the requested KVM source");
        }
        JsonObject result = "BEGIN".equals(operation) ? reserve(plan, vmUuid, attempt, request)
                : finish(plan, attempt, request, operation);
        return result.toString();
    }

    private JsonObject reserve(DrPlanVO plan, String vm, String attempt, JsonObject request) {
        var authority = sourceAuthority.local(plan, vm);
        if (!authority.isConfirmed() || !DrConstants.PLAN_STATE_READY.equals(plan.getState())) {
            throw blocked("DR_MIGRATION_AUTHORITY_CHANGED", "The protection plan is not READY with confirmed source authority");
        }
        JsonObject intent = new JsonObject();
        intent.addProperty("trigger", DrVmOperationGuard.SOURCE_MIGRATION_TRIGGER);
        intent.addProperty("actionIntent", DrConstants.RUN_TYPE_RECOVER_SYNC);
        intent.addProperty("sourceVmUuid", vm);
        intent.addProperty("sourceHostUuid", uuid(request, "sourceHostUuid"));
        intent.addProperty("destinationHostUuid", uuid(request, "destinationHostUuid"));
        intent.addProperty("authorityGeneration", authority.getGeneration());
        DrRunVO run = orchestrator.createRun(plan.getId(), DrConstants.RUN_TYPE_RECOVER_SYNC, attempt,
                CallContext.current() == null ? null : CallContext.current().getCallingUserId(), null, intent.toString());
        JsonObject response = new JsonObject();
        response.addProperty("runUuid", run.getUuid());
        response.addProperty("authorityGeneration", authority.getGeneration());
        return response;
    }

    public static boolean isMigrationRun(DrRunVO run) {
        if (run == null || !DrConstants.RUN_TYPE_RECOVER_SYNC.equals(run.getRunType()) || run.getRequestJson() == null) {
            return false;
        }
        try {
            return DrVmOperationGuard.SOURCE_MIGRATION_TRIGGER.equals(text(parse(run.getRequestJson()), "trigger"));
        } catch (InvalidParameterValueException malformed) {
            return false;
        }
    }

    public static boolean hasMigrationReservation(DrRunVO run) {
        return isMigrationRun(run) && run.getCompleted() == null
                && text(parse(run.getRequestJson()), "migrationCheckpointRef") == null;
    }

    private JsonObject finish(DrPlanVO plan, String attempt, JsonObject request, String operation) {
        DrRunVO selected = runDao.findByPlanIdAndIdempotencyKey(plan.getId(), attempt);
        if (selected == null || !selected.getUuid().equals(text(request, "runUuid"))) {
            throw blocked("DR_MIGRATION_AUTHORITY_CHANGED", "The plan has no matching migration reservation");
        }
        DrRunVO completed = Transaction.execute((TransactionCallback<DrRunVO>) status -> {
            DrRunVO run = runDao.lockRow(selected.getId(), true);
            JsonObject intent = parse(run.getRequestJson());
            if (!DrVmOperationGuard.SOURCE_MIGRATION_TRIGGER.equals(text(intent, "trigger"))
                    || !Objects.equals(text(intent, "sourceVmUuid"), text(request, "sourceVmUuid"))
                    || !Objects.equals(text(intent, "sourceHostUuid"), text(request, "sourceHostUuid"))
                    || !Objects.equals(text(intent, "destinationHostUuid"), text(request, "destinationHostUuid"))) {
                throw blocked("DR_MIGRATION_AUTHORITY_CHANGED", "The migration identity changed");
            }
            if (!hasMigrationReservation(run)) {
                if ("RECOVER".equals(operation) && request.has("checkpointRef")
                        && Objects.equals(text(intent, "migrationCheckpointRef"), text(request, "checkpointRef"))) {
                    return run;
                }
                throw blocked("DR_MIGRATION_AUTHORITY_CHANGED", "The migration reservation already changed");
            }
            if ("HOLD".equals(operation) || "ABORT".equals(operation)) {
                run.setState("HOLD".equals(operation) ? DrConstants.RUN_STATE_FAILED : DrConstants.RUN_STATE_CANCELED);
                run.setCompleted(new Date());
                run.setCurrentStepName("source-migration-stopped");
                if ("HOLD".equals(operation)) {
                    run.setErrorCode("DR_MIGRATION_RESEED_REQUIRED");
                    run.setErrorMessage("Source migration requires storage baseline reconciliation before recovery");
                    DrPlanRuntimeVO runtime = runtimeDao.findByPlanId(plan.getId());
                    if (runtime != null) {
                        runtime.setSchedulerDesiredState("PAUSED");
                        runtimeDao.update(runtime.getId(), runtime);
                    }
                }
            } else {
                var authority = authorityResolver.resolve(planDao.findById(plan.getId()));
                if (!authority.isConsistent() || authority.getTransitionRunUuid() != null
                        || !DrConstants.AUTHORITY_SIDE_SOURCE.equals(authority.getAuthoritySide())) {
                    throw blocked("DR_MIGRATION_AUTHORITY_CHANGED", "The plan no longer confirms source write authority");
                }
                if ("CHECK".equals(operation)) {
                    return run;
                }
                if ("FINISH".equals(operation)) {
                    run.setState(DrConstants.RUN_STATE_SUCCEEDED);
                    run.setCompleted(new Date());
                    run.setCurrentStepName("source-migration-completed");
                } else if ("RECOVER".equals(operation)) {
                    String ref = text(request, "checkpointRef");
                    if (!checkpointCommitted(plan, ref)) {
                        throw blocked("DR_MIGRATION_RESEED_REQUIRED", "The controller has not committed the verified recovery point");
                    }
                    intent.addProperty("migrationCheckpointRef", ref);
                    run.setRequestJson(intent.toString());
                    run.setCurrentStepName("source-migration-recovery");
                    run.setState(DrConstants.RUN_STATE_QUEUED);
                } else {
                    throw blocked("DR_MIGRATION_CONTRACT_INVALID", "Unsupported coordinator operation");
                }
            }
            runDao.update(run.getId(), run);
            return run;
        });
        if ("RECOVER".equals(operation)) {
            orchestrator.executeRun(completed.getId());
        }
        JsonObject response = new JsonObject();
        response.addProperty("runUuid", completed.getUuid());
        response.addProperty("state", completed.getState());
        if ("CHECK".equals(operation)) {
            response.addProperty("checkpointCommitted", checkpointCommitted(plan, text(request, "checkpointRef")));
        }
        return response;
    }

    private boolean checkpointCommitted(DrPlanVO plan, String ref) {
        DrRestorePointVO point = ref == null ? null : pointDao.findByPlanIdAndSourceSnapshotRef(plan.getId(), ref);
        return point != null && point.getCheckpointSequence() != null && point.getTargetReadyAt() != null
                && "READY".equals(point.getState());
    }

    private static void delay() {
        try {
            TimeUnit.SECONDS.sleep(2);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw blocked("DR_MIGRATION_WORKER_BUSY", "Migration was interrupted at the replication boundary");
        }
    }

    private static JsonObject parse(String json) {
        try {
            return JsonParser.parseString(json).getAsJsonObject();
        } catch (RuntimeException e) {
            throw blocked("DR_MIGRATION_CONTRACT_INVALID", "Expected a source migration contract object");
        }
    }

    private static String text(JsonObject json, String field) {
        return json.has(field) && json.get(field).isJsonPrimitive() ? json.get(field).getAsString() : null;
    }

    private static String uuid(JsonObject json, String field) {
        try {
            return UUID.fromString(text(json, field)).toString();
        } catch (IllegalArgumentException | NullPointerException e) {
            throw blocked("DR_MIGRATION_CONTRACT_INVALID", "A valid " + field + " is required");
        }
    }

    private static InvalidParameterValueException blocked(String code, String details) {
        return new InvalidParameterValueException(code + ": " + details);
    }
}
