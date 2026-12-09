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
package org.apache.cloudstack.api.command.admin.ftctl;

import com.cloud.event.EventTypes;
import com.cloud.ftctl.FtctlService;
import com.cloud.user.Account;
import com.cloud.uservm.UserVm;
import org.apache.cloudstack.acl.RoleType;
import org.apache.cloudstack.api.APICommand;
import org.apache.cloudstack.api.ApiCommandResourceType;
import org.apache.cloudstack.api.BaseAsyncCmd;
import org.apache.cloudstack.api.Parameter;
import org.apache.cloudstack.api.response.UserVmResponse;
import org.apache.cloudstack.api.response.ftctl.FtctlMemoryRecoveryResponse;

import javax.inject.Inject;

@APICommand(name = RestoreFtctlMemorySnapshotCmd.APINAME,
        description = "Restores guest memory and captured disks into a new network-isolated libvirt VM",
        responseObject = FtctlMemoryRecoveryResponse.class, authorized = {RoleType.Admin})
public class RestoreFtctlMemorySnapshotCmd extends BaseAsyncCmd {
    public static final String APINAME = "restoreFtctlMemorySnapshot";

    @Inject
    private FtctlService ftctlService;

    @Parameter(name = "virtualmachineid", type = CommandType.UUID, entityType = UserVmResponse.class,
            required = true, description = "VM owning the FT recovery snapshot")
    private Long vmId;

    @Parameter(name = "snapshotid", type = CommandType.STRING, required = true, description = "FT recovery snapshot UUID")
    private String snapshotId;

    @Parameter(name = "requestid", type = CommandType.STRING, required = true, description = "stable UUID for this restore request")
    private String requestId;

    @Override
    public void execute() {
        FtctlMemoryRecoveryResponse result = ftctlService.restoreFtctlMemorySnapshot(vmId, snapshotId, requestId);
        result.setResponseName(getCommandName());
        setResponseObject(result);
    }

    @Override
    public long getEntityOwnerId() {
        UserVm vm = _entityMgr.findById(UserVm.class, vmId);
        return vm == null ? Account.ACCOUNT_ID_SYSTEM : vm.getAccountId();
    }

    @Override
    public String getEventType() {
        return EventTypes.EVENT_FTCTL_PROTECTION_STATE_UPDATE;
    }

    @Override
    public String getEventDescription() {
        return "Restoring an isolated VM from FT memory snapshot " + snapshotId;
    }

    @Override
    public ApiCommandResourceType getApiResourceType() {
        return ApiCommandResourceType.VirtualMachine;
    }

    @Override
    public Long getApiResourceId() {
        return vmId;
    }
}
