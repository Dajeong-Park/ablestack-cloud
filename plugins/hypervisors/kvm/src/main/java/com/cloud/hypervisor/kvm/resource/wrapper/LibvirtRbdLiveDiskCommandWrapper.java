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
package com.cloud.hypervisor.kvm.resource.wrapper;

import java.util.Objects;

import org.apache.cloudstack.storage.to.PrimaryDataStoreTO;
import org.apache.cloudstack.storage.to.VolumeObjectTO;

import com.cloud.agent.api.Answer;
import com.cloud.agent.api.GetVolumeAllocationCapabilitiesAnswer;
import com.cloud.agent.api.GetVolumeAllocationCapabilitiesCommand;
import com.cloud.agent.api.RbdLiveDiskCommand;
import com.cloud.hypervisor.kvm.resource.LibvirtComputingResource;
import com.cloud.hypervisor.kvm.storage.KVMStoragePool;
import com.cloud.hypervisor.kvm.storage.RbdVolumeAllocation;
import com.cloud.resource.CommandWrapper;
import com.cloud.resource.ResourceWrapper;
import com.cloud.storage.Storage;

@ResourceWrapper(handles = RbdLiveDiskCommand.class)
public final class LibvirtRbdLiveDiskCommandWrapper extends CommandWrapper<RbdLiveDiskCommand, Answer, LibvirtComputingResource> {
    @Override
    public Answer execute(RbdLiveDiskCommand command, LibvirtComputingResource resource) {
        try {
            if (command.getAction() == RbdLiveDiskCommand.Action.Probe) {
                Answer response = new LibvirtGetVolumeAllocationCapabilitiesCommandWrapper().execute(
                        new GetVolumeAllocationCapabilitiesCommand(command.getPoolUuid(), "raw", "copy"), resource);
                boolean supported = response instanceof GetVolumeAllocationCapabilitiesAnswer && response.getResult() &&
                        ((GetVolumeAllocationCapabilitiesAnswer) response).getMethods().containsKey("off");
                String capability = command.isFormatConversion() ? "RBD_FORMAT_CONVERSION_READY" : "RAW_OFF_LIVE_DISK_READY";
                return new Answer(command, supported, supported ? capability : "LIVE_MIGRATION_RBD_CAPABILITY_UNAVAILABLE");
            }
            VolumeObjectTO volume = command.getVolume();
            if (volume == null || !(volume.getDataStore() instanceof PrimaryDataStoreTO) ||
                    volume.getFormat() != Storage.ImageFormat.RAW || volume.requiresEncryption() ||
                    volume.getEncryptFormat() != null || volume.getKvdoEnable()) {
                return new Answer(command, false, "LIVE_MIGRATION_RBD_DISK_UNSUPPORTED");
            }
            PrimaryDataStoreTO store = (PrimaryDataStoreTO) volume.getDataStore();
            KVMStoragePool pool = resource.getStoragePoolMgr().getStoragePoolByUuid(command.getPoolUuid());
            if (pool.getType() != Storage.StoragePoolType.RBD || !Objects.equals(command.getPoolUuid(), store.getUuid()) ||
                    !"ABLESTACK".equals(store.getProvider()) || !"/dev/rbd".equals(store.getKrbdPath())) {
                return new Answer(command, false, "LIVE_MIGRATION_RBD_POOL_UNSUPPORTED");
            }
            new RbdVolumeAllocation().updateMigrationMapping(volume, pool, command.getAction());
            return new Answer(command, true, "LIVE_MIGRATION_RBD_MAPPING_VERIFIED");
        } catch (Exception e) {
            logger.debug("Unable to verify or update live RBD disk mapping on pool {}", command.getPoolUuid());
            return new Answer(command, false, "LIVE_MIGRATION_RBD_MAPPING_UNVERIFIED");
        }
    }
}
