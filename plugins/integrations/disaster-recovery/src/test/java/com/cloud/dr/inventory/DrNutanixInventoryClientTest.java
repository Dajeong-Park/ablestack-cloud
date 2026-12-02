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
package com.cloud.dr.inventory;

import java.util.Map;

import com.google.gson.JsonParser;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

public class DrNutanixInventoryClientTest {
    private final DrNutanixInventoryClient inventory = new DrNutanixInventoryClient();

    @Test
    public void retainsPrismUefiAndExplicitNonSecureBoot() {
        Map<String, String> hardware = inventory.hardware(JsonParser.parseString(
                "{\"num_vcpus\":2,\"num_cores_per_vcpu\":3,\"memory_mb\":3072,"
                        + "\"boot\":{\"uefi_boot\":true,\"secure_boot\":false}}").getAsJsonObject());
        assertEquals("6", hardware.get("cpuCount"));
        assertEquals("3072", hardware.get("memoryMiB"));
        assertEquals("UEFI", hardware.get("firmware"));
        assertEquals("false", hardware.get("secureBoot"));
    }

    @Test
    public void missingBootEvidenceDoesNotInferBios() {
        Map<String, String> hardware = inventory.hardware(JsonParser.parseString(
                "{\"num_vcpus\":1,\"num_cores_per_vcpu\":1,\"memory_mb\":1024}").getAsJsonObject());
        assertEquals("1024", hardware.get("memoryMiB"));
        assertFalse(hardware.containsKey("firmware"));
        assertFalse(hardware.containsKey("secureBoot"));
    }
}
