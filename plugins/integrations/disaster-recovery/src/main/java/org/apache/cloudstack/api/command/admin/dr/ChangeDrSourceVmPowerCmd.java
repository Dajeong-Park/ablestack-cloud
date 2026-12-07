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

package org.apache.cloudstack.api.command.admin.dr;

import java.util.Locale;

import javax.inject.Inject;

import org.apache.cloudstack.acl.RoleType;
import org.apache.cloudstack.api.APICommand;
import org.apache.cloudstack.api.ApiErrorCode;
import org.apache.cloudstack.api.BaseAsyncCmd;
import org.apache.cloudstack.api.Parameter;
import org.apache.cloudstack.api.ServerApiException;
import org.apache.cloudstack.api.response.SuccessResponse;
import org.apache.cloudstack.context.CallContext;

import com.cloud.dr.DrVmSourceAuthorityService;
import com.cloud.dr.cluster.DrVmOperationGuard.Operation;
import com.cloud.event.EventTypes;
import com.cloud.user.Account;

@APICommand(name = ChangeDrSourceVmPowerCmd.APINAME, description = "Change DR source VM power for the current DR run",
        responseObject = SuccessResponse.class, authorized = {RoleType.Admin})
public class ChangeDrSourceVmPowerCmd extends BaseAsyncCmd {
    public static final String APINAME = "changeDrSourceVmPower";

    @Inject private DrVmSourceAuthorityService authorityService;

    @Parameter(name = "planuuid", type = CommandType.STRING, required = true, description = "DR plan UUID")
    private String planUuid;

    @Parameter(name = "sourcevmuuid", type = CommandType.STRING, required = true, description = "Local source VM UUID")
    private String sourceVmUuid;

    @Parameter(name = "runuuid", type = CommandType.STRING, required = true, description = "Active DR run UUID")
    private String runUuid;

    @Parameter(name = "operation", type = CommandType.STRING, required = true, description = "START or STOP")
    private String operation;

    @Parameter(name = "controllerendpoint", type = CommandType.STRING, description = "Registered DR coordinator endpoint")
    private String controllerEndpoint;

    @Override
    public void execute() {
        if (CallContext.current().getCallingAccount().getType() != Account.Type.ADMIN) {
            throw new ServerApiException(ApiErrorCode.ACCOUNT_ERROR, "Root administrator credentials are required");
        }
        Operation power;
        try {
            power = Operation.valueOf(operation.toUpperCase(Locale.ROOT));
            if (power != Operation.START && power != Operation.STOP) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException e) {
            throw new ServerApiException(ApiErrorCode.PARAM_ERROR, "DR source VM power operation must be START or STOP");
        }
        if (controllerEndpoint != null) {
            authorityService.bindController(planUuid, sourceVmUuid, controllerEndpoint);
        }
        authorityService.changePower(planUuid, sourceVmUuid, runUuid, power);
        SuccessResponse response = new SuccessResponse(getCommandName());
        setResponseObject(response);
    }

    @Override
    public long getEntityOwnerId() {
        return CallContext.current().getCallingAccountId();
    }

    @Override
    public String getEventType() {
        return "START".equalsIgnoreCase(operation) ? EventTypes.EVENT_VM_START : EventTypes.EVENT_VM_STOP;
    }

    @Override
    public String getEventDescription() {
        return "Changing DR source VM power for the active run";
    }
}
