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

public class FtctlMemoryRecoveryResponse extends BaseResponse {
    @SerializedName("id")
    @Param(description = "UUID of the isolated libvirt VM")
    private final String id;

    @SerializedName("name")
    @Param(description = "name of the isolated libvirt VM")
    private final String name;

    @SerializedName("host")
    @Param(description = "name of the recovery host")
    private final String host;

    public FtctlMemoryRecoveryResponse() {
        this(null, null, null);
    }

    public FtctlMemoryRecoveryResponse(String id, String name, String host) {
        this.id = id;
        this.name = name;
        this.host = host;
        setObjectName("ftctlmemoryrecovery");
    }
}
