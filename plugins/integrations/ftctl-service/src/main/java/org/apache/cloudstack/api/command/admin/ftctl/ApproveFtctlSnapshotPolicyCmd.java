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

import com.cloud.ftctl.FtctlService;
import com.cloud.user.Account;
import com.cloud.uservm.UserVm;
import org.apache.cloudstack.acl.RoleType;
import org.apache.cloudstack.api.APICommand;
import org.apache.cloudstack.api.BaseCmd;
import org.apache.cloudstack.api.Parameter;
import org.apache.cloudstack.api.response.SnapshotPolicyResponse;
import org.apache.cloudstack.api.response.SuccessResponse;
import org.apache.cloudstack.api.response.UserVmResponse;

import javax.inject.Inject;

@APICommand(name = ApproveFtctlSnapshotPolicyCmd.APINAME,
        description = "Approves or revokes using a volume policy for planned fault protection snapshots",
        responseObject = SuccessResponse.class, authorized = {RoleType.Admin})
public class ApproveFtctlSnapshotPolicyCmd extends BaseCmd {
    public static final String APINAME = "approveFtctlSnapshotPolicy";

    @Inject
    private FtctlService ftctlService;

    @Parameter(name = "virtualmachineid", type = CommandType.UUID, entityType = UserVmResponse.class,
            required = true, description = "primary VM owning the protected snapshot volume")
    private Long vmId;

    @Parameter(name = "snapshotpolicyid", type = CommandType.UUID, entityType = SnapshotPolicyResponse.class,
            required = true, description = "policy to approve for planned FT capture")
    private Long policyId;

    @Parameter(name = "enabled", type = CommandType.BOOLEAN, required = true,
            description = "true when approved, false to revoke")
    private Boolean enabled;

    @Parameter(name = "confirm", type = CommandType.BOOLEAN,
            description = "acknowledgement of recurring protection gaps when approving the policy")
    private Boolean confirm;

    @Override
    public void execute() {
        if (Boolean.TRUE.equals(enabled) && !Boolean.TRUE.equals(confirm)) {
            throw new com.cloud.utils.exception.CloudRuntimeException("The scheduled FT protection gap must be acknowledged");
        }
        ftctlService.approveFtctlSnapshotPolicy(vmId, policyId, Boolean.TRUE.equals(enabled));
        setResponseObject(new SuccessResponse(getCommandName()));
    }

    @Override
    public long getEntityOwnerId() {
        UserVm vm = _entityMgr.findById(UserVm.class, vmId);
        return vm == null ? Account.ACCOUNT_ID_SYSTEM : vm.getAccountId();
    }
}
