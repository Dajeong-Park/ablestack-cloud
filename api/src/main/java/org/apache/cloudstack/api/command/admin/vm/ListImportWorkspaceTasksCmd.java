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

import javax.inject.Inject;

import org.apache.cloudstack.acl.RoleType;
import org.apache.cloudstack.api.APICommand;
import org.apache.cloudstack.api.ApiConstants;
import org.apache.cloudstack.api.BaseListCmd;
import org.apache.cloudstack.api.Parameter;
import org.apache.cloudstack.api.ResponseObject;
import org.apache.cloudstack.api.response.ImportVMTaskResponse;
import org.apache.cloudstack.api.response.ListResponse;
import org.apache.cloudstack.api.response.ProjectResponse;
import org.apache.cloudstack.api.response.ZoneResponse;
import org.apache.cloudstack.vm.ImportVmTasksManager;

@APICommand(name = "listImportWorkspaceTasks", description = "List import and management operations",
        responseObject = ImportVMTaskResponse.class, responseView = ResponseObject.ResponseView.Full,
        requestHasSensitiveInfo = false, authorized = {RoleType.Admin}, since = "4.23")
public class ListImportWorkspaceTasksCmd extends BaseListCmd {
    @Inject
    private ImportVmTasksManager tasks;

    @Parameter(name = ApiConstants.ZONE_ID, type = CommandType.UUID, entityType = ZoneResponse.class, description = "Filter by zone")
    private Long zoneId;

    @Parameter(name = ApiConstants.PROJECT_ID, type = CommandType.UUID, entityType = ProjectResponse.class, description = "Filter by project")
    private Long projectId;

    @Parameter(name = "operation", type = CommandType.STRING, description = "Filter by operation type")
    private String operation;

    @Parameter(name = "taskstatus", type = CommandType.STRING, description = "Filter by workspace status")
    private String taskStatus;

    @Parameter(name = ApiConstants.SORT_KEY, type = CommandType.STRING,
            description = "Workspace sort column: sourcevmname, operation, targetvmname, state, step, progress or created (default)")
    private String sortKey;

    @Parameter(name = "sortorder", type = CommandType.STRING, description = "Sort direction: asc or desc (default)")
    private String sortOrder;

    public String getSortKey() { return sortKey; }
    public String getSortOrder() { return sortOrder; }

    public Long getZoneId() { return zoneId; }
    public Long getProjectId() { return projectId; }
    public String getOperation() { return operation; }
    public String getTaskStatus() { return taskStatus; }

    @Override
    public void execute() {
        ListResponse<ImportVMTaskResponse> response = tasks.listImportWorkspaceTasks(this);
        response.setResponseName(getCommandName());
        setResponseObject(response);
    }
}
