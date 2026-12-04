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
package org.apache.cloudstack.api.command.user.vm;

import java.util.List;

import javax.inject.Inject;

import org.apache.cloudstack.acl.RoleType;
import org.apache.cloudstack.api.APICommand;
import org.apache.cloudstack.api.BaseListProjectAndAccountResourcesCmd;
import org.apache.cloudstack.api.Parameter;
import org.apache.cloudstack.api.response.ListResponse;
import org.apache.cloudstack.api.response.VmStorageOperationResponse;
import org.apache.cloudstack.vm.VmStorageOperationService;

@APICommand(name = "listVmStorageOperations", description = "List VM operations linked to existing events or alerts",
        responseObject = VmStorageOperationResponse.class, since = "4.23.0",
        authorized = {RoleType.Admin, RoleType.ResourceAdmin, RoleType.DomainAdmin, RoleType.User})
public class ListVmStorageOperationsCmd extends BaseListProjectAndAccountResourcesCmd {
    @Inject
    private VmStorageOperationService operations;

    @Parameter(name = "eventids", type = CommandType.LIST, collectionType = CommandType.STRING,
            description = "IDs of visible events associated with VM operations")
    private List<String> eventIds;

    @Parameter(name = "alertids", type = CommandType.LIST, collectionType = CommandType.STRING,
            description = "IDs of visible alerts associated with VM operations")
    private List<String> alertIds;

    @Parameter(name = "active", type = CommandType.BOOLEAN, description = "Include active operations outside the recent event time window")
    private Boolean active;

    public List<String> getEventIds() {
        return eventIds == null ? List.of() : eventIds;
    }

    public List<String> getAlertIds() {
        return alertIds == null ? List.of() : alertIds;
    }

    public boolean includesActive() {
        return Boolean.TRUE.equals(active);
    }

    @Override
    public void execute() {
        ListResponse<VmStorageOperationResponse> response = operations.list(this);
        response.setResponseName(getCommandName());
        setResponseObject(response);
    }
}
