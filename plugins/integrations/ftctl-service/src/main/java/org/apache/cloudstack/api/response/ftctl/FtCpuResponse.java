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
package org.apache.cloudstack.api.response.ftctl;

import com.cloud.serializer.Param;
import com.google.gson.annotations.SerializedName;
import org.apache.cloudstack.api.BaseResponse;

public class FtCpuResponse extends BaseResponse {
    @SerializedName("machine") @Param(description = "KVM machine type") private String machine;
    @SerializedName("compatible") @Param(description = "live CPU verified on both hosts") private boolean compatible;
    @SerializedName("candidate") @Param(description = "proposed CPU verified on both hosts") private boolean candidate;
    @SerializedName("model") @Param(description = "proposed CPU model") private String model;
    @SerializedName("models") @Param(description = "shared model names") private java.util.List<String> models;
    @SerializedName("applied") @Param(description = "model saved") private boolean applied;
    @SerializedName("sourceversion") @Param(description = "source versions") private String sourceVersion;
    @SerializedName("peerversion") @Param(description = "peer versions") private String peerVersion;

    public boolean isCompatible() {
        return compatible;
    }

    public void assign(String machine, boolean compatible, boolean candidate, String model, java.util.List<String> models,
            boolean applied, String sourceVersion, String peerVersion) {
        setObjectName("ftcpu");
        this.machine = machine;
        this.compatible = compatible;
        this.candidate = candidate;
        this.model = model;
        this.models = models;
        this.applied = applied;
        this.sourceVersion = sourceVersion;
        this.peerVersion = peerVersion;
    }
}
