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
package com.cloud.vm;

import java.util.Map;

import javax.inject.Inject;


import org.apache.cloudstack.context.CallContext;
import org.apache.cloudstack.framework.jobs.AsyncJob;
import org.apache.cloudstack.framework.jobs.AsyncJobDispatcher;
import org.apache.cloudstack.framework.jobs.AsyncJobManager;
import org.apache.cloudstack.jobs.JobInfo;

import com.cloud.dr.cluster.DrVmOperationGuard;
import com.cloud.dr.cluster.DrVmOperationGuard.Operation;
import com.cloud.dr.cluster.DrVolumeOperationGuard;
import com.cloud.exception.InvalidParameterValueException;
import com.cloud.utils.Pair;
import com.cloud.utils.component.AdapterBase;
import com.cloud.vm.dao.VMInstanceDao;

public class VmWorkJobDispatcher extends AdapterBase implements AsyncJobDispatcher {

    private static final Map<Class<?>, Operation> DR_VM_OPERATIONS = Map.ofEntries(
            Map.entry(VmWorkStart.class, Operation.START),
            Map.entry(VmWorkStop.class, Operation.STOP),
            Map.entry(VmWorkReboot.class, Operation.REBOOT),
            Map.entry(VmWorkRestore.class, Operation.RESTORE),
            Map.entry(VmWorkReconfigure.class, Operation.CHANGE_OFFERING),
            Map.entry(VmWorkMigrateForScale.class, Operation.CHANGE_OFFERING),
            Map.entry(VmWorkMigrate.class, Operation.MIGRATE),
            Map.entry(VmWorkMigrateAway.class, Operation.MIGRATE),
            Map.entry(VmWorkMigrateWithStorage.class, Operation.MIGRATE),
            Map.entry(VmWorkStorageMigration.class, Operation.MIGRATE),
            Map.entry(VmWorkAddVmToNetwork.class, Operation.CHANGE_NIC),
            Map.entry(VmWorkRemoveVmFromNetwork.class, Operation.CHANGE_NIC),
            Map.entry(VmWorkRemoveNicFromVm.class, Operation.CHANGE_NIC),
            Map.entry(VmWorkUpdateDefaultNic.class, Operation.CHANGE_NIC),
            Map.entry(VmWorkUpdateNic.class, Operation.CHANGE_NIC));

    private static final Map<Class<?>, DrVolumeOperationGuard.Operation> DR_VM_DISK_OPERATIONS = Map.of(
            VmWorkRestore.class, DrVolumeOperationGuard.Operation.REPLACE_ROOT,
            VmWorkMigrateWithStorage.class, DrVolumeOperationGuard.Operation.MIGRATE,
            VmWorkStorageMigration.class, DrVolumeOperationGuard.Operation.MIGRATE);

    @Inject private VirtualMachineManagerImpl _vmMgr;
    @Inject
    private AsyncJobManager _asyncJobMgr;
    @Inject private VMInstanceDao _instanceDao;

    private Map<String, VmWorkJobHandler> _handlers;

    public VmWorkJobDispatcher() {
    }

    public Map<String, VmWorkJobHandler> getHandlers() {
        return _handlers;
    }

    public void setHandlers(Map<String, VmWorkJobHandler> handlers) {
        _handlers = handlers;
    }

    @Override
    public void runJob(AsyncJob job) {
        VmWork work = null;
        try {
            String cmd = job.getCmd();
            assert (cmd != null);

            Class<?> workClz = null;
            try {
                workClz = Class.forName(job.getCmd());
            } catch (ClassNotFoundException e) {
                logger.error("VM work class {} is not found, job origin: {}", cmd, job.getRelated(), e);
                _asyncJobMgr.completeAsyncJob(job.getId(), JobInfo.Status.FAILED, 0, e.getMessage());
                return;
            }

            work = VmWorkSerializer.deserialize(workClz, job.getCmdInfo());
            if(work == null) {
                logger.error("Unable to deserialize VM work {}, job info: {}, job origin: {}", job.getCmd(), job.getCmdInfo(), job.getRelated());
                _asyncJobMgr.completeAsyncJob(job.getId(), JobInfo.Status.FAILED, 0, "Unable to deserialize VM work");
                return;
            }

            logger.debug("Run VM work job: {} for VM {}, job origin: {}", cmd, work.getVmId(), job.getRelated());
            try {
                if (_handlers == null || _handlers.isEmpty()) {
                    logger.error("Invalid startup configuration, no work job handler is found. cmd: {}, job info: {}, job origin: {}", job.getCmd(), job.getCmdInfo(),
                            job.getRelated());
                    _asyncJobMgr.completeAsyncJob(job.getId(), JobInfo.Status.FAILED, 0, "Invalid startup configuration. no job handler is found");
                    return;
                }

                VmWorkJobHandler handler = _handlers.get(work.getHandlerName());

                if (handler == null) {
                    logger.error("Unable to find work job handler. handler name: {}, job cmd: {}, job info: {}, job origin: {}", work.getHandlerName(), job.getCmd(),
                            job.getCmdInfo(), job.getRelated());
                    _asyncJobMgr.completeAsyncJob(job.getId(), JobInfo.Status.FAILED, 0, "Unable to find work job handler");
                    return;
                }

                CallContext.register(work.getUserId(), work.getAccountId());

                Operation operation = DR_VM_OPERATIONS.get(workClz);
                VMInstanceVO vm = operation != null ? _instanceDao.findById(work.getVmId()) : null;
                boolean userVm = vm != null && vm.getType() == VirtualMachine.Type.User;
                DrVolumeOperationGuard.Operation diskOperation = DR_VM_DISK_OPERATIONS.get(workClz);
                try (DrVmOperationGuard.RunnableScope scope = DrVmOperationGuard.bind(work.getDrVmGrant());
                        DrVmOperationGuard.RunnableScope guard = userVm ? DrVmOperationGuard.enter(work.getVmId(), operation) : null;
                        DrVmOperationGuard.RunnableScope diskGuard = userVm && diskOperation != null
                                ? DrVolumeOperationGuard.enterVm(work.getVmId(), null, diskOperation) : null) {
                    Pair<JobInfo.Status, String> result = handler.handleVmWorkJob(work);
                    _asyncJobMgr.completeAsyncJob(job.getId(), result.first(), 0, result.second());
                } finally {
                    CallContext.unregister();
                }
            } finally {
                logger.debug("Done with run of VM work job: {} for VM {}, job origin: {}", cmd, work.getVmId(), job.getRelated());
            }
        } catch(InvalidParameterValueException e) {
            logger.error("Unable to complete {}, job origin: {}", job, job.getRelated());
            _asyncJobMgr.completeAsyncJob(job.getId(), JobInfo.Status.FAILED, 0, _asyncJobMgr.marshallResultObject(e));
        } catch(Throwable e) {
            logger.error("Unable to complete {}, job origin: {}", job, job.getRelated(), e);

            //RuntimeException ex = new RuntimeException("Job failed due to exception " + e.getMessage());
            _asyncJobMgr.completeAsyncJob(job.getId(), JobInfo.Status.FAILED, 0, _asyncJobMgr.marshallResultObject(e));
        }
    }
}
