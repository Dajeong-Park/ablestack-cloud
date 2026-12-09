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
import org.apache.cloudstack.api.response.StoragePoolResponse;
import org.apache.cloudstack.api.response.UserVmResponse;
import org.apache.cloudstack.api.response.ftctl.FtctlRetentionResponse;

import javax.inject.Inject;

@APICommand(name = UpdateFtctlRetentionCmd.APINAME,
        description = "Updates FT failback retention policy or recovery set state",
        responseObject = FtctlRetentionResponse.class, authorized = {RoleType.Admin})
public class UpdateFtctlRetentionCmd extends BaseAsyncCmd {
    public static final String APINAME = "updateFtctlRetention";

    @Inject
    private FtctlService ftctlService;

    @Parameter(name = "virtualmachineid", type = CommandType.UUID, entityType = UserVmResponse.class,
            required = true, description = "VM owning the FT recovery snapshot")
    private Long vmId;

    @Parameter(name = "action", type = CommandType.STRING, required = true, description = "configure, archive, maintain, pin, unpin or expire")
    private String action;

    @Parameter(name = "storageid", type = CommandType.UUID, entityType = StoragePoolResponse.class, description = "approved GFS2 archive pool")
    private Long poolId;

    @Parameter(name = "days", type = CommandType.INTEGER, description = "minimum retention days")
    private Integer days;

    @Parameter(name = "count", type = CommandType.INTEGER, description = "minimum recent recoverable sets")
    private Integer count;

    @Parameter(name = "setid", type = CommandType.STRING, description = "failback recovery set UUID")
    private String setId;

    @Override
    public void execute() {
        FtctlRetentionResponse response = ftctlService.updateFtctlRetention(vmId, action, poolId, days, count, setId);
        response.setResponseName(getCommandName());
        setResponseObject(response);
    }

    @Override
    public long getEntityOwnerId() {
        UserVm vm = _entityMgr.findById(UserVm.class, vmId);
        return vm == null ? Account.ACCOUNT_ID_SYSTEM : vm.getAccountId();
    }

    @Override
    public String getEventType() {
        return EventTypes.EVENT_VM_UPDATE;
    }

    @Override
    public String getEventDescription() {
        return "Updating FT failback retention for VM " + vmId;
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
