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

import java.util.Map;

import com.cloud.serializer.Param;
import com.google.gson.annotations.SerializedName;
import org.apache.cloudstack.api.BaseResponse;

public class FtctlChangePlanResponse extends BaseResponse {
    @SerializedName("virtualmachineid")
    @Param(description = "the primary VM UUID")
    private final String virtualMachineId;

    @SerializedName("generation")
    @Param(description = "registered protection generation for the approval")
    private final String generation;

    @SerializedName("available")
    @Param(description = "whether the protection pair can accept a new change plan")
    private final boolean available;

    @SerializedName("plan")
    @Param(description = "the durable plan phase, results and retry status")
    private final Map<String, Object> plan;

    public FtctlChangePlanResponse() {
        this(null, null, false, Map.of());
    }

    public FtctlChangePlanResponse(String virtualMachineId, String generation, boolean available, Map<String, Object> plan) {
        this.virtualMachineId = virtualMachineId;
        this.generation = generation;
        this.available = available;
        this.plan = plan;
        setObjectName("ftctlchangeplan");
    }
}
