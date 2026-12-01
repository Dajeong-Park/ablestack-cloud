/*
Licensed to the Apache Software Foundation (ASF) under one
or more contributor license agreements.  See the NOTICE file
distributed with this work for additional information
regarding copyright ownership.  The ASF licenses this file
to you under the Apache License, Version 2.0 (the
"License"); you may not use this file except in compliance
with the License.  You may obtain a copy of the License at

  http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing,
software distributed under the License is distributed on an
"AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
KIND, either express or implied.  See the License for the
specific language governing permissions and limitations
under the License.
*/

// Licensed to the Apache Software Foundation (ASF) under one
// or more contributor license agreements. See the NOTICE file
// distributed with this work for additional information.
package com.cloud.dr;

import java.util.HashMap;
import java.util.Map;
import org.junit.Test;
import org.junit.Assert;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.cloud.utils.exception.CloudRuntimeException;

public class DrHardwareCompatibilityPolicyTest {
    @Test public void tuningAndComputeDifferencesDoNotChangeBootCompatibility() {
        for (String sourceValue : new String[] {null, "true", "false"}) {
            for (String targetValue : new String[] {null, "true", "false"}) {
                Map<String, String> source = new HashMap<>();
                Map<String, String> target = new HashMap<>();
                source.put("UEFI", "LEGACY"); target.put("UEFI", "legacy");
                source.put("iothreads", sourceValue); target.put("iothreads", targetValue);
                source.put("io.policy", "native"); target.put("io.policy", "io_uring");
                source.put("memory", "4096"); target.put("memory", "8192");
                DrHardwareCompatibilityPolicy.verifyDetails(source, target);
            }
        }
    }
    @Test(expected = CloudRuntimeException.class) public void firmwareMismatchStillBlocks() {
        DrHardwareCompatibilityPolicy.verifyDetails(Map.of("UEFI", "LEGACY"), Map.of());
    }
    @Test(expected = CloudRuntimeException.class) public void securityMismatchStillBlocks() {
        DrHardwareCompatibilityPolicy.verifyDetails(Map.of("UEFI", "SECURE"), Map.of("UEFI", "LEGACY"));
    }
    @Test(expected = CloudRuntimeException.class) public void requiredControllerStillBlocks() {
        DrHardwareCompatibilityPolicy.verifyDetails(Map.of("rootDiskController", "virtio"),
                Map.of("rootDiskController", "scsi"));
    }
    @Test public void nutanixGuidedBootUsesPrismForAnOlderDefaultWithoutTouchingOtherHardware() {
        JsonObject mapping = JsonParser.parseString("{\"target\":{\"hardware\":{\"bootType\":\"BIOS\","
                + "\"bootMode\":\"LEGACY\",\"rootDiskController\":\"scsi\"}}}").getAsJsonObject();
        mapping.addProperty("schemaVersion", DrPlanGuidedSpecBuilder.MAPPING_SCHEMA_VERSION);
        JsonObject verified = new JsonObject();
        verified.addProperty("firmware", "UEFI");
        verified.addProperty("secureBoot", true);

        new DrTargetHardwareResolver().refreshNutanixGuidedBoot(mapping, verified);

        JsonObject target = mapping.getAsJsonObject("target").getAsJsonObject("hardware");
        Assert.assertEquals("UEFI", target.get("bootType").getAsString());
        Assert.assertEquals("SECURE", target.get("bootMode").getAsString());
        Assert.assertEquals("scsi", target.get("rootDiskController").getAsString());
    }

    @Test public void nutanixGuidedBootPreservesExplicitTargetFieldsAndExpertMapping() {
        JsonObject mapping = JsonParser.parseString("{\"targetBootType\":\"BIOS\",\"targetBootMode\":\"LEGACY\"}").getAsJsonObject();
        JsonObject verified = new JsonObject();
        verified.addProperty("firmware", "UEFI");
        verified.addProperty("secureBoot", true);
        DrTargetHardwareResolver resolver = new DrTargetHardwareResolver();

        resolver.refreshNutanixGuidedBoot(mapping, verified);
        Assert.assertFalse(mapping.has("target"));

        mapping.addProperty("schemaVersion", DrPlanGuidedSpecBuilder.MAPPING_SCHEMA_VERSION);
        resolver.refreshNutanixGuidedBoot(mapping, verified);
        JsonObject target = mapping.getAsJsonObject("target").getAsJsonObject("hardware");
        Assert.assertEquals("BIOS", target.get("bootType").getAsString());
        Assert.assertEquals("LEGACY", target.get("bootMode").getAsString());
    }

    @Test public void bootEvidenceOmitsPerformanceButKeepsSourceIdentity() {
        Assert.assertEquals(JsonParser.parseString("{\"sourceVmRef\":\"vm-1\",\"vmDetails\":{\"uefi\":\"legacy\"}}"),
                DrHardwareCompatibilityPolicy.bootSnapshot(JsonParser.parseString(
                        "{\"sourceVmRef\":\"vm-1\",\"cpuCount\":4,\"vmDetails\":{\"UEFI\":\"LEGACY\",\"iothreads\":\"true\"}}").getAsJsonObject()));
    }
}
