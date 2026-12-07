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
package com.cloud.ftctl;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

import javax.inject.Inject;

import com.cloud.ftctl.dao.FtctlProtectionDao;
import com.cloud.ftctl.dao.FtctlProtectionVolumeDao;
import com.cloud.host.Status;
import com.cloud.host.dao.HostDao;
import com.cloud.storage.VolumeVO;
import com.cloud.storage.dao.VolumeDao;
import com.cloud.utils.db.GlobalLock;
import com.cloud.vm.VirtualMachine.State;
import com.cloud.vm.VMInstanceDetailVO;
import com.cloud.utils.exception.CloudRuntimeException;
import com.cloud.vm.dao.VMInstanceDao;
import com.cloud.vm.dao.VMInstanceDetailsDao;

/** Protects Mold-managed FT pairs from ordinary VM and host operations. */
public class FtctlLifecyclePolicy {
    public static final String PLANNED_SNAPSHOT_COMMAND = "org.apache.cloudstack.api.command.admin.ftctl.ExecuteFtctlChangePlanCmd";
    public static final String SNAPSHOT_POLICY_APPROVAL = "ftctl.snapshot.approved.";
    public static final String SHAPE_PLAN_DETAIL = "ftctl.planned.shape";
    private final ThreadLocal<ShapeStep> shapeStep = new ThreadLocal<>();

    private static final class ShapeStep {
        final long vmId;
        final String operationId;
        final Long volumeId;
        final String action;
        boolean checkedVolume;

        ShapeStep(long vmId, String operationId, Long volumeId, String action) {
            this.vmId = vmId;
            this.operationId = operationId;
            this.volumeId = volumeId;
            this.action = action;
        }
    }

    public boolean hasActiveShapePlan(long vmId) {
        VMInstanceDetailVO detail = vmDetailsDao.findDetail(vmId, SHAPE_PLAN_DETAIL);
        if (detail == null) {
            return false;
        }
        try {
            return !"completed".equals(com.google.gson.JsonParser.parseString(detail.getValue()).getAsJsonObject()
                    .get("phase").getAsString());
        } catch (RuntimeException e) {
            return true;
        }
    }

    public AutoCloseable authorizeShapeStep(long vmId, String operationId, Long volumeId, String action) {
        VMInstanceDetailVO detail = vmDetailsDao.findDetail(vmId, SHAPE_PLAN_DETAIL);
        if (detail == null || shapeStep.get() != null) {
            throw new CloudRuntimeException("The FT shape change is not authorised");
        }
        com.google.gson.JsonObject plan = com.google.gson.JsonParser.parseString(detail.getValue()).getAsJsonObject();
        String phase = plan.get("phase").getAsString();
        boolean allowed = ("released".equals(phase) && "stop".equals(action) && volumeId == null)
                || ("stopped".equals(phase) && ("scale".equals(action) && plan.has("offer")
                    || "attach".equals(action) && volumeId != null && plan.has("attach") && plan.get("attach").getAsLong() == volumeId
                    || "detach".equals(action) && volumeId != null && plan.has("detach") && plan.get("detach").getAsLong() == volumeId))
                || ("changed".equals(phase) && "start".equals(action) && volumeId == null)
                || ("reprotecting".equals(phase) && "reprotect".equals(action) && volumeId == null);
        if (!operationId.equals(plan.get("operation_id").getAsString()) || !allowed) {
            throw new CloudRuntimeException("The FT shape change no longer owns this VM and action");
        }
        shapeStep.set(new ShapeStep(vmId, operationId, volumeId, action));
        return shapeStep::remove;
    }


    public String approvedVolumeWork(long vmId, long volumeId, String action) {
        ShapeStep approved = shapeStep.get();
        return approved != null && approved.vmId == vmId && Objects.equals(approved.volumeId, volumeId)
                && approved.action.equals(action) ? approved.operationId : null;
    }

    public static final String REGISTERED_PRIMARY_HOST_DETAIL = "ftctl.lifecycle.guard.primary.host.id";

    @Inject
    private FtctlProtectionDao protectionDao;
    @Inject
    private FtctlProtectionVolumeDao protectionVolumeDao;
    @Inject
    private VolumeDao volumeDao;
    @Inject
    private VMInstanceDao vmDao;
    @Inject
    private VMInstanceDetailsDao vmDetailsDao;
    @Inject
    private HostDao hostDao;

    public static final String PLANNED_STANDBY_DETAIL = "ftctl.planned.maintenance.peer";
    public static final String FT_FENCING_REASON_DETAIL = "ftctl.fencing.reason";

    public boolean isProtectedVm(long vmId) {
        return isFt(protectionDao.findActiveByPrimaryVmId(vmId))
                || isFt(protectionDao.findActiveBySecondaryVmId(vmId)) || hasActiveShapePlan(vmId);
    }

    public void checkShapeRegistration(long vmId) {
        ShapeStep approved = shapeStep.get();
        if (hasActiveShapePlan(vmId) && (approved == null || approved.vmId != vmId || !"reprotect".equals(approved.action))) {
            throw new CloudRuntimeException("The approved FT shape operation must resume protection");
        }
    }

    public boolean isScheduledSnapshotApproved(long vmId, long policyId, long volumeId) {
        VMInstanceDetailVO approval = vmDetailsDao.findDetail(vmId, SNAPSHOT_POLICY_APPROVAL + policyId);
        return approval != null && Long.toString(volumeId).equals(approval.getValue());
    }

    public String scheduledSnapshotGeneration(Long vmId, long policyId, long volumeId) {
        if (vmId == null || !isScheduledSnapshotApproved(vmId, policyId, volumeId)) {
            return null;
        }
        FtctlProtectionVO registration = protectionDao.findActiveByPrimaryVmId(vmId);
        if (!isFt(registration) || !"primary".equals(registration.getActiveSide())
                || !"active".equals(registration.getAdminState()) || !"clear".equals(registration.getFencingState())
                || !"mirroring".equals(registration.getTransportState())) {
            return null;
        }
        VMInstanceDetailVO generation = vmDetailsDao.findDetail(vmId, "ftctl.last.protected.generation");
        return generation == null ? null : generation.getValue();
    }

    public boolean isProtectedVolume(long volumeId, Long attachedVmId) {
        return (attachedVmId != null && attachedVmId > 0 && isProtectedVm(attachedVmId))
                || protectionVolumeDao.listActiveByVolumeId(volumeId).stream()
                   .anyMatch(volume -> isFt(protectionDao.findById(volume.getProtectionId())));
    }

    public void checkVolumeOperation(long volumeId, Long targetVmId, String operation) {
        ShapeStep approved = shapeStep.get();
        if (approved != null && Objects.equals(approved.volumeId, volumeId)
                && approved.action.equals(operation) && (targetVmId == null || targetVmId == approved.vmId)) {
            approved.checkedVolume = true;
            return;
        }
        if (targetVmId != null) {
            checkVmOperation(targetVmId, operation);
        }
        if (isProtectedVolume(volumeId, attachedVmId(volumeId))) {
            throw new CloudRuntimeException("FT_PROTECTED_VOLUME: Cannot " + operation
                    + " a volume while fault protection is configured. Release protection first.");
        }
    }

    /** Registration and VM mutations use the same lock, also across management servers. */
    public Lease lockRegistration(long vmId) {
        Lease lease = new Lease();
        lease.acquire("ftctl.vm.operation." + vmId);
        return lease;
    }

    public Lease enterVmOperation(long vmId, String operation) {
        Lease lease = lockRegistration(vmId);
        try {
            checkVmOperation(vmId, operation);
            return lease;
        } catch (RuntimeException e) {
            lease.close();
            throw e;
        }
    }

    public Lease enterVolumeOperation(long volumeId, Long targetVmId, String operation) {
        Lease lease = new Lease();
        try {
            // A detached volume can change its VM concurrently. Serialize volume
            // operations before reading its attachment and locking any affected VM.
            lease.acquire("ftctl.volume.operation." + volumeId);
            Set<Long> vmIds = new TreeSet<>();
            Long attachedVmId = attachedVmId(volumeId);
            if (attachedVmId != null) {
                vmIds.add(attachedVmId);
            }
            if (targetVmId != null) {
                vmIds.add(targetVmId);
            }
            vmIds.forEach(vmId -> lease.acquire("ftctl.vm.operation." + vmId));
            checkVolumeOperation(volumeId, targetVmId, operation);
            return lease;
        } catch (RuntimeException e) {
            lease.close();
            throw e;
        }
    }

    private Long attachedVmId(long volumeId) {
        VolumeVO volume = volumeDao.findById(volumeId);
        return volume == null ? null : volume.getInstanceId();
    }

    public static final class Lease implements AutoCloseable {
        private final List<GlobalLock> locks = new ArrayList<>();

        private void acquire(String name) {
            GlobalLock lock = GlobalLock.getInternLock(name);
            if (!lock.lock(5)) {
                lock.releaseRef();
                throw new CloudRuntimeException("FT_OPERATION_BUSY: Another protection or resource operation is in progress. Retry after it completes.");
            }
            locks.add(lock);
        }

        @Override
        public void close() {
            for (int i = locks.size() - 1; i >= 0; i--) {
                GlobalLock lock = locks.get(i);
                try {
                    lock.unlock();
                } finally {
                    lock.releaseRef();
                }
            }
            locks.clear();
        }
    }

    public boolean isProtectedHost(long hostId) {
        if (protectionDao.listActiveByPeerHostId(hostId).stream().anyMatch(FtctlLifecyclePolicy::isFt)
                || vmDao.listByHostId(hostId).stream().anyMatch(vm -> isProtectedVm(vm.getId()))) {
            return true;
        }
        return vmDetailsDao.findResourceIdsByNameAndValueIn(REGISTERED_PRIMARY_HOST_DETAIL, new Object[] {String.valueOf(hostId)})
                .stream().anyMatch(vmId -> isFt(protectionDao.findActiveByPrimaryVmId(vmId)));
    }

    public void checkVmOperation(long vmId, String operation) {
        ShapeStep approved = shapeStep.get();
        if (approved != null && approved.vmId == vmId && (approved.volumeId == null || approved.checkedVolume)
                && approved.action.equals(operation)) {
            return;
        }
        if (isProtectedVm(vmId)) {
            throw blockedVmOperation(operation);
        }
    }

    /** Internal FT cleanup may stop a secondary, but never a VM registered as an FT primary. */
    public void checkSecondaryCleanup(long vmId) {
        if (isFt(protectionDao.findActiveByPrimaryVmId(vmId))) {
            throw blockedVmOperation("stop");
        }
    }

    public void checkHostMaintenance(long hostId) {
        if (isProtectedHost(hostId)) {
            throw new CloudRuntimeException("FT_PROTECTED_HOST: A fault protection pair uses this host. "
                    + "Release protection before starting host maintenance.");
        }
    }

    public void checkPlannedHostMaintenance(long hostId) {
        Map<Long, FtctlProtectionVO> affected = new LinkedHashMap<>();
        protectionDao.listActiveByPeerHostId(hostId).forEach(pair -> addFtPair(affected, pair));
        vmDetailsDao.findResourceIdsByNameAndValueIn(REGISTERED_PRIMARY_HOST_DETAIL, new Object[] {String.valueOf(hostId)})
                .forEach(vmId -> addFtPair(affected, protectionDao.findActiveByPrimaryVmId(vmId)));
        vmDao.listByHostId(hostId).forEach(vm -> {
            addFtPair(affected, protectionDao.findActiveByPrimaryVmId(vm.getId()));
            addFtPair(affected, protectionDao.findActiveBySecondaryVmId(vm.getId()));
        });
        if (affected.isEmpty() || affected.values().stream().anyMatch(pair -> !isReadyForPlannedMaintenance(pair, hostId))) {
            throw new CloudRuntimeException("FT_MAINTENANCE_NOT_READY: Make every affected FT pair safe before putting this host into maintenance.");
        }
    }

    private void addFtPair(Map<Long, FtctlProtectionVO> affected, FtctlProtectionVO pair) {
        if (isFt(pair)) {
            affected.put(pair.getId(), pair);
        }
    }

    private boolean isReadyForPlannedMaintenance(FtctlProtectionVO pair, long hostId) {
        if (pair.getSecondaryVmId() == null || pair.getPeerHostId() == null) {
            return false;
        }
        var primary = vmDao.findById(pair.getPrimaryVmId());
        var secondary = vmDao.findById(pair.getSecondaryVmId());
        if (primary == null || secondary == null) {
            return false;
        }
        if (Objects.equals(pair.getPeerHostId(), hostId)) {
            return "primary".equals(pair.getActiveSide()) && "paused".equals(pair.getAdminState())
                    && "standby_maintenance".equals(pair.getTransportState())
                    && ("peer:" + hostId + ":" + detailValue(primary.getId(), "ftctl.last.protected.generation"))
                        .equals(detailValue(primary.getId(), PLANNED_STANDBY_DETAIL))
                    && secondary.getState() == State.Stopped && isRunningOnAnotherUpHost(primary, hostId);
        }
        return String.valueOf(hostId).equals(detailValue(primary.getId(), REGISTERED_PRIMARY_HOST_DETAIL))
                && "secondary".equals(pair.getActiveSide()) && "failed_over".equals(pair.getProtectionState())
                && "vm-fenced".equals(pair.getFencingState())
                && "planned_switchover".equals(detailValue(primary.getId(), FT_FENCING_REASON_DETAIL))
                && primary.getState() == State.Stopped && Objects.equals(pair.getPeerHostId(), secondary.getHostId())
                && isRunningOnAnotherUpHost(secondary, hostId);
    }

    private boolean isRunningOnAnotherUpHost(com.cloud.vm.VMInstanceVO vm, long excludedHostId) {
        if (vm.getState() != State.Running || vm.getHostId() == null || Objects.equals(vm.getHostId(), excludedHostId)) {
            return false;
        }
        var host = hostDao.findById(vm.getHostId());
        return host != null && host.getStatus() == Status.Up && !host.isInMaintenanceStates();
    }

    private String detailValue(long vmId, String key) {
        VMInstanceDetailVO detail = vmDetailsDao.findDetail(vmId, key);
        return detail == null ? null : detail.getValue();
    }

    private static CloudRuntimeException blockedVmOperation(String operation) {
        return new CloudRuntimeException("FT_PROTECTED_VM: Cannot " + operation
                + " a primary or secondary VM while fault protection is configured. Release protection first.");
    }

    private static boolean isFt(FtctlProtectionVO protection) {
        return protection != null && protection.getRemoved() == null && "ft".equalsIgnoreCase(protection.getMode());
    }
}
