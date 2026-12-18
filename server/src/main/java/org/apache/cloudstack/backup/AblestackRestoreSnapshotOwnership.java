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

package org.apache.cloudstack.backup;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.cloud.storage.Volume;
import com.cloud.vm.VirtualMachine;
import org.apache.cloudstack.backup.dao.BackupDao;
import org.apache.cloudstack.backup.dao.BackupOfferingDao;
import org.apache.commons.lang3.StringUtils;

/** Bind allowed native checkpoints to recorded backup ownership, never to a name prefix. */
public final class AblestackRestoreSnapshotOwnership {
    private AblestackRestoreSnapshotOwnership() { }

    public static Map<String, List<String>> collect(VirtualMachine vm, List<? extends Volume> volumes, List<String> paths,
            BackupDao backups, BackupOfferingDao offerings) {
        Map<String, Set<String>> checkpoints = new LinkedHashMap<>();
        for (Backup candidate : backups.listByVmId(null, vm.getId())) {
            BackupOffering offering = offerings.findByIdIncludingRemoved(candidate.getBackupOfferingId());
            String prefix = offering == null ? null : detailPrefix(offering.getProvider());
            if (prefix == null) continue;
            BackupVO tracked = backups.findById(candidate.getId());
            if (tracked == null) continue;
            backups.loadDetails(tracked);
            if ("RBD_DIFF".equals(tracked.getDetail(prefix + "backup.engine")) && tracked.getBackedUpVolumes() != null) {
                for (Backup.VolumeInfo volume : tracked.getBackedUpVolumes()) {
                    Set<String> owned = checkpoints.computeIfAbsent(volume.getUuid(), key -> new LinkedHashSet<>());
                    add(owned, tracked.getDetail(prefix + "checkpoint.name"));
                    add(owned, tracked.getDetail(prefix + "parent.checkpoint.name"));
                }
            }
            String json = tracked.getDetail(ThirdPartyBackupManifest.DETAIL_KEY);
            if (StringUtils.isBlank(json)) continue;
            ThirdPartyBackupManifest manifest = ThirdPartyBackupManifest.fromJson(json);
            if (!tracked.getUuid().equals(manifest.getBackupUuid()) || !offering.getProvider().equals(manifest.getProvider())) continue;
            for (ThirdPartyBackupManifest.Volume volume : manifest.getVolumes()) {
                if (!"RBD_DIFF".equals(volume.engine)) continue;
                Set<String> owned = checkpoints.computeIfAbsent(volume.uuid, key -> new LinkedHashSet<>());
                for (ThirdPartyBackupManifest.Artifact artifact : volume.chain) {
                    add(owned, artifact.checkpointName);
                    add(owned, artifact.parentCheckpointName);
                }
            }
        }
        Map<String, List<String>> result = new LinkedHashMap<>();
        for (int i = 0; i < volumes.size(); i++) {
            result.put(paths.get(i), new ArrayList<>(checkpoints.getOrDefault(volumes.get(i).getUuid(), Collections.emptySet())));
        }
        return result;
    }

    private static void add(Set<String> values, String value) { if (StringUtils.isNotBlank(value)) values.add(value); }
    private static String detailPrefix(String provider) {
        if (BackupProviderNameUtils.isNasFamily(provider)) return "nas.";
        if (BackupProviderNameUtils.isCommvaultFamily(provider)) return "commvault.";
        if (BackupProviderNameUtils.isNetBackupFamily(provider)) return "netbackup.";
        if (BackupProviderNameUtils.isVeeamFamily(provider)) return "ablestack.veeam.";
        return null;
    }
}
