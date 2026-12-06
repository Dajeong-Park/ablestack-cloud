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

import javax.inject.Inject;

import com.cloud.ftctl.dao.FtctlProtectionDao;
import com.cloud.utils.exception.CloudRuntimeException;
import com.cloud.vm.dao.VMInstanceDao;
import com.cloud.vm.dao.VMInstanceDetailsDao;

/** Protects Mold-managed FT pairs from ordinary VM and host operations. */
public class FtctlLifecyclePolicy {
    public static final String REGISTERED_PRIMARY_HOST_DETAIL = "ftctl.lifecycle.guard.primary.host.id";

    @Inject
    private FtctlProtectionDao protectionDao;
    @Inject
    private VMInstanceDao vmDao;
    @Inject
    private VMInstanceDetailsDao vmDetailsDao;

    public boolean isProtectedVm(long vmId) {
        return isFt(protectionDao.findActiveByPrimaryVmId(vmId))
                || isFt(protectionDao.findActiveBySecondaryVmId(vmId));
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

    private static CloudRuntimeException blockedVmOperation(String operation) {
        return new CloudRuntimeException("FT_PROTECTED_VM: Cannot " + operation
                + " a primary or secondary VM while fault protection is configured. Release protection first.");
    }

    private static boolean isFt(FtctlProtectionVO protection) {
        return protection != null && "ft".equalsIgnoreCase(protection.getMode());
    }
}
