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
package com.cloud.hypervisor.kvm.resource.wrapper;

import java.util.Objects;
import com.cloud.agent.api.Answer;
import com.cloud.hypervisor.kvm.resource.LibvirtComputingResource;
import com.cloud.hypervisor.kvm.storage.KVMStorageProcessor;
import com.cloud.storage.Volume;
import com.cloud.utils.exception.CloudRuntimeException;
import com.cloud.vm.VirtualMachine;
import org.apache.cloudstack.backup.AblestackBackupFrameworkUtils;
import org.apache.cloudstack.backup.AblestackRestoreBackupCommand;
import org.apache.cloudstack.backup.BackupRestoreStage;
import org.apache.cloudstack.storage.to.PrimaryDataStoreTO;
import org.apache.cloudstack.storage.to.VolumeObjectTO;

/** Validate before copying, then use the Agent's standard attachment implementation. */
final class LibvirtAblestackRestoreVolumeAttachment {
    private LibvirtAblestackRestoreVolumeAttachment() { }

    static boolean required(AblestackRestoreBackupCommand command) {
        return command.isVmExists() == null && VirtualMachine.State.Running.equals(command.getVmState())
                && AblestackBackupFrameworkUtils.hasRestoreStage(command.getRestorePlan(), BackupRestoreStage.ATTACH_VOLUME);
    }

    static void validate(AblestackRestoreBackupCommand command) {
        if (!required(command)) { return; }
        var attach = command.getAttachVolumeCommand();
        if (attach == null || !Objects.equals(attach.getVmName(), command.getVmName()) || attach.getDisk() == null
                || command.getAttachDeviceId() == null || command.getAttachDeviceId() < 1 || command.getAttachDeviceId() == 3
                || !Objects.equals(attach.getDisk().getDiskSeq(), command.getAttachDeviceId())
                || attach.getDisk().getType() != Volume.Type.DATADISK || !(attach.getDisk().getData() instanceof VolumeObjectTO)
                || command.getRestoreVolumePools() == null || command.getRestoreVolumePools().size() != 1
                || command.getRestoreVolumePaths() == null || command.getRestoreVolumePaths().size() != 1) {
            throw new CloudRuntimeException("BACKUP_VOLUME_ATTACH_PLAN_REQUIRED: Missing or inconsistent target DATA attachment plan");
        }
        VolumeObjectTO volume = (VolumeObjectTO)attach.getDisk().getData();
        PrimaryDataStoreTO pool = command.getRestoreVolumePools().get(0);
        String path = command.getRestoreVolumePaths().get(0);
        if (!(volume.getDataStore() instanceof PrimaryDataStoreTO) || pool == null || volume.getUuid() == null || path == null
                || !Objects.equals(volume.getDataStore().getUuid(), pool.getUuid())
                || !Objects.equals(volume.getPath(), volume.getUuid())
                || !(path.equals(volume.getUuid()) || path.endsWith("/" + volume.getUuid()))) {
            throw new CloudRuntimeException("BACKUP_VOLUME_ATTACH_PLAN_REQUIRED: Attachment volume or primary datastore differs from the restore plan");
        }
    }

    static void attachIfRequired(AblestackRestoreBackupCommand command, LibvirtComputingResource resource) {
        if (!required(command)) { return; }
        validate(command);
        LibvirtAblestackRestoreProgress.phase("ATTACH_VOLUME", "");
        Answer answer = new KVMStorageProcessor(resource.getStoragePoolMgr(), resource).attachVolume(command.getAttachVolumeCommand());
        if (answer == null || !answer.getResult()) {
            throw new CloudRuntimeException("Failed to attach restored DATA to VM " + command.getVmName() + ": "
                    + (answer == null ? "no attachment response" : answer.getDetails()));
        }
    }
}
