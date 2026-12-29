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
package org.apache.cloudstack.backup;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.cloud.storage.Volume;
import com.google.gson.Gson;

final class BackupCancellationTestSupport {
    private BackupCancellationTestSupport() { }

    static Map<String, String> finalized(String provider, String uuid) {
        ThirdPartyBackupManifest manifest = ThirdPartyBackupManifest.create(provider, uuid, "vm", "point", "FULL", "host",
                "/stage/" + provider + "/vm/point", "QCOW2", List.of(new Backup.VolumeInfo("volume", "root.qcow2", Volume.Type.ROOT,
                        1073741824L, 0L, null, null, null)), null, null);
        manifest.getCurrentArtifacts().forEach(artifact -> { artifact.completed = true; artifact.jobId = "job-1"; artifact.externalId = "point-1"; });
        ThirdPartyBackupManifest.Artifact metadata = new ThirdPartyBackupManifest.Artifact();
        metadata.backupUuid = uuid;
        metadata.sourceHost = "host";
        metadata.path = "/stage/" + provider + "/vm/point";
        metadata.completed = true;
        metadata.jobId = "job-2";
        metadata.externalId = "point-2";
        manifest.setMetadata(metadata);
        manifest.setComplete(true);
        ThirdPartyBackupAdmission.Entry admission = new ThirdPartyBackupAdmission.Entry();
        admission.jobId = uuid;
        admission.operation = "BACKUP";
        admission.state = "RELEASED";
        Map<String, String> details = new HashMap<>();
        details.put(ThirdPartyBackupManifest.MODE_KEY, ThirdPartyBackupManifest.VOLUME_MODE);
        details.put(ThirdPartyBackupManifest.DETAIL_KEY, manifest.toJson());
        details.put(ThirdPartyBackupAdmission.BACKUP_KEY, new Gson().toJson(admission));
        for (String key : List.of(ThirdPartyBackupManifest.CLEANUP_STATE_KEY, ThirdPartyBackupManifest.JOB_CLEANUP_STATE_KEY,
                ThirdPartyBackupManifest.SOURCE_CLEANUP_STATE_KEY, ThirdPartyBackupManifest.FINALIZATION_STATE_KEY,
                ThirdPartyBackupRestore.CLEANUP_STATE_KEY)) { details.put(key, "COMPLETED"); }
        details.put(AblestackBackupFrameworkUtils.BACKUP_CANCEL_REQUESTED_DETAIL, "true");
        return details;
    }
}
