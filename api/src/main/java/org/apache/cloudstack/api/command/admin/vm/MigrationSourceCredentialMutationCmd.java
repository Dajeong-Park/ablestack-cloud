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

import org.apache.cloudstack.api.ApiErrorCode;
import org.apache.cloudstack.api.BaseCmd;
import org.apache.cloudstack.api.Parameter;
import org.apache.cloudstack.api.ServerApiException;
import org.apache.cloudstack.api.response.MigrationSourceCredentialResponse;
import org.apache.cloudstack.api.response.ZoneResponse;
import org.apache.cloudstack.vm.MigrationSourceCredentialService;
import org.apache.cloudstack.vm.MigrationSourceCredential;
import org.apache.cloudstack.vm.UnmanagedVMsManager;

public abstract class MigrationSourceCredentialMutationCmd extends BaseCmd {
    @Inject
    protected MigrationSourceCredentialService credentials;
    @Inject
    protected UnmanagedVMsManager importer;

    @Parameter(name = "id", type = CommandType.STRING, description = "Source credential id")
    private String id;

    @Parameter(name = "revision", type = CommandType.LONG, description = "Source credential revision")
    private Long revision;

    @Parameter(name = "name", type = CommandType.STRING, description = "Source credential name")
    private String name;

    @Parameter(name = "provider", type = CommandType.STRING, description = "Source credential provider")
    private String provider;

    @Parameter(name = "endpoint", type = CommandType.STRING, description = "Source credential endpoint")
    private String endpoint;

    @Parameter(name = "username", type = CommandType.STRING, description = "Source credential username")
    private String username;

    @Parameter(name = "password", type = CommandType.STRING, length = 4096, description = "Source credential password")
    private String password;

    @Parameter(name = "datacenter", type = CommandType.STRING, description = "Source credential datacenter")
    private String datacenter;

    @Parameter(name = "sshport", type = CommandType.INTEGER, description = "Source credential sshport")
    private Integer sshPort;

    @Parameter(name = "trust", type = CommandType.STRING, length = 16384, description = "Source credential trust")
    private String trust;

    @Parameter(name = "trustmode", type = CommandType.STRING, length = 16, description = "TLS certificate verification mode")
    private String trustMode;

    @Parameter(name = "prismtype", type = CommandType.STRING, description = "Source credential prismtype")
    private String prismType;

    @Parameter(name = "active", type = CommandType.BOOLEAN, description = "Source credential active")
    private Boolean active;

    @Parameter(name = "zoneid", type = CommandType.UUID, entityType = ZoneResponse.class, description = "Source credential zoneid")
    private Long zoneId;

    public String getId() { return id; }
    public Long getRevision() { return revision; }
    public String getName() { return name; }
    public String getProvider() { return provider; }
    public String getEndpoint() { return endpoint; }
    public String getUsername() { return username; }
    public String getPassword() { return password; }
    public String getDatacenter() { return datacenter; }
    public Integer getSshPort() { return sshPort; }
    public String getTrust() { return trust; }
    public String getTrustMode() { return trustMode; }
    public String getPrismType() { return prismType; }
    public Boolean getActive() { return active; }
    public Long getZoneId() { return zoneId; }

    public void verifySourceConnection(MigrationSourceCredential value) {
        importer.verifyMigrationSourceConnection(value, zoneId);
    }

    protected void requirePost() {
        if (getHttpMethod() != HTTPMethod.POST) {
            throw new ServerApiException(ApiErrorCode.PARAM_ERROR, "Use POST for migration source credential operations");
        }
    }

    protected void respond(MigrationSourceCredentialResponse response) {
        response.setResponseName(getCommandName());
        setResponseObject(response);
    }

    @Override
    public long getEntityOwnerId() {
        return org.apache.cloudstack.context.CallContext.current().getCallingAccountId();
    }
}
