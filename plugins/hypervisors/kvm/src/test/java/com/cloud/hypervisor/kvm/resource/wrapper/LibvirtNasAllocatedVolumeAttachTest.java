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

import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import com.cloud.agent.api.Answer;
import com.cloud.agent.api.to.DiskTO;
import com.cloud.hypervisor.kvm.resource.LibvirtComputingResource;
import com.cloud.hypervisor.kvm.storage.KVMStoragePoolManager;
import com.cloud.hypervisor.kvm.storage.KVMStorageProcessor;
import com.cloud.storage.Storage;
import com.cloud.storage.Volume;
import com.cloud.utils.exception.CloudRuntimeException;
import com.cloud.vm.VirtualMachine;
import org.apache.cloudstack.backup.AblestackBackupFrameworkUtils;
import org.apache.cloudstack.backup.AblestackNasRestoreBackupCommand;
import org.apache.cloudstack.backup.BackupVolumeAllocation;
import org.apache.cloudstack.storage.command.AttachCommand;
import org.apache.cloudstack.storage.to.PrimaryDataStoreTO;
import org.apache.cloudstack.storage.to.VolumeObjectTO;
import org.junit.Before;
import org.junit.Test;

public class LibvirtNasAllocatedVolumeAttachTest {
    private AblestackNasRestoreBackupCommand command;
    private LibvirtAblestackNasRestoreBackupCommandWrapper wrapper;
    private KVMStoragePoolManager manager;
    private LibvirtComputingResource resource;
    private AtomicBoolean prepared;

    @Before public void setup() {
        command = new AblestackNasRestoreBackupCommand() { };
        command.setVmName("i-2-test-VM"); command.setVmState(VirtualMachine.State.Running); command.setBackupPath("point");
        command.setAttachDeviceId(1L);
        command.setRestoreVolumePaths(List.of("/pool/new-volume")); command.setBackupFiles(List.of("data.raw"));
        command.setRestoreVolumeAllocation(Map.of("/pool/new-volume", new BackupVolumeAllocation()));
        command.setRestorePlan(AblestackBackupFrameworkUtils.createRestorePlan(true, true));
        PrimaryDataStoreTO pool = mock(PrimaryDataStoreTO.class);
        when(pool.getPoolType()).thenReturn(Storage.StoragePoolType.SharedMountPoint);
        when(pool.getUuid()).thenReturn("pool-id");
        command.setRestoreVolumePools(List.of(pool));
        VolumeObjectTO volume = new VolumeObjectTO();
        volume.setUuid("new-volume"); volume.setPath("new-volume"); volume.setDataStore(pool);
        command.setAttachVolumeCommand(new AttachCommand(new DiskTO(volume, 1L, null, Volume.Type.DATADISK), command.getVmName()));
        manager = mock(KVMStoragePoolManager.class);
        resource = mock(LibvirtComputingResource.class);
        when(resource.getStoragePoolMgr()).thenReturn(manager);
        wrapper = spy(new LibvirtAblestackNasRestoreBackupCommandWrapper());
        prepared = new AtomicBoolean();
        doAnswer(call -> { prepared.set(true); return null; }).when(wrapper).restoreVmVolumes(command.getVmName(),
                command.getRestoreVolumePaths(), "point", command.getBackupFiles(), null, null, "/backup", 30, manager, List.of(pool));
    }

    private void restore() { wrapper.restoreSingleVolume(command, "/pool/new-volume", "/backup", 30, manager, resource); }

    @Test public void allocatedDataUsesStandardAttachmentOnlyAfterCopy() {
        try (var processors = mockConstruction(KVMStorageProcessor.class, (processor, context) -> {
            org.junit.Assert.assertSame(manager, context.arguments().get(0));
            when(processor.attachVolume(command.getAttachVolumeCommand())).thenAnswer(call -> {
                assertTrue("Attach must follow allocation verification and promotion", prepared.get());
                return new Answer(command.getAttachVolumeCommand(), true, null);
            });
        })) {
            restore();
            verify(processors.constructed().get(0)).attachVolume(command.getAttachVolumeCommand());
        }
    }

    @Test public void stoppedGuestUsesOnlyTheManagementAttachment() {
        command.setVmState(VirtualMachine.State.Stopped);
        command.setAttachVolumeCommand(null);
        try (var processors = mockConstruction(KVMStorageProcessor.class)) {
            restore(); assertTrue(prepared.get()); assertTrue(processors.constructed().isEmpty());
        }
    }

    @Test public void failedLiveAttachmentCannotBeReportedAsCompleted() {
        try (var processors = mockConstruction(KVMStorageProcessor.class, (processor, context) ->
                when(processor.attachVolume(command.getAttachVolumeCommand())).thenReturn(new Answer(command, false, "attach rejected")))) {
            assertTrue(assertThrows(CloudRuntimeException.class, this::restore).getMessage().contains("attach rejected"));
            assertTrue(prepared.get());
        }
    }

    @Test public void missingAttachmentPlanFailsBeforePrimaryCopy() {
        command.setAttachVolumeCommand(null);
        assertThrows(CloudRuntimeException.class, this::restore);
        org.junit.Assert.assertFalse(prepared.get());
    }

    @Test public void differentSlotFailsBeforePrimaryCopy() {
        command.setAttachDeviceId(2L);
        assertThrows(CloudRuntimeException.class, this::restore);
        org.junit.Assert.assertFalse(prepared.get());
    }

    @Test public void differentVolumeFailsBeforePrimaryCopy() {
        ((VolumeObjectTO)command.getAttachVolumeCommand().getDisk().getData()).setPath("other-volume");
        assertThrows(CloudRuntimeException.class, this::restore);
        org.junit.Assert.assertFalse(prepared.get());
    }
}
