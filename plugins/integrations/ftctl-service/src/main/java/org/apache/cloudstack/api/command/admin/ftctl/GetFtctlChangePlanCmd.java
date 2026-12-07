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
import org.apache.cloudstack.acl.RoleType;
import org.apache.cloudstack.api.APICommand;
import org.apache.cloudstack.api.BaseCmd;
import org.apache.cloudstack.api.Parameter;
import org.apache.cloudstack.api.response.UserVmResponse;
import org.apache.cloudstack.api.response.ftctl.FtctlChangePlanResponse;

import javax.inject.Inject;

@APICommand(name = GetFtctlChangePlanCmd.APINAME, description = "Reads the currently registered fault protection change and its approval context",
        responseObject = FtctlChangePlanResponse.class, authorized = {RoleType.Admin})
public class GetFtctlChangePlanCmd extends BaseCmd {
    public static final String APINAME = "getFtctlChangePlan";

    @Inject
    private FtctlService ftctlService;

    @Parameter(name = "virtualmachineid", type = CommandType.UUID, entityType = UserVmResponse.class,
            required = true, description = "the primary virtual machine ID")
    private Long virtualMachineId;

    @Parameter(name = "shape", type = CommandType.BOOLEAN, description = "read the cold hardware change plan")
    private Boolean shape;

    @Override
    public void execute() {
        FtctlChangePlanResponse result = Boolean.TRUE.equals(shape) ? ftctlService.getFtctlShapePlan(virtualMachineId)
                : ftctlService.getFtctlChangePlan(virtualMachineId);
        result.setResponseName(getCommandName());
        setResponseObject(result);
    }

    @Override
    public long getEntityOwnerId() {
        return com.cloud.user.Account.ACCOUNT_ID_SYSTEM;
    }
}
