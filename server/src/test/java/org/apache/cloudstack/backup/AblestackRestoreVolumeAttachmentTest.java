// Licensed to the Apache Software Foundation (ASF) under one
// or more contributor license agreements. See the NOTICE file
// distributed with this work for additional information
// regarding copyright ownership. The ASF licenses this file
// to you under the Apache License, Version 2.0 (the
// "License"); you may not use this file except in compliance
// with the License. You may obtain a copy of the License at
//
// http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing,
// software distributed under the License is distributed on an
// "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
// KIND, either express or implied. See the License for the
// specific language governing permissions and limitations
// under the License.
package org.apache.cloudstack.backup;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import com.cloud.offering.DiskOffering;
import com.cloud.serializer.GsonHelper;
import com.cloud.storage.Storage;
import com.cloud.storage.Volume;
import com.cloud.storage.VolumeVO;
import com.cloud.vm.VirtualMachine;
import com.cloud.vm.VmDetailConstants;
import com.cloud.vm.dao.VMInstanceDetailsDao;
import com.google.gson.Gson;
import org.apache.cloudstack.storage.to.PrimaryDataStoreTO;
import org.apache.cloudstack.storage.to.VolumeObjectTO;
import org.junit.Test;

public class AblestackRestoreVolumeAttachmentTest {
    private static final List<Class<? extends AblestackRestoreBackupCommand>> TYPES = List.of(AblestackNasRestoreBackupCommand.class,
            AblestackCommvaultRestoreBackupCommand.class, AblestackNetBackupRestoreBackupCommand.class, AblestackVeeamRestoreBackupCommand.class);

    @Test public void everyProviderRetainsDataControllerSlotOfferingAndAllocationAcrossBothTransports() {
        VirtualMachine vm = mock(VirtualMachine.class);
        when(vm.getId()).thenReturn(4L); when(vm.getInstanceName()).thenReturn("target-vm");
        when(vm.getState()).thenReturn(VirtualMachine.State.Running);
        VolumeVO volume = mock(VolumeVO.class);
        when(volume.getUuid()).thenReturn("data-id"); when(volume.getPath()).thenReturn("data-id");
        when(volume.getDeviceId()).thenReturn(2L); when(volume.getFormat()).thenReturn(Storage.ImageFormat.RAW);
        when(volume.getProvisioningType()).thenReturn(Storage.ProvisioningType.THIN);
        when(volume.getSize()).thenReturn(1073741824L);
        DiskOffering offering = mock(DiskOffering.class);
        when(offering.getCacheMode()).thenReturn(DiskOffering.DiskCacheMode.NONE);
        when(offering.getBytesReadRate()).thenReturn(1048576L); when(offering.getIopsWriteRate()).thenReturn(200L);
        VMInstanceDetailsDao details = mock(VMInstanceDetailsDao.class);
        Map<String, String> controllers = Map.of(VmDetailConstants.ROOT_DISK_CONTROLLER, "virtio", VmDetailConstants.DATA_DISK_CONTROLLER, "scsi");
        when(details.listDetailsKeyPairs(4L, List.of(VmDetailConstants.ROOT_DISK_CONTROLLER, VmDetailConstants.DATA_DISK_CONTROLLER))).thenReturn(controllers);
        PrimaryDataStoreTO store = new PrimaryDataStoreTO(mock(org.apache.cloudstack.engine.subsystem.api.storage.PrimaryDataStore.class));
        store.setUuid("pool-id"); store.setPoolType(Storage.StoragePoolType.RBD); store.setPath("rbd");
        BackupVolumeAllocation policy = new BackupVolumeAllocation();
        policy.volumeUuid = "data-id"; policy.intent = Map.of("policy", "off", "format", "raw");
        for (var type : TYPES) {
            AblestackRestoreBackupCommand command = new Gson().fromJson("{}", type);
            org.springframework.test.util.ReflectionTestUtils.setField(command, "restorePlan", AblestackBackupFrameworkUtils.createRestorePlan(true, false));
            command.setRestoreVolumeAllocation(Map.of("rbd/data-id", policy));
            AblestackRestoreVolumeAttachment.configure(command, vm, volume, store, offering, details);
            command = GsonHelper.getGson().fromJson(GsonHelper.getGson().toJson(command), type);
            command = GsonHelper.getGson().fromJson(GsonHelper.getGson().toJson(command), type);
            var attach = command.getAttachVolumeCommand();
            assertEquals(type.getSimpleName(), controllers, attach.getControllerInfo());
            assertEquals(Long.valueOf(2), command.getAttachDeviceId()); assertEquals(Long.valueOf(2), attach.getDisk().getDiskSeq());
            assertEquals(Volume.Type.DATADISK, attach.getDisk().getType());
            VolumeObjectTO restored = (VolumeObjectTO)attach.getDisk().getData();
            assertEquals(Volume.Type.DATADISK, restored.getVolumeType()); assertEquals("data-id", restored.getUuid());
            assertEquals(DiskOffering.DiskCacheMode.NONE, restored.getCacheMode());
            assertEquals(Long.valueOf(1048576), restored.getBytesReadRate()); assertEquals(Long.valueOf(200), restored.getIopsWriteRate());
            assertEquals(policy.intent, restored.getAllocation()); assertEquals("pool-id", restored.getDataStore().getUuid());
            when(vm.getState()).thenReturn(VirtualMachine.State.Stopped);
            command.setAttachVolumeCommand(null);
            AblestackRestoreVolumeAttachment.configure(command, vm, volume, store, offering, details);
            assertEquals(Long.valueOf(2), command.getAttachDeviceId()); assertNull(command.getAttachVolumeCommand());
            when(vm.getState()).thenReturn(VirtualMachine.State.Running);
        }
    }

    @Test public void retriesNeverReuseTheDeterministicLegacyJobId() {
        for (String provider : List.of("ablestack-nas", "ablestack-commvault", "ablestack-netbackup", "ablestack-veeam")) {
            String legacy = AblestackBackupFrameworkUtils.createRestoreJobId(provider, "point", "vm", null);
            String first = AblestackBackupFrameworkUtils.createRestoreAttemptJobId(provider, "point", "vm", null);
            String second = AblestackBackupFrameworkUtils.createRestoreAttemptJobId(provider, "point", "vm", null);
            assertNotEquals(first, second); assertNotEquals(legacy, first);
            assertTrue(first.startsWith(legacy + "-")); assertTrue(first.matches("[A-Za-z0-9_.-]+"));
        }
    }
}
