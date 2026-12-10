//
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
//

package com.cloud.hypervisor.kvm.storage;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import com.cloud.agent.api.PhysicalStorageCapacity;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

public class RbdCapacityAdmissionTest {
    private static final String POOLS = "{\"pools\":[{\"name\":\"rbd\",\"stats\":{\"stored\":1000,\"bytes_used\":3000,\"max_avail\":5000,\"quota_bytes\":2000}}]}";

    @Test
    public void usesPoolQuotaAndLogicalWritableBytesOnTheSameBasis() {
        JsonObject status = new JsonParser().parse("{\"fsid\":\"cluster-A\",\"health\":{\"checks\":{}}}").getAsJsonObject();
        PhysicalStorageCapacity sample = RbdVolumeAllocation.parseAdmissionCapacity("rbd", new JsonParser().parse(POOLS).getAsJsonObject(), status);
        assertEquals("cluster-A", sample.getBackendIdentity());
        assertEquals(1000, sample.getUsedBytes());
        assertEquals(1000, sample.getWritableBytes());
        assertEquals(2000, sample.getTotalBytes());
        assertEquals(Long.valueOf(3000), sample.getCephRawUsedBytes());
        assertTrue(sample.isWritable());
    }

    @Test
    public void recordsNearfullEvenWhenLogicalBytesRemain() {
        JsonObject status = new JsonParser().parse("{\"fsid\":\"cluster-A\",\"health\":{\"checks\":{\"OSD_NEARFULL\":{}}}}").getAsJsonObject();
        assertFalse(RbdVolumeAllocation.parseAdmissionCapacity("rbd",
                new JsonParser().parse(POOLS).getAsJsonObject(), status).isWritable());
    }
}
