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
import org.apache.cloudstack.api.response.VolumeResponse;
import org.apache.cloudstack.api.response.SnapshotPolicyResponse;
import org.apache.cloudstack.api.response.ftctl.FtctlChangePlanResponse;

import javax.inject.Inject;

@APICommand(name = ExecuteFtctlChangePlanCmd.APINAME, description = "Executes or retries an approved fault protection snapshot plan",
        responseObject = FtctlChangePlanResponse.class, authorized = {RoleType.Admin})
public class ExecuteFtctlChangePlanCmd extends BaseAsyncCmd {
    public static final String APINAME = "executeFtctlChangePlan";

    @Inject
    private FtctlService ftctlService;

    @Parameter(name = "virtualmachineid", type = CommandType.UUID, entityType = UserVmResponse.class,
            required = true, description = "the primary virtual machine ID")
    private Long virtualMachineId;

    @Parameter(name = "volumeid", type = CommandType.UUID, entityType = VolumeResponse.class,
            description = "capture only this protected volume; omit to capture all guest disks")
    private Long volumeId;

    @Parameter(name = "snapshotpolicyid", type = CommandType.UUID, entityType = SnapshotPolicyResponse.class,
            description = "approved policy for a scheduled recovery snapshot")
    private Long snapshotPolicyId;

    @Parameter(name = "operationid", type = CommandType.STRING, required = true, description = "client operation UUID for safe retry")
    private String operationId;

    @Parameter(name = "generation", type = CommandType.STRING, required = true, description = "expected original protection generation")
    private String generation;

    @Parameter(name = "confirm", type = CommandType.BOOLEAN, required = true,
            description = "acknowledge the protection gap during the planned operation")
    private Boolean confirm;

    @Parameter(name = "includememory", type = CommandType.BOOLEAN,
            description = "capture the guest memory and device state with all VM disks")
    private Boolean includeMemory;

    @Override
    public void execute() {
        FtctlChangePlanResponse result = ftctlService.executeFtctlChangePlan(virtualMachineId, volumeId, snapshotPolicyId, operationId, generation,
                Boolean.TRUE.equals(confirm), Boolean.TRUE.equals(includeMemory));
        result.setResponseName(getCommandName());
        setResponseObject(result);
    }

    @Override
    public long getEntityOwnerId() {
        UserVm vm = _entityMgr.findById(UserVm.class, virtualMachineId);
        return vm == null ? Account.ACCOUNT_ID_SYSTEM : vm.getAccountId();
    }

    @Override
    public String getEventType() {
        return EventTypes.EVENT_FTCTL_PROTECTION_STATE_UPDATE;
    }

    @Override
    public String getEventDescription() {
        return "Running planned fault protection operation on VM " + virtualMachineId;
    }

    @Override
    public ApiCommandResourceType getApiResourceType() {
        return ApiCommandResourceType.VirtualMachine;
    }

    @Override
    public Long getApiResourceId() {
        return virtualMachineId;
    }
}
