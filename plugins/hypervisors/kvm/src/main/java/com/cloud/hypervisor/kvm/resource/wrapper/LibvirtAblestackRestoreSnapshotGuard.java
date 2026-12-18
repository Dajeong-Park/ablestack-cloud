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

import java.util.Collections;
import java.util.List;
import com.cloud.hypervisor.kvm.storage.KVMStoragePool;
import com.cloud.hypervisor.kvm.storage.KVMStoragePoolManager;
import com.cloud.storage.Storage;
import com.cloud.utils.exception.CloudRuntimeException;
import org.apache.cloudstack.backup.AblestackRestoreBackupCommand;
import org.apache.cloudstack.storage.to.PrimaryDataStoreTO;

/** Retain the same ownership check before copying and immediately before the atomic VM switch. */
final class LibvirtAblestackRestoreSnapshotGuard implements AutoCloseable {
    private static final ThreadLocal<LibvirtAblestackRestoreSnapshotGuard> CURRENT = new ThreadLocal<>();
    private final AblestackRestoreBackupCommand command;
    private final KVMStoragePoolManager manager;
    private final LibvirtAblestackRestoreSnapshotGuard previous;

    private LibvirtAblestackRestoreSnapshotGuard(AblestackRestoreBackupCommand command, KVMStoragePoolManager manager) {
        this.command = command;
        this.manager = manager;
        previous = CURRENT.get();
        // The detached worker must record a native snapshot failure in its durable result.
        // Rejecting dispatch here would lose that reason behind a generic acceptance error.
        if (command.isWaitForCompletion()) validate();
        CURRENT.set(this);
    }

    static LibvirtAblestackRestoreSnapshotGuard begin(AblestackRestoreBackupCommand command, KVMStoragePoolManager manager) {
        return new LibvirtAblestackRestoreSnapshotGuard(command, manager);
    }

    static void recheck() {
        LibvirtAblestackRestoreSnapshotGuard current = CURRENT.get();
        if (current != null) current.validate();
    }

    private void validate() {
        if (command.isVmExists() == null) return; // Single DATA restores create a new image.
        List<PrimaryDataStoreTO> targets = command.getRestoreVolumePools();
        if (targets == null) return; // Invalid plans are rejected by their normal restore validator.
        for (int i = 0; i < targets.size(); i++) {
            PrimaryDataStoreTO target = targets.get(i);
            if (target.getPoolType() != Storage.StoragePoolType.RBD) continue;
            KVMStoragePool pool = manager.getStoragePool(target.getPoolType(), target.getUuid());
            if (pool == null) throw new CloudRuntimeException("RBD restore pool is unavailable");
            String path = command.getRestoreVolumePaths().get(i);
            String prefix = pool.getSourceDir() + "/";
            String image = path.startsWith(prefix) ? path.substring(prefix.length()) : path;
            List<String> owned = command.getOwnedRbdSnapshots() == null ? Collections.emptyList()
                    : command.getOwnedRbdSnapshots().getOrDefault(path, Collections.emptyList());
            LibvirtAblestackRbdRestoreHelper.checkSnapshotOwnership(pool, image, owned, command.getTimeout());
        }
    }

    @Override public void close() {
        if (previous == null) CURRENT.remove();
        else CURRENT.set(previous);
    }
}
