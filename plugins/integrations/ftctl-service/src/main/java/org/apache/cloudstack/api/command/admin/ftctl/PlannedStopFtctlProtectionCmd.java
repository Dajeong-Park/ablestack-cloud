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

import com.cloud.agent.api.FtctlActionCommand;
import org.apache.cloudstack.acl.RoleType;
import org.apache.cloudstack.api.APICommand;
import org.apache.cloudstack.api.ResponseObject;
import org.apache.cloudstack.api.response.ftctl.FtctlActionResponse;

@APICommand(name = PlannedStopFtctlProtectionCmd.APINAME,
        description = "Releases fault protection and performs an explicitly requested planned VM stop",
        responseObject = FtctlActionResponse.class,
        responseView = ResponseObject.ResponseView.Full,
        authorized = {RoleType.Admin})
public class PlannedStopFtctlProtectionCmd extends AbstractFtctlVmActionCmd {
    public static final String APINAME = "plannedStopFtctlProtection";

    @org.apache.cloudstack.api.Parameter(name = "poweroperation", type = CommandType.STRING, description = "stop, force or start with retained protection")
    private String operation;

    @org.apache.cloudstack.api.Parameter(name = "powergeneration", type = CommandType.STRING, description = "Expected FT generation")
    private String generation;

    @org.apache.cloudstack.api.Parameter(name = "confirmedloss", type = CommandType.BOOLEAN, description = "Confirm forced shutdown data loss risk")
    private Boolean confirmed;

    @Override
    public void execute() {
        if (operation == null && generation == null && confirmed == null) {
            super.execute();
            return;
        }
        FtctlActionResponse result = ftctlService.plannedPower(getVirtualMachineId(), operation, generation, Boolean.TRUE.equals(confirmed));
        result.setResponseName(getCommandName());
        setResponseObject(result);
    }

    @Override
    protected FtctlActionCommand.Action getAction() {
        return FtctlActionCommand.Action.PLANNED_STOP;
    }
}
