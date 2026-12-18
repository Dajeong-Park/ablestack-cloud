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
package org.apache.cloudstack.api.command.user.kubernetes.cluster;

import javax.inject.Inject;

import com.cloud.kubernetes.cluster.KubernetesCluster;
import com.cloud.kubernetes.cluster.KubernetesClusterEventTypes;
import com.cloud.kubernetes.cluster.KubernetesClusterService;
import com.cloud.kubernetes.cluster.KubernetesMoldApiTrust;
import com.cloud.utils.exception.CloudRuntimeException;
import org.apache.cloudstack.acl.RoleType;
import org.apache.cloudstack.api.APICommand;
import org.apache.cloudstack.api.ApiCommandResourceType;
import org.apache.cloudstack.api.ApiConstants;
import org.apache.cloudstack.api.ApiErrorCode;
import org.apache.cloudstack.api.BaseAsyncCmd;
import org.apache.cloudstack.api.Parameter;
import org.apache.cloudstack.api.ServerApiException;
import org.apache.cloudstack.api.response.KubernetesClusterApiTrustResponse;
import org.apache.cloudstack.api.response.KubernetesClusterResponse;
import org.apache.cloudstack.context.CallContext;

@APICommand(name = "reconcileKubernetesClusterApiTrust",
        description = "Apply or inspect the Mold API endpoint and public CA bundle used by a managed Kubernetes cluster",
        responseObject = KubernetesClusterApiTrustResponse.class,
        entityType = KubernetesCluster.class,
        authorized = RoleType.Admin)
public class ReconcileKubernetesClusterApiTrustCmd extends BaseAsyncCmd {
    @Inject
    private KubernetesClusterService clusterService;

    @Parameter(name = ApiConstants.ID, type = CommandType.UUID, entityType = KubernetesClusterResponse.class,
            required = true, description = "ID of a Running Mold-managed Kubernetes cluster")
    private Long id;

    @Parameter(name = "apiurl", type = CommandType.STRING, length = KubernetesMoldApiTrust.MAX_ENDPOINT_LENGTH,
            description = "Override the Mold API URL for this cluster")
    private String apiUrl;

    @Parameter(name = "cabundle", type = CommandType.STRING, length = KubernetesMoldApiTrust.MAX_ENCODED_BUNDLE_LENGTH,
            description = "Base64-encoded PEM bundle of additional public Mold API CA certificates")
    private String caBundle;

    @Parameter(name = "usedefaults", type = CommandType.BOOLEAN,
            description = "Restore the management server API endpoint and the current Mold Root CA")
    private Boolean useDefaults;

    @Parameter(name = "statusonly", type = CommandType.BOOLEAN,
            description = "Return the recorded application state without contacting the cluster")
    private Boolean statusOnly;

    public Long getId() {
        return id;
    }

    public String getApiUrl() {
        return apiUrl;
    }

    public String getCaBundle() {
        return caBundle;
    }

    public boolean isUseDefaults() {
        return Boolean.TRUE.equals(useDefaults);
    }

    public boolean isStatusOnly() {
        return Boolean.TRUE.equals(statusOnly);
    }

    @Override
    public String getEventType() {
        return KubernetesClusterEventTypes.EVENT_KUBERNETES_CLUSTER_API_TRUST;
    }

    @Override
    public String getEventDescription() {
        return "Reconciling Mold API trust for Kubernetes cluster " + id;
    }

    @Override
    public long getEntityOwnerId() {
        return CallContext.current().getCallingAccount().getId();
    }

    @Override
    public ApiCommandResourceType getApiResourceType() {
        return ApiCommandResourceType.KubernetesCluster;
    }

    @Override
    public void execute() {
        try {
            KubernetesClusterApiTrustResponse response = clusterService.reconcileKubernetesClusterApiTrust(this);
            response.setObjectName("kubernetesclusterapitrust");
            response.setResponseName(getCommandName());
            setResponseObject(response);
        } catch (CloudRuntimeException error) {
            throw new ServerApiException(ApiErrorCode.INTERNAL_ERROR, error.getMessage());
        }
    }
}
