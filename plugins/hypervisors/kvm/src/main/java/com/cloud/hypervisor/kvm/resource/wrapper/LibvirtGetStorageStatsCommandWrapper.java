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

import java.io.IOException;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.cloud.agent.api.Answer;
import com.cloud.agent.api.PhysicalStorageCapacity;
import com.cloud.agent.api.GetStorageStatsAnswer;
import com.cloud.agent.api.GetStorageStatsCommand;
import com.cloud.hypervisor.kvm.resource.LibvirtComputingResource;
import com.cloud.hypervisor.kvm.storage.KVMStoragePool;
import com.cloud.hypervisor.kvm.storage.KVMStoragePoolManager;
import com.cloud.hypervisor.kvm.storage.RbdVolumeAllocation;
import com.cloud.storage.Storage.StoragePoolType;
import com.cloud.resource.CommandWrapper;
import com.cloud.resource.ResourceWrapper;
import com.cloud.utils.exception.CloudRuntimeException;

@ResourceWrapper(handles =  GetStorageStatsCommand.class)
public final class LibvirtGetStorageStatsCommandWrapper extends CommandWrapper<GetStorageStatsCommand, Answer, LibvirtComputingResource> {

    private static final Logger LOGGER = LogManager.getLogger(LibvirtGetStorageStatsCommandWrapper.class);

    @Override
    public Answer execute(final GetStorageStatsCommand command, final LibvirtComputingResource libvirtComputingResource) {
        try {
            final KVMStoragePoolManager storagePoolMgr = libvirtComputingResource.getStoragePoolMgr();
            final KVMStoragePool sp = storagePoolMgr.getStoragePool(command.getPooltype(), command.getStorageId(), true, true);
            if (sp == null) {
                return new GetStorageStatsAnswer(command, "no storage pool to get statistics from");
            }
            GetStorageStatsAnswer answer = new GetStorageStatsAnswer(command, sp.getCapacity(), sp.getUsed(),
                    sp.getCapacityIops(), sp.getUsedIops());
            try {
                if (sp.getType() == StoragePoolType.RBD) {
                    answer.setPhysicalCapacity(new RbdVolumeAllocation().readAdmissionCapacity(sp));
                } else if (sp.getType() == StoragePoolType.Filesystem || sp.getType() == StoragePoolType.SharedMountPoint) {
                    Path path = Path.of(sp.getLocalPath());
                    FileStore store = Files.getFileStore(path);
                    if (sp.getType() == StoragePoolType.Filesystem || "gfs2".equals(store.type())) {
                        long total = store.getTotalSpace();
                        long used = total - store.getUnallocatedSpace();
                        answer.setPhysicalCapacity(new PhysicalStorageCapacity(PhysicalStorageCapacity.Source.FILESYSTEM,
                                sp.getUuid(), total, used, Math.min(store.getUsableSpace(), total - used), null, null, !store.isReadOnly()));
                    }
                }
            } catch (IOException | RuntimeException e) {
                // A measurement failure must not be presented as an empty pool or change the legacy stats response.
                LOGGER.debug("Physical capacity sample unavailable for primary pool {}", sp.getUuid());
                answer.setPhysicalCapacity(null);
            }
            return answer;
        } catch (final CloudRuntimeException e) {
            return new GetStorageStatsAnswer(command, e.toString());
        }
    }
}
