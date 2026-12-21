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
import org.apache.cloudstack.acl.RoleType;
import org.apache.cloudstack.api.APICommand;
import org.apache.cloudstack.api.BaseCmd;
import org.apache.cloudstack.api.Parameter;
import org.apache.cloudstack.api.ResponseObject;
import org.apache.cloudstack.api.ServerApiException;
import org.apache.cloudstack.api.response.UserVmResponse;
import org.apache.cloudstack.api.response.ftctl.FtCpuResponse;

import javax.inject.Inject;

@APICommand(name = CheckFtCpuCmd.APINAME,
        description = "Checks CPU compatibility and optionally applies a confirmed model to a stopped VM",
        responseObject = FtCpuResponse.class,
        responseView = ResponseObject.ResponseView.Full,
        authorized = {RoleType.Admin})
public class CheckFtCpuCmd extends BaseCmd {
    public static final String APINAME = "checkFtCpu";

    @Inject
    private FtctlService ftctlService;

    @Parameter(name = "virtualmachineid", type = CommandType.UUID, entityType = UserVmResponse.class,
            required = true, description = "the virtual machine ID")
    private Long virtualMachineId;

    @Parameter(name = "peerhostid", type = CommandType.UUID, entityType = org.apache.cloudstack.api.response.HostResponse.class,
            required = true, description = "KVM peer host")
    private Long peer;

    @Parameter(name = "model", type = CommandType.STRING, description = "common CPU model")
    private String model;

    @Parameter(name = "apply", type = CommandType.BOOLEAN, description = "explicitly apply to a stopped VM")
    private Boolean apply;

    public Long getVirtualMachineId() {
        return virtualMachineId;
    }

    @Override
    public void execute() throws ServerApiException {
        if (Boolean.TRUE.equals(apply) && getHttpMethod() != HTTPMethod.POST) {
            throw new com.cloud.exception.InvalidParameterValueException("Applying an FT CPU model requires POST");
        }
        FtCpuResponse response = ftctlService.checkFtCpu(virtualMachineId, peer, model, Boolean.TRUE.equals(apply));
        response.setResponseName(getCommandName());
        setResponseObject(response);
    }

    @Override
    public long getEntityOwnerId() {
        return Account.ACCOUNT_ID_SYSTEM;
    }
}
