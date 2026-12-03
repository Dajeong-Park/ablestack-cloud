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

package org.apache.cloudstack.api.command.admin.gpu;

import com.cloud.event.EventTypes;
import com.cloud.user.Account;
import org.apache.cloudstack.acl.RoleType;
import org.apache.cloudstack.api.APICommand;
import org.apache.cloudstack.api.ApiConstants;
import org.apache.cloudstack.api.BaseAsyncCmd;
import org.apache.cloudstack.api.Parameter;
import org.apache.cloudstack.api.response.GpuDeviceResponse;
import org.apache.cloudstack.api.response.HostResponse;
import org.apache.cloudstack.api.response.SuccessResponse;

@APICommand(name = "manageHostGpuPartition", description = "Manages vGPU partitions and boot-time GPU VF restoration on a KVM host",
        responseObject = SuccessResponse.class, since = "4.23.0",
        requestHasSensitiveInfo = false, responseHasSensitiveInfo = false, authorized = {RoleType.Admin})
public class ManageHostGpuPartitionCmd extends BaseAsyncCmd {
    @Parameter(name = ApiConstants.HOST_ID, type = CommandType.UUID, entityType = HostResponse.class,
            required = true, description = "KVM host ID")
    private Long hostId;
    @Parameter(name = "operation", type = CommandType.STRING, required = true, description = "prepare, create, remove, boot-enable, boot-disable, boot-adopt or boot-retry")
    private String operation;
    @Parameter(name = ApiConstants.BUS_ADDRESS, type = CommandType.STRING, description = "Parent physical GPU PCI address")
    private String busAddress;
    @Parameter(name = ApiConstants.TYPE, type = CommandType.STRING, description = "The host reported partition adapter")
    private String type;
    @Parameter(name = "profile", type = CommandType.STRING, description = "The host reported profile identifier")
    private String profile;
    @Parameter(name = "devicecount", type = CommandType.INTEGER, description = "Number of devices to create")
    private Integer deviceCount;
    @Parameter(name = "requestid", type = CommandType.STRING, description = "UUID used to identify creation retries")
    private String requestId;
    @Parameter(name = "persistent", type = CommandType.BOOLEAN, description = "Restore supported devices at boot")
    private Boolean persistent;
    @Parameter(name = "deviceid", type = CommandType.UUID, entityType = GpuDeviceResponse.class,
            description = "A managed GPU device to remove")
    private Long deviceId;

    @Override
    public void execute() {
        gpuService.manageHostGpuPartition(hostId, operation, busAddress, type, profile, deviceCount, requestId,
                Boolean.TRUE.equals(persistent), deviceId);
        setResponseObject(new SuccessResponse(getCommandName()));
    }

    @Override
    public String getEventType() {
        return eventType(operation);
    }

    public static String eventType(String operation) {
        if ("prepare".equals(operation) || (operation != null && operation.startsWith("boot-"))) {
            return EventTypes.EVENT_GPU_DEVICE_EDIT;
        }
        return "remove".equals(operation) ? EventTypes.EVENT_GPU_DEVICE_DELETE : EventTypes.EVENT_GPU_DEVICE_CREATE;
    }

    @Override
    public String getEventDescription() {
        return "GPU operation " + operation + " on host " + hostId;
    }

    @Override
    public long getEntityOwnerId() {
        return Account.ACCOUNT_ID_SYSTEM;
    }
}
