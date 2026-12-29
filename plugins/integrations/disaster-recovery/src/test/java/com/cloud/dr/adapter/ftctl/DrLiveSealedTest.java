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
package com.cloud.dr.adapter.ftctl;

import org.junit.Assert;
import org.junit.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

public class DrLiveSealedTest {
    @Test
    public void requiresReadyEvidenceAndAllRbdDisks() {
        JsonObject spec = JsonParser.parseString("{planUuid:'p',runUuid:'r',checkpointSequence:1,checkpointState:'READY',"
                + "checkpointRef:'ftctl:p:producer:1',disks:[{provider:'RBD'}]}").getAsJsonObject();
        JsonObject request = new JsonObject();
        Assert.assertFalse(FtctlDrUnifiedActionAdapter.isolatedRbdCheckpoint(request, spec, "p", "r"));
        request.addProperty("networkMode", "ISOLATED_NETWORK");
        Assert.assertTrue(FtctlDrUnifiedActionAdapter.isolatedRbdCheckpoint(request, spec, "p", "r"));
        Assert.assertFalse(FtctlDrUnifiedActionAdapter.isolatedRbdCheckpoint(request, spec, "other", "r"));
        spec.addProperty("checkpointState", "PENDING");
        Assert.assertFalse(FtctlDrUnifiedActionAdapter.isolatedRbdCheckpoint(request, spec, "p", "r"));
        spec.addProperty("checkpointState", "READY");
        spec.getAsJsonArray("disks").add(JsonParser.parseString("{provider:'FILE'}"));
        Assert.assertFalse(FtctlDrUnifiedActionAdapter.isolatedRbdCheckpoint(request, spec, "p", "r"));
    }
}
