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

import javax.inject.Inject;

import com.cloud.ftctl.FtctlService;
import org.apache.cloudstack.acl.RoleType;
import org.apache.cloudstack.api.APICommand;
import org.apache.cloudstack.api.Parameter;
import org.apache.cloudstack.api.response.HostResponse;
import org.apache.cloudstack.api.response.StoragePoolResponse;
import org.apache.cloudstack.api.response.ftctl.FtctlProtectionResponse;

@APICommand(name = "relocateFtctlProtection",
        description = "Rebuilds an FT pair after moving an active VM or changing standby placement",
        responseObject = FtctlProtectionResponse.class, authorized = {RoleType.Admin})
public class RelocateFtctlProtectionCmd extends RegisterFtctlProtectionCmd {
    @Inject
    private FtctlService ftctlService;

    @Parameter(name = "destinationhostid", type = CommandType.UUID, entityType = HostResponse.class,
            description = "destination host for moving the primary VM")
    private Long destinationHostId;

    @Parameter(name = "destinationstoragepoolid", type = CommandType.UUID, entityType = StoragePoolResponse.class,
            description = "optional pool for moving the primary VM volumes with the VM")
    private Long destinationStoragePoolId;

    public Long getDestinationHostId() {
        return destinationHostId;
    }

    public Long getDestinationStoragePoolId() {
        return destinationStoragePoolId;
    }

    @Override
    public void execute() {
        FtctlProtectionResponse response = ftctlService.relocateFtctlProtection(this);
        response.setResponseName(getCommandName());
        setResponseObject(response);
    }
}
