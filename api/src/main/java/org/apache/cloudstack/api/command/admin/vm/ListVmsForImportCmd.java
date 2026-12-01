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

import com.cloud.exception.ConcurrentOperationException;
import com.cloud.exception.InsufficientCapacityException;
import com.cloud.exception.NetworkRuleConflictException;
import com.cloud.exception.ResourceAllocationException;
import com.cloud.exception.ResourceUnavailableException;
import com.cloud.user.Account;
import org.apache.cloudstack.acl.RoleType;
import org.apache.cloudstack.api.APICommand;
import org.apache.cloudstack.api.MigrationSourceCredentialRequest;
import org.apache.cloudstack.vm.MigrationSourceCredential;
import org.apache.cloudstack.api.ApiConstants;
import org.apache.cloudstack.api.BaseListCmd;
import org.apache.cloudstack.api.Parameter;
import org.apache.cloudstack.api.ResponseObject;
import org.apache.cloudstack.api.ServerApiException;
import org.apache.cloudstack.api.response.ListResponse;
import org.apache.cloudstack.api.response.ClusterResponse;
import org.apache.cloudstack.api.response.UnmanagedInstanceResponse;
import org.apache.cloudstack.api.response.VmwareDatacenterResponse;
import org.apache.cloudstack.api.response.ZoneResponse;
import org.apache.cloudstack.context.CallContext;
import org.apache.cloudstack.vm.UnmanagedInstanceTO;
import org.apache.cloudstack.vm.VmImportService;

import javax.inject.Inject;

@APICommand(name = "listVmsForImport",
        description = "Lists virtual machines on a unmanaged host",
        responseObject = UnmanagedInstanceResponse.class,
        responseView = ResponseObject.ResponseView.Full,
        entityType = {UnmanagedInstanceTO.class},
        requestHasSensitiveInfo = true,
        responseHasSensitiveInfo = true,
        authorized = {RoleType.Admin},
        since = "4.19.0")
public class ListVmsForImportCmd extends BaseListCmd implements MigrationSourceCredentialRequest {

    @Parameter(name = "sourcecredentialid", type = CommandType.STRING, description = "Saved migration source credential ID")
    private String sourceCredentialId;
    @Parameter(name = "sourcecredentialrevision", type = CommandType.LONG, description = "Credential revision used to read the original inventory")
    private Long sourceCredentialRevision;
    private transient MigrationSourceCredential sourceCredential;

    @Override
    public String getSourceCredentialId() { return sourceCredentialId; }
    @Override
    public Long getSourceCredentialRevision() { return sourceCredentialRevision; }
    public MigrationSourceCredential getBoundSourceCredential() { return sourceCredential; }

    @Override
    public boolean hasInlineSourceConnection() {
        return host != null || vcenter != null || username != null || password != null || existingVcenterId != null || Boolean.TRUE.equals(insecure);
    }

    @Override
    public String getCredentialProvider() {
        String kind = getSourceProvider();
        String type = getHypervisor();
        if ("vmware".equalsIgnoreCase(kind) || "vmware".equalsIgnoreCase(type)) return "vmware";
        if ("nutanix".equalsIgnoreCase(kind) || "nutanix".equalsIgnoreCase(type) || "ahv".equalsIgnoreCase(type)) return "nutanix";
        return "kvm".equalsIgnoreCase(type) ? "kvm" : null;
    }

    @Override
    public void bindSourceCredential(MigrationSourceCredential credential) {
        this.sourceCredential = credential;
    }


    @Inject
    public VmImportService vmImportService;

    /////////////////////////////////////////////////////
    //////////////// API parameters /////////////////////
    /////////////////////////////////////////////////////

    @Parameter(name = ApiConstants.ZONE_ID,
            type = CommandType.UUID,
            entityType = ZoneResponse.class,
            required = true,
            description = "the zone ID")
    private Long zoneId;

    @Parameter(name = ApiConstants.USERNAME,
            type = CommandType.STRING,
            description = "the username for the host")
    private String username;

    @Parameter(name = ApiConstants.PASSWORD,
            type = CommandType.STRING,
            description = "the password for the host")
    private String password;

    @Parameter(name = ApiConstants.HOST,
            type = CommandType.STRING,
            description = "the host name or IP address")
    private String host;

    @Parameter(name = ApiConstants.HYPERVISOR,
            type = CommandType.STRING,
            required = true,
            description = "hypervisor type of the host")
    private String hypervisor;

    @Parameter(name = ApiConstants.CLUSTER_ID,
            type = CommandType.UUID,
            entityType = ClusterResponse.class,
            description = "the destination KVM cluster ID used to select an ablestack-v2k inventory host")
    private Long clusterId;

    @Parameter(name = ApiConstants.EXISTING_VCENTER_ID,
            type = CommandType.UUID,
            entityType = VmwareDatacenterResponse.class,
            description = "UUID of a linked existing vCenter")
    private Long existingVcenterId;

    @Parameter(name = ApiConstants.VCENTER,
            type = CommandType.STRING,
            description = "the name/IP of the vCenter. If omitted, host is used for VMware source inventory.")
    private String vcenter;

    @Parameter(name = ApiConstants.DATACENTER_NAME,
            type = CommandType.STRING,
            description = "name of VMware datacenter")
    private String datacenterName;

    @Parameter(name = ApiConstants.INSTANCE_NAME,
            type = CommandType.STRING,
            description = "name of one source VM to retrieve with detailed inventory")
    private String instanceName;

    @Parameter(name = "sourceprovider",
            type = CommandType.STRING,
            description = "source provider for ablestack import. Supported values: kvm, vmware, nutanix")
    private String sourceProvider;

    @Parameter(name = "sourceapi",
            type = CommandType.STRING,
            description = "source API selection for Nutanix inventory. Supported values: auto, v4, v3, v2")
    private String sourceApi;

    @Parameter(name = "insecure",
            type = CommandType.BOOLEAN,
            description = "skip TLS verification for Nutanix Prism when true")
    private Boolean insecure;

    /////////////////////////////////////////////////////
    /////////////////// Accessors ///////////////////////
    /////////////////////////////////////////////////////

    public Long getZoneId() {
        return zoneId;
    }

    public String getUsername() {
        if (sourceCredential != null) {
            return sourceCredential.getUsername();
        }
        return username;
    }

    public String getPassword() {
        if (sourceCredential != null) {
            return sourceCredential.getPassword();
        }
        return password;
    }

    public String getHost() {
        if (sourceCredential != null) {
            return sourceCredential.getEndpoint();
        }
        return host;
    }

    public String getHypervisor() {
        return hypervisor;
    }

    public Long getClusterId() {
        return clusterId;
    }

    public Long getExistingVcenterId() {
        return existingVcenterId;
    }

    public String getVcenter() {
        if (sourceCredential != null) {
            return sourceCredential.getEndpoint();
        }
        return vcenter;
    }

    public String getDatacenterName() {
        if (sourceCredential != null && datacenterName == null) {
            return sourceCredential.getDatacenter();
        }
        return datacenterName;
    }

    public String getInstanceName() {
        return instanceName;
    }

    public String getSourceProvider() {
        return sourceProvider;
    }

    public String getSourceApi() {
        if (getBoundSourceCredential() != null && "nutanix".equals(getCredentialProvider())) return "v3";
        return sourceApi;
    }

    public boolean isInsecure() {
        if (getBoundSourceCredential() != null) return getBoundSourceCredential().isInsecure();
        return Boolean.TRUE.equals(insecure);
    }

    /////////////////////////////////////////////////////
    /////////////// API Implementation///////////////////
    /////////////////////////////////////////////////////

    @Override
    public void execute() throws ResourceUnavailableException, InsufficientCapacityException, ServerApiException, ConcurrentOperationException, ResourceAllocationException, NetworkRuleConflictException {
        ListResponse<UnmanagedInstanceResponse> response = vmImportService.listVmsForImport(this);
        response.setResponseName(getCommandName());
        setResponseObject(response);
    }

    @Override
    public long getEntityOwnerId() {
        Account account = CallContext.current().getCallingAccount();
        if (account != null) {
            return account.getId();
        }
        return Account.ACCOUNT_ID_SYSTEM;
    }
}
