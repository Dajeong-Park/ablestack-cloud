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

package com.cloud.hypervisor.kvm.resource.wrapper;

import static org.junit.Assert.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;
import java.util.List;
import java.util.Map;
import com.cloud.hypervisor.kvm.storage.KVMStoragePool;
import com.cloud.hypervisor.kvm.storage.KVMStoragePoolManager;
import com.cloud.storage.Storage;
import com.cloud.utils.exception.CloudRuntimeException;
import com.google.gson.Gson;
import org.apache.cloudstack.backup.AblestackRestoreBackupCommand;
import org.apache.cloudstack.backup.AblestackNasRestoreBackupCommand;
import org.apache.cloudstack.backup.AblestackCommvaultRestoreBackupCommand;
import org.apache.cloudstack.backup.AblestackNetBackupRestoreBackupCommand;
import org.apache.cloudstack.backup.AblestackVeeamRestoreBackupCommand;
import org.apache.cloudstack.storage.to.PrimaryDataStoreTO;
import org.junit.Test;

public class LibvirtAblestackRestoreSnapshotGuardTest {
    private static final List<Class<? extends AblestackRestoreBackupCommand>> TYPES = List.of(AblestackNasRestoreBackupCommand.class,
            AblestackCommvaultRestoreBackupCommand.class, AblestackNetBackupRestoreBackupCommand.class, AblestackVeeamRestoreBackupCommand.class);
    private final KVMStoragePoolManager manager = mock(KVMStoragePoolManager.class);
    private final KVMStoragePool pool = mock(KVMStoragePool.class);

    private AblestackRestoreBackupCommand command(Class<? extends AblestackRestoreBackupCommand> type) {
        AblestackRestoreBackupCommand command = new Gson().fromJson("{vmExists:true}", type);
        PrimaryDataStoreTO store = new PrimaryDataStoreTO(mock(org.apache.cloudstack.engine.subsystem.api.storage.PrimaryDataStore.class));
        store.setPoolType(Storage.StoragePoolType.RBD); store.setUuid("pool");
        org.springframework.test.util.ReflectionTestUtils.setField(command, "restoreVolumePools", List.of(store));
        org.springframework.test.util.ReflectionTestUtils.setField(command, "restoreVolumePaths", List.of("rbd/original"));
        command.setTimeout(30); command.setWaitForCompletion(true);
        command.setOwnedRbdSnapshots(Map.of("rbd/original", List.of("owned-point")));
        when(manager.getStoragePool(Storage.StoragePoolType.RBD, "pool")).thenReturn(pool);
        when(pool.getSourceDir()).thenReturn("rbd");
        return command;
    }

    @Test public void everyProviderRechecksExactOwnershipAndReleasesItsScope() {
        for (var type : TYPES) {
            var command = command(type);
            try (var snapshots = mockStatic(LibvirtAblestackRbdRestoreHelper.class)) {
                try (var guard = LibvirtAblestackRestoreSnapshotGuard.begin(command, manager)) {
                    LibvirtAblestackRestoreSnapshotGuard.recheck();
                }
                LibvirtAblestackRestoreSnapshotGuard.recheck();
                snapshots.verify(() -> LibvirtAblestackRbdRestoreHelper.checkSnapshotOwnership(pool, "original", List.of("owned-point"), 30),
                        org.mockito.Mockito.times(2));
                snapshots.verifyNoMoreInteractions();
            }
        }
    }

    @Test public void unknownSnapshotIsRejectedBeforeOpeningAnyProviderScope() {
        for (var type : TYPES) {
            var command = command(type);
            try (var snapshots = mockStatic(LibvirtAblestackRbdRestoreHelper.class)) {
                snapshots.when(() -> LibvirtAblestackRbdRestoreHelper.checkSnapshotOwnership(pool, "original", List.of("owned-point"), 30))
                        .thenThrow(new CloudRuntimeException("BACKUP_VOLUME_SNAPSHOT_EXISTS"));
                assertThrows(CloudRuntimeException.class, () -> LibvirtAblestackRestoreSnapshotGuard.begin(command, manager));
                LibvirtAblestackRestoreSnapshotGuard.recheck();
                snapshots.verify(() -> LibvirtAblestackRbdRestoreHelper.checkSnapshotOwnership(pool, "original", List.of("owned-point"), 30));
                snapshots.verifyNoMoreInteractions();
            }
        }
    }

    @Test public void singleDataRestoreDoesNotInspectTheSourceImage() {
        for (var type : TYPES) {
            var command = command(type);
            org.springframework.test.util.ReflectionTestUtils.setField(command, "vmExists", null);
            try (var snapshots = mockStatic(LibvirtAblestackRbdRestoreHelper.class);
                    var guard = LibvirtAblestackRestoreSnapshotGuard.begin(command, manager)) {
                LibvirtAblestackRestoreSnapshotGuard.recheck(); snapshots.verifyNoInteractions();
            }
        }
    }

    @Test public void dispatchLeavesSnapshotValidationToTheRecordedWorker() {
        for (var type : TYPES) {
            var command = command(type);
            command.setWaitForCompletion(false);
            try (var snapshots = mockStatic(LibvirtAblestackRbdRestoreHelper.class);
                    var guard = LibvirtAblestackRestoreSnapshotGuard.begin(command, manager)) {
                snapshots.verifyNoInteractions();
            }
        }
    }
}
