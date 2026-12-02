//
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
//

package org.apache.cloudstack.api.command.user.gpu;

import org.apache.cloudstack.acl.RoleType;
import org.apache.cloudstack.api.APICommand;
import org.apache.cloudstack.api.ApiConstants;
import org.apache.cloudstack.api.BaseCmd;
import org.apache.cloudstack.api.Parameter;
import org.apache.cloudstack.api.command.user.UserCmd;
import org.apache.cloudstack.api.response.UserVmResponse;
import org.apache.cloudstack.api.response.VirtualMachineGpuUsageResponse;
import org.apache.cloudstack.context.CallContext;

@APICommand(name = "getVirtualMachineGpuUsage", description = "Gets GPU attachment status and usage for an accessible virtual machine",
        responseObject = VirtualMachineGpuUsageResponse.class, since = "4.23.0", requestHasSensitiveInfo = false,
        responseHasSensitiveInfo = false, authorized = {RoleType.Admin, RoleType.ResourceAdmin, RoleType.DomainAdmin, RoleType.User})
public class GetVirtualMachineGpuUsageCmd extends BaseCmd implements UserCmd {
    @Parameter(name = ApiConstants.VIRTUAL_MACHINE_ID, type = CommandType.UUID, entityType = UserVmResponse.class,
            required = true, description = "Virtual machine ID")
    private Long virtualMachineId;

    @Parameter(name = "includeusage", type = CommandType.BOOLEAN, description = "Include device utilization readings, default true")
    private Boolean includeUsage;

    @Override
    public void execute() {
        VirtualMachineGpuUsageResponse response = new VirtualMachineGpuUsageResponse(gpuService.getVirtualMachineGpuUsage(virtualMachineId, !Boolean.FALSE.equals(includeUsage)));
        response.setResponseName(getCommandName());
        setResponseObject(response);
    }

    @Override
    public long getEntityOwnerId() {
        return CallContext.current().getCallingAccountId();
    }
}
