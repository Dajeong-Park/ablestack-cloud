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
import java.util.Map;
import com.cloud.offering.DiskOffering;
import com.cloud.storage.Volume;
import com.cloud.storage.VolumeVO;
import com.cloud.vm.VirtualMachine;
import com.cloud.vm.VmDetailConstants;
import com.cloud.vm.dao.VMInstanceDetailsDao;
import org.apache.cloudstack.storage.command.AttachCommand;
import org.apache.cloudstack.storage.to.PrimaryDataStoreTO;

/** The same DATA attachment contract for NAS and all external backup providers. */
public final class AblestackRestoreVolumeAttachment {
    private AblestackRestoreVolumeAttachment() { }

    public static void configure(AblestackRestoreBackupCommand command, VirtualMachine vm, VolumeVO volume,
            PrimaryDataStoreTO store, DiskOffering offering, VMInstanceDetailsDao details) {
        command.setAttachDeviceId(volume.getDeviceId());
        if (!AblestackBackupFrameworkUtils.hasRestoreStage(command.getRestorePlan(), BackupRestoreStage.ATTACH_VOLUME)
                || !AblestackBackupFrameworkUtils.requiresRunningVmAttach(vm.getState())) { return; }
        Map<String, String> controllers = details == null ? vm.getDetails() : details.listDetailsKeyPairs(vm.getId(),
                List.of(VmDetailConstants.ROOT_DISK_CONTROLLER, VmDetailConstants.DATA_DISK_CONTROLLER));
        command.setAttachVolumeCommand(create(vm, volume, store, offering, command.getRestoreVolumeAllocation(), controllers));
    }

    public static AttachCommand create(VirtualMachine vm, VolumeVO volume, PrimaryDataStoreTO store,
            DiskOffering offering, Map<String, BackupVolumeAllocation> allocations, Map<String, String> controllers) {
        org.apache.cloudstack.storage.to.VolumeObjectTO data = new org.apache.cloudstack.storage.to.VolumeObjectTO();
        data.setUuid(volume.getUuid());
        data.setPath(volume.getPath());
        data.setName(volume.getName());
        data.setVolumeType(Volume.Type.DATADISK);
        data.setVmName(vm.getInstanceName());
        data.setDataStore(store);
        data.setSize(volume.getSize());
        data.setFormat(volume.getFormat());
        data.setProvisioningType(volume.getProvisioningType());
        data.setAccountId(volume.getAccountId());
        data.setPoolId(volume.getPoolId());
        data.setDeviceId(volume.getDeviceId());
        data.setCacheMode(offering.getCacheMode());
        data.setBytesReadRate(offering.getBytesReadRate());
        data.setBytesReadRateMax(offering.getBytesReadRateMax());
        data.setBytesReadRateMaxLength(offering.getBytesReadRateMaxLength());
        data.setBytesWriteRate(offering.getBytesWriteRate());
        data.setBytesWriteRateMax(offering.getBytesWriteRateMax());
        data.setBytesWriteRateMaxLength(offering.getBytesWriteRateMaxLength());
        data.setIopsReadRate(offering.getIopsReadRate());
        data.setIopsReadRateMax(offering.getIopsReadRateMax());
        data.setIopsReadRateMaxLength(offering.getIopsReadRateMaxLength());
        data.setIopsWriteRate(offering.getIopsWriteRate());
        data.setIopsWriteRateMax(offering.getIopsWriteRateMax());
        data.setIopsWriteRateMaxLength(offering.getIopsWriteRateMaxLength());
        if (allocations != null) {
            allocations.values().stream().filter(policy -> volume.getUuid().equals(policy.volumeUuid)).findFirst()
                    .ifPresent(policy -> data.setAllocation(policy.intent));
        }
        return new AttachCommand(new com.cloud.agent.api.to.DiskTO(data, volume.getDeviceId(), null,
                Volume.Type.DATADISK), vm.getInstanceName(), controllers);
    }
}
