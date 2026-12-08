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

import com.cloud.serializer.Param;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.annotations.SerializedName;
import org.apache.cloudstack.api.BaseResponse;

public class FtctlRetentionResponse extends BaseResponse {
    @SerializedName("virtualmachineid")
    @Param(description = "original FT virtual machine UUID")
    private final String virtualMachineId;
    @SerializedName("storageid")
    @Param(description = "GFS2 archive pool UUID")
    private final String storageId;
    @SerializedName("days")
    @Param(description = "minimum retention days")
    private final int days;
    @SerializedName("count")
    @Param(description = "minimum recent recovery set count")
    private final int count;
    @SerializedName("ready")
    @Param(description = "whether the current FT pair is ready for retention operations")
    private final boolean ready;
    @SerializedName("capacitywarning")
    @Param(description = "whether local or archive filesystem usage is at least 80 percent")
    private final boolean capacityWarning;
    @SerializedName("reason")
    @Param(description = "why retention is unavailable")
    private final String reason;
    @SerializedName("copies")
    @Param(description = "failback recovery sets in the host retention ledger")
    private final List<Copy> copies;

    public FtctlRetentionResponse() {
        this(null, null, 30, 3, false, false, null, List.of());
    }

    public FtctlRetentionResponse(String vm, String pool, int days, int count, boolean ready, boolean capacityWarning, String reason, List<Copy> copies) {
        setObjectName("ftctlretention");
        this.virtualMachineId = vm;
        this.storageId = pool;
        this.days = days;
        this.count = count;
        this.ready = ready;
        this.capacityWarning = capacityWarning;
        this.reason = reason;
        this.copies = copies;
    }

    public static final class Copy {
        @SerializedName("id")
        private final String id;
        @SerializedName("state")
        private final String state;
        @SerializedName("hostname")
        private final String host;
        @SerializedName("generation")
        private final String generation;
        @SerializedName("pinned")
        private final boolean pinned;
        @SerializedName("eligible")
        private final boolean eligible;
        @SerializedName("completedat")
        private final Long completedAt;
        @SerializedName("storageid")
        private final String pool;
        @SerializedName("disks")
        private final List<Disk> disks;

        public Copy(JsonObject row, String host) {
            id = row.get("id").getAsString();
            state = row.get("state").getAsString();
            this.host = host;
            generation = row.get("generation").getAsString();
            pinned = row.get("pinned").getAsBoolean();
            eligible = row.get("eligible").getAsBoolean();
            JsonElement completed = row.get("completed_at");
            completedAt = completed.isJsonNull() ? null : completed.getAsLong();
            JsonElement archive = row.get("archive_pool");
            pool = archive.isJsonNull() ? null : archive.getAsString();
            List<Disk> entries = new java.util.ArrayList<>();
            for (JsonElement item : row.getAsJsonArray("disks")) {
                JsonObject disk = item.getAsJsonObject();
                entries.add(new Disk(disk.get("target").getAsString(), disk.get("size").getAsLong()));
            }
            disks = entries;
        }
    }

    public static final class Disk {
        @SerializedName("target")
        private final String target;
        @SerializedName("size")
        private final long size;

        public Disk(String target, long size) {
            this.target = target;
            this.size = size;
        }
    }
}
