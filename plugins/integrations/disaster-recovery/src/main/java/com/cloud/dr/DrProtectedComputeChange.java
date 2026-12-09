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

import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import javax.inject.Inject;

import org.apache.cloudstack.context.CallContext;
import com.cloud.dr.DrVmOperationPolicy.SourceProtection;
import com.cloud.dr.cluster.DrVmOperationGuard.Grant;
import com.cloud.dr.cluster.DrVmOperationGuard.OfferingChange;
import com.cloud.dr.cluster.DrVmOperationGuard.Operation;
import com.cloud.dr.dao.DrPlanDao;
import com.cloud.dr.dao.DrSiteDao;
import com.cloud.dr.dao.DrCutoverSessionDao;
import com.cloud.dr.inventory.DrMoldInventoryClient;
import com.cloud.dr.dao.DrRunDao;
import com.cloud.dr.orchestrator.DrOrchestrator;
import com.cloud.exception.InvalidParameterValueException;
import com.cloud.service.dao.ServiceOfferingDao;
import com.cloud.storage.VolumeVO;
import com.cloud.storage.dao.VolumeDao;
import com.cloud.utils.db.Transaction;
import com.cloud.utils.db.TransactionCallback;
import com.cloud.vm.VMInstanceVO;
import com.cloud.vm.VirtualMachine.State;
import com.cloud.vm.dao.VMInstanceDao;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

public class DrProtectedComputeChange {
    public static final String CONTRACT = "dr-protected-compute-v1";
    public static final String RUN_TYPE = "PROTECTED_COMPUTE_CHANGE";
    public static final String SOURCE_SPEC = "protectedSourceSpec";
    public static final String BEFORE = "beforeComputeChange";
    public static final String AFTER = "afterComputeChange";
    public static final String SIDE = "computeChangeSide";

    @Inject private DrVmOperationPolicy policy;
    @Inject private DrVmSourceAuthorityService sourceAuthority;
    @Inject private DrOrchestrator orchestrator;
    @Inject private DrPlanDao planDao;
    @Inject private DrSiteDao siteDao;
    @Inject private DrSiteCredentialService credentialService;
    @Inject private DrMoldInventoryClient remoteInventory;
    @Inject private DrCutoverSessionDao cutoverDao;
    @Inject private DrRunDao runDao;
    @Inject private VMInstanceDao vmDao;
    @Inject private VolumeDao volumeDao;
    @Inject private ServiceOfferingDao offeringDao;

    public OfferingChange begin(long vmId, long offeringId, boolean changesStorage, Grant grant) {
        policy.check(vmId, Operation.CHANGE_OFFERING, grant);
        List<SourceProtection> sources = policy.sourceProtections(vmId);
        DrPlanVO target = policy.protectedTargetPlan(vmId);
        if (sources.isEmpty() && target == null) {
            return OfferingChange.UNPROTECTED;
        }
        if (changesStorage) {
            throw rejected("PROTECTED_COMPUTE_STORAGE_CHANGE", "A protected offering change must keep the current disks and storage");
        }
        if (grant != null && grant.permits(vmId, Operation.CHANGE_OFFERING)) {
            return OfferingChange.COMPUTE_ONLY;
        }
        if (sources.size() > 1 || !sources.isEmpty() && target != null) {
            throw rejected("INCONSISTENT_OWNERSHIP", "The VM has more than one protected relationship");
        }

        VMInstanceVO vm = vmDao.findById(vmId);
        var requested = offeringDao.findById(offeringId);
        if (vm == null || vm.getState() != State.Stopped || requested == null) {
            throw rejected("PROTECTED_COMPUTE_REQUIRES_STOP", "The protected VM must be stopped");
        }
        SourceProtection source = sources.isEmpty() ? null : sources.get(0);
        JsonObject request = new JsonObject();
        request.addProperty("contractVersion", CONTRACT);
        request.addProperty("operation", "BEGIN");
        request.addProperty("planUuid", source == null ? target.getUuid() : source.planUuid);
        request.addProperty("sourceVmUuid", vm.getUuid());
        request.addProperty("operationUuid", UUID.randomUUID().toString());
        request.addProperty(SIDE, source == null ? DrConstants.AUTHORITY_SIDE_TARGET : DrConstants.AUTHORITY_SIDE_SOURCE);
        request.addProperty("requestedOffering", requested.getUuid());
        request.add(BEFORE, snapshot(vm));
        String runUuid = field(exchange(vmId, source, request), "runUuid");
        request.addProperty("runUuid", runUuid);
        DrVmOperationLocks lock;
        try {
            lock = DrVmOperationLocks.lockResource(vmId);
        } catch (RuntimeException busy) {
            request.addProperty("operation", "ABORT");
            exchange(vmId, source, request);
            throw busy;
        }
        Change change = new Change(vmId, source, request, lock);
        try {
            VMInstanceVO lockedVm = vmDao.findById(vmId);
            if (lockedVm == null || lockedVm.getState() != State.Stopped || !snapshot(lockedVm).equals(request.get(BEFORE))) {
                throw rejected("PROTECTED_COMPUTE_STATE_CHANGED", "The VM changed after compute reservation");
            }
            return change;
        } catch (RuntimeException failure) {
            change.close();
            throw failure;
        }
    }

    private JsonObject exchange(long vmId, SourceProtection source, JsonObject request) {
        return source != null && source.plan == null
                ? sourceAuthority.coordinateMigration(vmId, source.planUuid, request)
                : coordinate(request);
    }

    private final class Change implements OfferingChange {
        private final long vmId;
        private final SourceProtection source;
        private final JsonObject request;
        private final DrVmOperationLocks lock;
        private boolean complete;

        private Change(long vmId, SourceProtection source, JsonObject request, DrVmOperationLocks lock) {
            this.vmId = vmId;
            this.source = source;
            this.request = request;
            this.lock = lock;
        }

        @Override
        public boolean isComputeOnly() {
            return true;
        }

        @Override
        public void complete() {
            request.addProperty("operation", "COMPLETE");
            request.add(AFTER, snapshot(vmDao.findById(vmId)));
            JsonObject result = exchange(vmId, source, request);
            complete = true;
            if (!DrConstants.RUN_STATE_SUCCEEDED.equals(field(result, "state"))) {
                throw rejected("PROTECTED_COMPUTE_SPEC_CHANGED", "The applied offering and disk inventory could not be verified");
            }
        }

        @Override
        public void close() {
            try {
                if (!complete) {
                    request.addProperty("operation", "ABORT");
                    exchange(vmId, source, request);
                }
            } finally {
                lock.close();
            }
        }
    }

    public JsonObject coordinate(JsonObject request) {
        String planUuid = uuid(request, "planUuid");
        String vmUuid = uuid(request, "sourceVmUuid");
        String operation = field(request, "operation");
        String attempt = uuid(request, "operationUuid");
        DrPlanVO plan = planDao.findByUuid(planUuid);
        if (!CONTRACT.equals(field(request, "contractVersion")) || !DrVmSourceAuthorityService.isAblestackDr(plan)
                || plan.getRemoved() != null) {
            throw rejected("PROTECTED_COMPUTE_AUTHORITY_CHANGED", "The plan does not own a protected Mold VM");
        }
        return "BEGIN".equals(operation) ? reserve(plan, vmUuid, attempt, request)
                : finish(plan, vmUuid, attempt, operation, request);
    }

    private JsonObject reserve(DrPlanVO plan, String vmUuid, String attempt, JsonObject request) {
        String side = field(request, SIDE);
        if (DrConstants.AUTHORITY_SIDE_SOURCE.equals(side)) {
            var authority = sourceAuthority.withSnapshotCheckpoint(plan, vmUuid);
            if (!vmUuid.equals(plan.getSourceExternalRef()) || !authority.isConfirmed()
                    || !DrConstants.AUTHORITY_SIDE_SOURCE.equals(authority.getSide())
                    || authority.getRunUuid() != null || authority.getCheckpointRef() == null) {
                throw rejected("PROTECTED_COMPUTE_AUTHORITY_CHANGED", "Current source ownership and READY are required");
            }
        } else {
            VMInstanceVO vm = vmDao.findByUuid(vmUuid);
            if (!DrConstants.AUTHORITY_SIDE_TARGET.equals(side) || vm == null
                    || !DrConstants.AUTHORITY_SIDE_TARGET.equals(plan.getActiveSide())
                    || policy.protectedTargetPlan(vm.getId()) == null
                    || !Objects.equals(policy.protectedTargetPlan(vm.getId()).getId(), plan.getId())) {
                throw rejected("PROTECTED_COMPUTE_AUTHORITY_CHANGED", "Current target ownership is required");
            }
            policy.check(vm.getId(), Operation.CHANGE_OFFERING, null);
        }
        JsonObject audit = new JsonObject();
        audit.addProperty(SIDE, side);
        audit.addProperty("vmUuid", vmUuid);
        audit.addProperty("requestedOffering", uuid(request, "requestedOffering"));
        audit.add(BEFORE, request.getAsJsonObject(BEFORE));
        CallContext context = CallContext.current();
        DrRunVO run = orchestrator.createRun(plan.getId(), RUN_TYPE, attempt,
                context == null ? null : context.getCallingUserId(), null, audit.toString());
        return receipt(run.getUuid());
    }

    private JsonObject finish(DrPlanVO plan, String vmUuid, String attempt, String operation, JsonObject request) {
        DrRunVO selected = runDao.findByPlanIdAndIdempotencyKey(plan.getId(), attempt);
        if (selected == null || !RUN_TYPE.equals(selected.getRunType()) || !selected.getUuid().equals(uuid(request, "runUuid"))
                || !List.of("COMPLETE", "ABORT").contains(operation)) {
            throw rejected("PROTECTED_COMPUTE_AUTHORITY_CHANGED", "No matching compute reservation");
        }
        return Transaction.execute((TransactionCallback<JsonObject>) status -> {
            DrRunVO run = runDao.lockRow(selected.getId(), true);
            JsonObject audit = DrRunTargetCompute.request(run.getRequestJson());
            if (!vmUuid.equals(field(audit, "vmUuid"))) {
                throw rejected("PROTECTED_COMPUTE_AUTHORITY_CHANGED", "The reserved VM has changed");
            }
            if (run.getCompleted() == null) {
                JsonObject after = request.getAsJsonObject(AFTER);
                boolean succeeded = "COMPLETE".equals(operation) && after != null
                        && Objects.equals(audit.getAsJsonObject(BEFORE).get("disks"), after.get("disks"))
                        && Objects.equals(field(after, DrRunTargetCompute.OFFERING), field(audit, "requestedOffering"));
                if (after != null) {
                    audit.add(AFTER, after);
                }
                run.setRequestJson(audit.toString());
                run.setState(succeeded ? DrConstants.RUN_STATE_SUCCEEDED : DrConstants.RUN_STATE_FAILED);
                run.setCurrentStepName(succeeded ? "protected-compute-changed" : "protected-compute-incomplete");
                run.setCompleted(new Date());
                runDao.update(run.getId(), run);
            }
            JsonObject result = receipt(run.getUuid());
            result.addProperty("state", run.getState());
            return result;
        });
    }

    public JsonObject snapshot(VMInstanceVO vm) {
        if (vm == null || vm.getRemoved() != null) {
            throw rejected("PROTECTED_COMPUTE_STATE_CHANGED", "The protected VM is unavailable");
        }
        var offering = offeringDao.findByIdIncludingRemoved(vm.getId(), vm.getServiceOfferingId());
        if (offering == null || offering.getCpu() == null || offering.getSpeed() == null || offering.getRamSize() == null) {
            throw rejected("PROTECTED_COMPUTE_STATE_CHANGED", "The current compute offering could not be verified");
        }
        JsonObject spec = new DrRunTargetCompute(offering.getUuid(), offering.getCpu(), offering.getSpeed(), offering.getRamSize()).json();
        spec.addProperty("vmUuid", vm.getUuid());
        JsonArray disks = new JsonArray();
        volumeDao.findByInstance(vm.getId()).stream().filter(v -> v.getRemoved() == null)
                .sorted(Comparator.comparing(VolumeVO::getUuid)).forEach(volume -> {
                    JsonObject disk = new JsonObject();
                    disk.addProperty("id", volume.getUuid());
                    disk.addProperty("type", volume.getVolumeType().name());
                    disk.addProperty("sizeBytes", volume.getSize());
                    disk.addProperty("poolId", volume.getPoolId());
                    disk.addProperty("path", volume.getPath());
                    disks.add(disk);
                });
        spec.add("disks", disks);
        return spec;
    }

    public JsonObject planSpecifications(DrPlanVO plan, DrReplicaVO replica) {
        JsonObject result = new JsonObject();
        if (!DrVmSourceAuthorityService.isAblestackDr(plan)) {
            return result;
        }
        JsonObject mapping = DrRunTargetCompute.request(plan.getMappingJson());
        JsonObject planTarget = new JsonObject();
        copy(mapping, "targetComputeRef", planTarget, DrRunTargetCompute.OFFERING);
        copy(mapping, "targetCpuNumber", planTarget, DrRunTargetCompute.CPU);
        copy(mapping, "targetCpuSpeed", planTarget, DrRunTargetCompute.SPEED);
        copy(mapping, "targetMemory", planTarget, DrRunTargetCompute.MEMORY);
        if (!planTarget.entrySet().isEmpty()) {
            result.add("planTarget", describe(planTarget));
        }

        JsonObject source = DrConstants.AUTHORITY_SIDE_TARGET.equals(plan.getActiveSide()) ? cutoverSourceSpec(plan) : null;
        if (source == null) {
            for (DrRunVO run : runDao.listSuccessfulByPlanAndType(plan.getId(), RUN_TYPE)) {
                JsonObject audit = DrRunTargetCompute.request(run.getRequestJson());
                if (DrConstants.AUTHORITY_SIDE_SOURCE.equals(field(audit, SIDE))) {
                    source = audit.getAsJsonObject(AFTER);
                    break;
                }
            }
        }
        if (source == null) {
            JsonObject mapped = object(object(mapping, "source"), "hardware");
            source = new JsonObject();
            copy(mapped, "cpuCount", source, DrRunTargetCompute.CPU);
            copy(mapped, "memoryMiB", source, DrRunTargetCompute.MEMORY);
        }
        if (!source.entrySet().isEmpty()) {
            result.add("source", describe(source));
        }
        if (DrConstants.AUTHORITY_SIDE_TARGET.equals(plan.getActiveSide()) && replica != null && replica.getTargetVmId() != null) {
            VMInstanceVO vm = vmDao.findById(replica.getTargetVmId());
            if (vm != null && vm.getRemoved() == null) {
                var offering = offeringDao.findByIdIncludingRemoved(vm.getId(), vm.getServiceOfferingId());
                if (offering != null && offering.getCpu() != null && offering.getSpeed() != null && offering.getRamSize() != null) {
                    result.add("operatingTarget", describe(new DrRunTargetCompute(offering.getUuid(),
                            offering.getCpu(), offering.getSpeed(), offering.getRamSize()).json()));
                }
            }
        }
        return result;
    }

    public JsonObject describe(JsonObject spec) {
        JsonObject visible = new JsonObject();
        if (spec == null) {
            return visible;
        }
        for (String key : List.of(DrRunTargetCompute.OFFERING, DrRunTargetCompute.CPU,
                DrRunTargetCompute.SPEED, DrRunTargetCompute.MEMORY)) {
            copy(spec, key, visible, key);
        }
        String offeringUuid = field(spec, DrRunTargetCompute.OFFERING);
        if (offeringUuid != null) {
            var offering = offeringDao.findByUuid(offeringUuid);
            if (offering != null) {
                visible.addProperty("offeringName", offering.getName());
            }
        }
        if (spec.has("disks") && spec.get("disks").isJsonArray()) {
            visible.addProperty("diskCount", spec.getAsJsonArray("disks").size());
        }
        return visible;
    }

    private static void copy(JsonObject from, String key, JsonObject to, String targetKey) {
        if (from.has(key) && from.get(key).isJsonPrimitive()) {
            to.add(targetKey, from.get(key).deepCopy());
        }
    }

    private static JsonObject object(JsonObject parent, String key) {
        return parent.has(key) && parent.get(key).isJsonObject() ? parent.getAsJsonObject(key) : new JsonObject();
    }

    public JsonObject currentSourceSpec(DrPlanVO plan) {
        VMInstanceVO vm = vmDao.findByUuid(plan.getSourceExternalRef());
        if (vm != null && vm.getRemoved() == null) {
            return snapshot(vm);
        }
        DrSiteVO site = siteDao.findById(plan.getSourceSiteId());
        try (var credential = credentialService.resolveCredential(site)) {
            return remoteInventory.getVirtualMachineComputeSpec(credential, plan.getSourceExternalRef());
        }
    }

    public JsonObject cutoverSourceSpec(DrPlanVO plan) {
        DrCutoverSessionVO cutover = cutoverDao.findCommittedTargetAuthorityByPlanId(plan.getId());
        if (cutover == null) {
            cutover = cutoverDao.findLatestByPlanId(plan.getId());
        }
        DrRunVO run = cutover == null ? null : runDao.findById(cutover.getRunId());
        return run == null ? null : DrRunTargetCompute.request(run.getRequestJson()).getAsJsonObject(SOURCE_SPEC);
    }

    public void verifyOriginalSpec(DrPlanVO plan) {
        JsonObject expected = cutoverSourceSpec(plan);
        if (expected != null && !expected.equals(currentSourceSpec(plan))) {
            throw rejected("PROTECTED_COMPUTE_SPEC_CHANGED", "The original VM offering or protected disks differ from cutover");
        }
    }

    private static JsonObject receipt(String run) {
        JsonObject result = new JsonObject();
        result.addProperty("runUuid", run);
        return result;
    }

    private static String field(JsonObject value, String key) {
        return value.has(key) && value.get(key).isJsonPrimitive() ? value.get(key).getAsString() : null;
    }

    private static String uuid(JsonObject value, String key) {
        try {
            return UUID.fromString(field(value, key)).toString();
        } catch (RuntimeException e) {
            throw rejected("PROTECTED_COMPUTE_STATE_CHANGED", "Invalid compute reservation identity");
        }
    }

    private static InvalidParameterValueException rejected(String reason, String message) {
        return new InvalidParameterValueException("DR_VM_OPERATION_BLOCKED: operation=change_offering reason=" + reason + ". " + message);
    }
}
