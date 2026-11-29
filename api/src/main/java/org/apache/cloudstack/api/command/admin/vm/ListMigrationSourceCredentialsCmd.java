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
import org.apache.cloudstack.api.Parameter;
import org.apache.cloudstack.api.response.MigrationSourceCredentialResponse;
import org.apache.cloudstack.vm.MigrationSourceCredentialService;

import org.apache.cloudstack.api.BaseListCmd;
import org.apache.cloudstack.api.response.ListResponse;

@APICommand(name = "listMigrationSourceCredentials", description = "List migration source connection profiles",
        responseObject = MigrationSourceCredentialResponse.class, authorized = {RoleType.Admin}, since = "4.23")
public class ListMigrationSourceCredentialsCmd extends BaseListCmd {
    @Inject
    private MigrationSourceCredentialService credentials;

    @Parameter(name = "provider", type = CommandType.STRING, description = "Migration source provider")
    private String provider;
    @Parameter(name = "active", type = CommandType.BOOLEAN, description = "Filter by usage status")
    private Boolean active;

    @Override
    public void execute() {
        ListResponse<MigrationSourceCredentialResponse> result = credentials.list(provider, getKeyword(), active, getStartIndex(), getPageSizeVal());
        result.setResponseName(getCommandName());
        setResponseObject(result);
    }
}
