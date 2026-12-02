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
package com.cloud.dr;

import java.util.HashMap;
import java.util.Map;

import com.cloud.exception.InvalidParameterValueException;
import com.cloud.service.ServiceOfferingVO;
import com.cloud.vm.VmDetailConstants;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/** The immutable Cloud-owned sizing snapshot for a recovery run. */
public final class DrRunTargetCompute {
    private final String offeringUuid;
    private final int cpuNumber;
    private final int cpuSpeed;
    private final int memoryMiB;

    public DrRunTargetCompute(String offeringUuid, int cpuNumber, int cpuSpeed, int memoryMiB) {
        this.offeringUuid = offeringUuid;
        this.cpuNumber = cpuNumber;
        this.cpuSpeed = cpuSpeed;
        this.memoryMiB = memoryMiB;
    }

    public String offeringUuid() {
        return offeringUuid;
    }

    public int cpuNumber() {
        return cpuNumber;
    }

    public int cpuSpeed() {
        return cpuSpeed;
    }

    public int memoryMiB() {
        return memoryMiB;
    }

    public static final String INPUT = "targetComputeInput";
    public static final String SNAPSHOT = "targetCompute";
    public static final String OFFERING = "serviceOfferingId";
    public static final String CPU = "cpuNumber";
    public static final String SPEED = "cpuSpeed";
    public static final String MEMORY = "memoryMiB";

    public static boolean appliesTo(String runType) {
        return DrConstants.RUN_TYPE_FAILOVER.equalsIgnoreCase(runType)
                || DrConstants.RUN_TYPE_TEST_FAILOVER.equalsIgnoreCase(runType);
    }

    public static JsonObject request(String raw) {
        if (raw == null) {
            return new JsonObject();
        }
        JsonElement value = JsonParser.parseString(raw);
        return value.isJsonObject() ? value.getAsJsonObject() : new JsonObject();
    }

    public static JsonObject input(String requestJson) {
        JsonObject value = request(requestJson);
        return value.has(INPUT) ? value.getAsJsonObject(INPUT) : new JsonObject();
    }

    public static DrRunTargetCompute fromRun(DrRunVO run) {
        if (run == null || !appliesTo(run.getRunType())) {
            return null;
        }
        JsonObject value = request(run.getRequestJson()).getAsJsonObject(SNAPSHOT);
        if (value == null) {
            return null;
        }
        return new DrRunTargetCompute(value.get(OFFERING).getAsString(), positive(value, CPU),
                positive(value, SPEED), positive(value, MEMORY));
    }

    static Integer positive(JsonObject input, String field) {
        if (!input.has(field)) {
            return null;
        }
        try {
            int number = input.get(field).getAsBigDecimal().intValueExact();
            if (number > 0) {
                return number;
            }
        } catch (RuntimeException ignored) {
            // Report the same field-specific error for all invalid representations.
        }
        throw new InvalidParameterValueException("DR_TARGET_COMPUTE_SIZE_INVALID: " + field);
    }

    public JsonObject json() {
        JsonObject result = new JsonObject();
        result.addProperty(OFFERING, offeringUuid);
        result.addProperty(CPU, cpuNumber);
        result.addProperty(SPEED, cpuSpeed);
        result.addProperty(MEMORY, memoryMiB);
        return result;
    }

    void applyTo(DrPlanGuidedSpec spec) {
        spec.setTargetComputeRef(offeringUuid);
        spec.setTargetCpuNumber(cpuNumber);
        spec.setTargetCpuSpeed(cpuSpeed);
        spec.setTargetMemory(memoryMiB);
    }

    Map<String, String> customDetails(ServiceOfferingVO offering) {
        Map<String, String> details = new HashMap<>();
        if (offering.getCpu() == null) {
            details.put(VmDetailConstants.CPU_NUMBER, Integer.toString(cpuNumber));
        }
        if (offering.getSpeed() == null) {
            details.put(VmDetailConstants.CPU_SPEED, Integer.toString(cpuSpeed));
        }
        if (offering.getRamSize() == null) {
            details.put(VmDetailConstants.MEMORY, Integer.toString(memoryMiB));
        }
        return details;
    }
}
