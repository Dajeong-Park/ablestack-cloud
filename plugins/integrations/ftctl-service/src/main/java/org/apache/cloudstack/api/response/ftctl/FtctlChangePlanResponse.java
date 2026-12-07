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

import java.util.List;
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

    @SerializedName("memoryavailable")
    @Param(description = "whether all protected disks and volatile guest state can be captured")
    private final boolean memoryAvailable;

    @SerializedName("memoryreason")
    @Param(description = "why the current host cannot capture volatile guest state")
    private final String memoryReason;

    @SerializedName("plan")
    @Param(description = "the durable plan phase, results and retry status")
    private final Map<String, Object> plan;

    @SerializedName("volumes")
    @Param(description = "attached protected volumes eligible for planned capture")
    private final List<Map<String, String>> volumes;

    @SerializedName("copies")
    @Param(description = "completed FT recovery snapshots available for isolated restore")
    private final List<RecoveryCopy> copies;

    public FtctlChangePlanResponse() {
        this(null, null, false, false, null, Map.of(), List.of(), List.of());
    }

    public FtctlChangePlanResponse(String virtualMachineId, String generation, boolean available,
            boolean memoryAvailable, String memoryReason, Map<String, Object> plan, List<Map<String, String>> volumes, List<RecoveryCopy> copies) {
        this.virtualMachineId = virtualMachineId;
        this.generation = generation;
        this.available = available;
        this.memoryAvailable = memoryAvailable;
        this.memoryReason = memoryReason;
        this.plan = plan;
        this.volumes = volumes;
        this.copies = copies;
        setObjectName("ftctlchangeplan");
    }

    public static final class RecoveryCopy {
        @SerializedName("id")
        private final String id;

        @SerializedName("created")
        private final long created;

        @SerializedName("disks")
        private final List<RecoveryDisk> disks;

        @SerializedName("scope")
        private final String scope;

        @SerializedName("memory")
        private final boolean memory;

        public RecoveryCopy(String id, long created, List<RecoveryDisk> disks, String scope, boolean memory) {
            this.id = id;
            this.created = created;
            this.disks = disks;
            this.scope = scope;
            this.memory = memory;
        }
    }

    public static final class RecoveryDisk {
        @SerializedName("id")
        private final String id;

        @SerializedName("name")
        private final String name;

        @SerializedName("size")
        private final long size;

        public RecoveryDisk(String id, String name, long size) {
            this.id = id;
            this.name = name;
            this.size = size;
        }
    }
}
