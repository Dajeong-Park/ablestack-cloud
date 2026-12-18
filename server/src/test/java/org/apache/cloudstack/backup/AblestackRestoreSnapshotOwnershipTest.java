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

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import com.cloud.storage.Volume;
import com.cloud.storage.VolumeVO;
import com.cloud.vm.VirtualMachine;
import org.apache.cloudstack.backup.dao.BackupDao;
import org.apache.cloudstack.backup.dao.BackupOfferingDao;
import org.junit.Test;

public class AblestackRestoreSnapshotOwnershipTest {
    private final BackupDao backups = mock(BackupDao.class);
    private final BackupOfferingDao offerings = mock(BackupOfferingDao.class);
    private final VirtualMachine vm = mock(VirtualMachine.class);
    private final VolumeVO target = mock(VolumeVO.class);

    private BackupVO point(String provider) {
        BackupVO point = new BackupVO();
        org.springframework.test.util.ReflectionTestUtils.setField(point, "id", 1L);
        org.springframework.test.util.ReflectionTestUtils.setField(point, "uuid", "backup-id");
        point.setBackupOfferingId(2L);
        point.setDetails(new HashMap<>());
        point.setBackedUpVolumes(new com.google.gson.Gson().toJson(List.of(
                new Backup.VolumeInfo("data-id", "disk.qcow2", Volume.Type.DATADISK, 1048576L, 1L, null, null, null))));
        BackupOfferingVO offering = mock(BackupOfferingVO.class);
        when(offering.getProvider()).thenReturn(provider);
        when(offerings.findByIdIncludingRemoved(2L)).thenReturn(offering);
        when(backups.listByVmId(null, vm.getId())).thenReturn(List.of(point));
        when(backups.findById(1L)).thenReturn(point);
        when(target.getUuid()).thenReturn("data-id");
        return point;
    }

    @Test public void recordedLegacyCheckpointsAreScopedToOriginalVolumeForEveryProvider() {
        Map<String, String> families = Map.of("ablestack-nas", "nas.", "ablestack-commvault", "commvault.",
                "ablestack-netbackup", "netbackup.", "ablestack-veeam", "ablestack.veeam.");
        for (var family : families.entrySet()) {
            BackupVO point = point(family.getKey());
            point.getDetails().put(family.getValue() + "backup.engine", "RBD_DIFF");
            point.getDetails().put(family.getValue() + "checkpoint.name", "owned-point");
            point.getDetails().put(family.getValue() + "parent.checkpoint.name", "owned-parent");
            assertEquals(List.of("owned-point", "owned-parent"), collect().get("rbd/data-id"));
            when(target.getUuid()).thenReturn("replacement-volume");
            assertEquals(List.of(), collect().get("rbd/data-id"));
        }
    }

    @Test public void manifestChainOwnershipRequiresMatchingBackupAndProvider() {
        for (String family : List.of("ablestack-commvault", "ablestack-netbackup", "ablestack-veeam")) {
            BackupVO point = point(family);
            ThirdPartyBackupManifest manifest = ThirdPartyBackupManifest.create(family, point.getUuid(), "vm", "owned-point", "FULL", "host",
                    "/stage/point", "RBD_DIFF", point.getBackedUpVolumes(), null, "owned-parent");
            point.getDetails().put(ThirdPartyBackupManifest.DETAIL_KEY, manifest.toJson());
            assertEquals(List.of("owned-point", "owned-parent"), collect().get("rbd/data-id"));
            org.springframework.test.util.ReflectionTestUtils.setField(point, "uuid", "different-backup");
            assertEquals(List.of(), collect().get("rbd/data-id"));
        }
    }

    private Map<String, List<String>> collect() {
        return AblestackRestoreSnapshotOwnership.collect(vm, List.of(target), List.of("rbd/data-id"), backups, offerings);
    }
}
