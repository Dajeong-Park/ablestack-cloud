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

package org.apache.cloudstack.api.command.admin.vm;

import java.util.Map;

import org.apache.cloudstack.acl.RoleType;
import org.apache.cloudstack.api.APICommand;
import org.apache.cloudstack.api.ApiCommandResourceType;
import org.apache.cloudstack.api.ApiConstants;
import org.apache.cloudstack.api.BaseAsyncCmd;
import org.apache.cloudstack.api.Parameter;
import org.apache.cloudstack.api.ResponseObject.ResponseView;
import org.apache.cloudstack.api.command.admin.AdminCmd;
import org.apache.cloudstack.api.response.HostResponse;
import org.apache.cloudstack.api.response.UserVmResponse;

import com.cloud.event.EventTypes;
import com.cloud.user.Account;
import com.cloud.uservm.UserVm;

@APICommand(name = "migrateVmStorageOnSameHost", responseObject = UserVmResponse.class,
        description = "Moves storage of a running KVM instance while it remains on its current host",
        since = "4.23.0", requestHasSensitiveInfo = false, responseHasSensitiveInfo = true, authorized = {RoleType.Admin})
public class MigrateVmStorageOnSameHostCmd extends BaseAsyncCmd implements AdminCmd {
    @Parameter(name = ApiConstants.VIRTUAL_MACHINE_ID, type = CommandType.UUID, entityType = UserVmResponse.class, required = true)
    private Long vmId;

    @Parameter(name = ApiConstants.HOST_ID, type = CommandType.UUID, entityType = HostResponse.class, required = true,
            description = "Expected current host of the virtual machine")
    private Long hostId;

    @Parameter(name = ApiConstants.MIGRATE_TO, type = CommandType.MAP, required = true, description = "Volume and pool UUIDs in each migrateto row")
    private Map<Integer, Map<String, String>> migrateTo;

    @Override
    public long getEntityOwnerId() {
        UserVm vm = _entityMgr.findById(UserVm.class, vmId);
        return vm == null ? Account.ACCOUNT_ID_SYSTEM : vm.getAccountId();
    }

    @Override
    public Long getApiResourceId() {
        return vmId;
    }

    @Override
    public ApiCommandResourceType getApiResourceType() {
        return ApiCommandResourceType.VirtualMachine;
    }

    @Override
    public String getEventType() {
        return EventTypes.EVENT_VM_MIGRATE;
    }

    @Override
    public String getEventDescription() {
        return "Moving storage on the current host for instance " + getResourceUuid(ApiConstants.VIRTUAL_MACHINE_ID);
    }

    @Override
    public void execute() {
        UserVm moved = _userVmService.migrateVmStorageOnSameHost(vmId, hostId,
                GetSameHostVmStorageMigrationPlanCmd.diskMappings(migrateTo));
        UserVmResponse response = _responseGenerator.createUserVmResponse(ResponseView.Full, "virtualmachine", moved).get(0);
        response.setResponseName(getCommandName());
        setResponseObject(response);
    }
}
