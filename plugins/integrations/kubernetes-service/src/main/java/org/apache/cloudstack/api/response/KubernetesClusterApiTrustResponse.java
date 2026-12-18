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
package org.apache.cloudstack.api.response;

import java.util.List;

import org.apache.cloudstack.api.BaseResponse;
import org.apache.cloudstack.api.EntityReference;

import com.cloud.kubernetes.cluster.KubernetesCluster;
import com.cloud.serializer.Param;
import com.google.gson.annotations.SerializedName;

@EntityReference(value = KubernetesCluster.class)
public class KubernetesClusterApiTrustResponse extends BaseResponse {
    @SerializedName("status")
    @Param(description = "Latest Mold API trust reconciliation status")
    private String status;

    @SerializedName("generation")
    @Param(description = "SHA-256 of the canonical public CA bundle")
    private String generation;

    @SerializedName("serverNotAfter")
    @Param(description = "Server certificate expiration from a verified HTTPS exchange")
    private String serverNotAfter;

    @SerializedName("caNotAfter")
    @Param(description = "Expiration dates of the additional CA certificates")
    private List<String> caNotAfter;

    @SerializedName("rollouts")
    @Param(description = "Managed Kubernetes workloads updated in this operation")
    private List<String> rollouts;

    @SerializedName("registeredCsiNodes")
    @Param(description = "CSI nodes that registered after the rollout")
    private Integer registeredCsiNodes;

    @SerializedName("diagnostic")
    @Param(description = "Last reconciliation diagnostic")
    private String diagnostic;

    public void setStatus(String status) {
        this.status = status;
    }

    public void setDiagnostic(String diagnostic) {
        this.diagnostic = diagnostic;
    }
}
