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
package org.apache.cloudstack.framework.jobs;

import java.util.Date;
import java.util.function.Function;

import javax.inject.Inject;

import com.cloud.utils.db.GlobalLock;
import com.cloud.utils.exception.CloudRuntimeException;
import com.cloud.vm.VmStorageOperationVO;
import com.cloud.vm.VmStorageOperationVO.Kind;
import com.cloud.vm.VmStorageOperationVO.Phase;
import com.cloud.vm.dao.VmStorageOperationDao;

import org.apache.cloudstack.api.command.admin.vm.MigrateVMCmd;
import org.apache.cloudstack.api.command.admin.vm.MigrateVirtualMachineWithVolumeCmd;
import org.apache.cloudstack.api.command.user.vm.CloneVMCmd;
import org.apache.cloudstack.framework.jobs.dao.AsyncJobDao;
import org.apache.cloudstack.framework.jobs.impl.AsyncJobVO;
import org.apache.cloudstack.framework.jobs.impl.VmWorkJobVO;
import org.apache.cloudstack.jobs.JobInfo;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

public class VmStorageOperations {
    private static final Logger LOGGER = LogManager.getLogger(VmStorageOperations.class);
    @Inject
    private VmStorageOperationDao operations;
    @Inject
    private AsyncJobDao jobs;

    public static boolean tracks(AsyncJob job) {
        String command = job.getCmd();
        return CloneVMCmd.class.getName().equals(command) || MigrateVMCmd.class.getName().equals(command)
                || MigrateVirtualMachineWithVolumeCmd.class.getName().equals(command);
    }

    public void register(String uuid, long vmId, long accountId, long userId, long eventId, Kind kind, String batchUuid) {
        operations.persist(new VmStorageOperationVO(uuid, vmId, accountId, userId, eventId, kind, batchUuid));
    }

    public String currentOperation() {
        AsyncJobExecutionContext context = AsyncJobExecutionContext.getCurrentExecutionContext();
        if (context == null) {
            return null;
        }
        AsyncJob job = context.getJob();
        for (int depth = 0; job != null && depth < 8; depth++) {
            if (operations.findByUuid(job.getUuid()) != null) {
                return job.getUuid();
            }
            if (!(job instanceof VmWorkJobVO) || job.getRelated() == null || !job.getRelated().matches("[0-9]+")) {
                return null;
            }
            job = jobs.findByIdIncludingRemoved(Long.valueOf(job.getRelated()));
        }
        return null;
    }

    public boolean begin(String uuid) {
        return withOperation(uuid, true, operation -> {
            if (operation.getPhase() == Phase.CANCEL_REQUESTED) {
                save(operation, Phase.CANCELLED, null);
                return false;
            }
            if (operation.getPhase() == Phase.QUEUED) {
                save(operation, Phase.PREPARING, null);
                return true;
            }
            return !operation.getPhase().isTerminal();
        });
    }

    public boolean enterPhase(String uuid, Phase next, Kind kind, Long sourceHost) {
        return withOperation(uuid, true, operation -> {
            if (operation.getPhase() == Phase.CANCEL_REQUESTED || operation.getPhase().isTerminal()) {
                return false;
            }
            if (kind != null) {
                operation.setKind(kind);
            }
            operation.setSourceHostId(sourceHost);
            save(operation, next, null);
            return true;
        });
    }

    public boolean acceptsPreparationCancellation(Phase phase) {
        return phase == Phase.QUEUED || phase == Phase.PREPARING;
    }

    public boolean requestPreparationCancellation(String uuid) {
        return withOperation(uuid, false, operation -> {
            AsyncJobVO job = jobs.findByUuidIncludingRemoved(uuid);
            if (job == null || job.getStatus() != JobInfo.Status.IN_PROGRESS) {
                return false;
            }
            if (operation.getPhase() == Phase.CANCEL_REQUESTED) {
                return true;
            }
            if (!acceptsPreparationCancellation(operation.getPhase())) {
                return false;
            }
            save(operation, Phase.CANCEL_REQUESTED, null);
            return true;
        });
    }

    public void complete(String uuid, Phase phase, String reason) {
        try {
            withOperation(uuid, false, operation -> {
                if (!operation.getPhase().isTerminal()) {
                    save(operation, phase, reason);
                }
                return true;
            });
        } catch (RuntimeException e) {
            LOGGER.warn("Unable to record the confirmed outcome of VM storage operation {}", uuid, e);
        }
    }

    public void setRelatedAlert(String uuid, long alertId) {
        withOperation(uuid, false, operation -> {
            operation.setAlertId(alertId);
            update(operation);
            return true;
        });
    }

    private void save(VmStorageOperationVO operation, Phase phase, String reason) {
        operation.setPhase(phase);
        operation.setReason(reason);
        operation.setProgressPercent(null);
        update(operation);
    }

    private void update(VmStorageOperationVO operation) {
        operation.setUpdated(new Date());
        if (!operations.update(operation.getId(), operation)) {
            throw new CloudRuntimeException("Unable to store the VM operation state");
        }
    }

    private <T> T withOperation(String uuid, T missing, Function<VmStorageOperationVO, T> action) {
        if (uuid == null) {
            return missing;
        }
        GlobalLock lock = GlobalLock.getInternLock("vm-storage-operation-" + uuid);
        try {
            if (!lock.lock(5)) {
                throw new CloudRuntimeException("VM storage operation state is busy");
            }
            try {
                VmStorageOperationVO operation = operations.findByUuid(uuid);
                return operation == null ? missing : action.apply(operation);
            } finally {
                lock.unlock();
            }
        } finally {
            lock.releaseRef();
        }
    }
}
