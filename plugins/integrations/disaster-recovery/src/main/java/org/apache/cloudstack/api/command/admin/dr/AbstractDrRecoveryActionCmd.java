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
package org.apache.cloudstack.api.command.admin.dr;

import com.cloud.dr.DrRunTargetCompute;
import com.google.gson.JsonObject;
import org.apache.cloudstack.api.Parameter;

public abstract class AbstractDrRecoveryActionCmd extends AbstractDrPlanActionCmd {
    @Parameter(name = "targetcomputeref", type = CommandType.STRING,
            description = "UUID of the target compute offering for this recovery run")
    private String targetComputeRef;

    @Parameter(name = "targetcpunumber", type = CommandType.INTEGER,
            description = "target virtual CPU count for a customizable offering")
    private Integer targetCpuNumber;

    @Parameter(name = "targetcpuspeed", type = CommandType.INTEGER,
            description = "target virtual CPU frequency in MHz for a customizable offering")
    private Integer targetCpuSpeed;

    @Parameter(name = "targetmemory", type = CommandType.INTEGER,
            description = "target memory in MiB for a customizable offering")
    private Integer targetMemory;

    @Override
    protected boolean allowIdempotentReplay() {
        return true;
    }

    @Override
    protected final void addRequestProperties(JsonObject request) {
        addComputeInput(request);
        addRecoveryRequestProperties(request);
    }

    @Override
    protected String buildReplayRequestJson() {
        JsonObject request = new JsonObject();
        addProperty(request, "actionIntent", getRunType());
        addComputeInput(request);
        return request.toString();
    }

    private void addComputeInput(JsonObject request) {
        JsonObject compute = new JsonObject();
        addProperty(compute, DrRunTargetCompute.OFFERING, targetComputeRef);
        addProperty(compute, DrRunTargetCompute.CPU, targetCpuNumber);
        addProperty(compute, DrRunTargetCompute.SPEED, targetCpuSpeed);
        addProperty(compute, DrRunTargetCompute.MEMORY, targetMemory);
        if (!compute.entrySet().isEmpty()) {
            request.add(DrRunTargetCompute.INPUT, compute);
        }
    }

    protected abstract void addRecoveryRequestProperties(JsonObject request);
}
