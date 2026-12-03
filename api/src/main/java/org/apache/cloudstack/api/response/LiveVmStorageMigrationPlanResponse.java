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

import java.util.ArrayList;
import java.util.List;

import org.apache.cloudstack.api.BaseResponse;

import com.google.gson.annotations.SerializedName;

public class LiveVmStorageMigrationPlanResponse extends BaseResponse {
    @SerializedName("virtualmachineid")
    private String vmId;

    @SerializedName("hostid")
    private String hostId;

    @SerializedName("requiresstoragemotion")
    private boolean requiresStorageMotion;

    @SerializedName("supported")
    private boolean supported;

    @SerializedName("reason")
    private String reason;

    @SerializedName("volume")
    private final List<Disk> disks = new ArrayList<>();

    public LiveVmStorageMigrationPlanResponse(String vmId, String hostId) {
        this.vmId = vmId;
        this.hostId = hostId;
    }

    public void setResult(boolean motion, String reason) {
        requiresStorageMotion = motion;
        supported = reason == null && disks.stream().allMatch(disk -> disk.reason == null);
        this.reason = reason;
    }

    public boolean isSupported() {
        return supported;
    }

    public void addDisk(Disk disk) {
        disks.add(disk);
    }

    public static class Disk {
        @SerializedName("id")
        private final String id;
        @SerializedName("sourcepoolid")
        private final String sourcePool;
        @SerializedName("targetpoolid")
        private final String targetPool;
        @SerializedName("targetpool")
        private final String targetName;
        @SerializedName("move")
        private final boolean move;
        @SerializedName("reason")
        private final String reason;

        public Disk(String id, String sourcePool, String targetPool, String targetName, boolean move, String reason) {
            this.id = id;
            this.sourcePool = sourcePool;
            this.targetPool = targetPool;
            this.targetName = targetName;
            this.move = move;
            this.reason = reason;
        }
    }
}
