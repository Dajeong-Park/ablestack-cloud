// Licensed to the Apache Software Foundation (ASF) under one
// or more contributor license agreements. See the NOTICE file
// distributed with this work for additional information
// regarding copyright ownership. The ASF licenses this file
// to you under the Apache License, Version 2.0 (the
// "License"); you may not use this file except in compliance
// with the License. You may obtain a copy of the License at
//
//   http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing,
// software distributed under the License is distributed on an
// "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
// KIND, either express or implied. See the License for the
// specific language governing permissions and limitations
// under the License.

package org.apache.cloudstack.backup;

import java.util.List;

import com.cloud.storage.Volume;
import com.google.gson.Gson;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ThirdPartyBackupManifestRetentionSerializationTest {
    private final Gson gson = new Gson();

    private ThirdPartyBackupRestore.Plan plan(String provider) {
        ThirdPartyBackupRestore.Plan plan = new ThirdPartyBackupRestore.Plan();
        plan.jobId = "restore-1";
        plan.manifest = ThirdPartyBackupManifest.create(provider, "backup-1", "vm-1", "point", "FULL", "host-1",
                "/staging/" + provider + "/vm-1/point", "QCOW2",
                List.of(new Backup.VolumeInfo("volume-1", "root.qcow2", Volume.Type.ROOT, 1024L, 0L,
                        null, null, null)), null, null);
        return plan;
    }

    @Test
    public void newNonVeeamRestorePlansDoNotSendRetentionDays() {
        for (String provider : List.of("ablestack-commvault", "ablestack-netbackup")) {
            String json = gson.toJson(plan(provider));
            assertFalse(json.contains("retentionDays"));
            assertEquals(gson.fromJson(json, com.google.gson.JsonElement.class),
                    gson.toJsonTree(gson.fromJson(json, ThirdPartyBackupRestore.Plan.class)));
        }
    }

    @Test
    public void veeamRestorePlanKeepsVerifiedRetentionDays() {
        ThirdPartyBackupRestore.Plan plan = plan("ablestack-veeam");
        plan.manifest.getOwnedArtifacts().forEach(artifact -> artifact.retentionDays = 7);
        assertTrue(gson.toJson(plan).contains("\"retentionDays\":7"));
    }

    @Test
    public void legacyNonVeeamRestoreAcknowledgementsRetainTheirOriginalShape() {
        ThirdPartyBackupRestore.Plan oldPlan = plan("ablestack-netbackup");
        String absentField = gson.toJson(oldPlan);
        assertFalse(gson.toJson(gson.fromJson(absentField, ThirdPartyBackupRestore.Plan.class)).contains("retentionDays"));

        oldPlan.manifest.getOwnedArtifacts().forEach(artifact -> artifact.retentionDays = 0);
        String explicitZero = gson.toJson(oldPlan);
        assertEquals(gson.fromJson(explicitZero, com.google.gson.JsonElement.class),
                gson.toJsonTree(gson.fromJson(explicitZero, ThirdPartyBackupRestore.Plan.class)));
    }

    @Test
    public void legacyNonVeeamManifestDoesNotResendDefaultRetentionDays() {
        for (String provider : List.of("ablestack-commvault", "ablestack-netbackup")) {
            ThirdPartyBackupManifest manifest = plan(provider).manifest;
            manifest.getOwnedArtifacts().forEach(artifact -> artifact.retentionDays = 0);
            String json = manifest.toJson();
            assertFalse(json.contains("retentionDays"));
            assertEquals(Integer.valueOf(0), manifest.getOwnedArtifacts().get(0).retentionDays);
        }
    }
}
