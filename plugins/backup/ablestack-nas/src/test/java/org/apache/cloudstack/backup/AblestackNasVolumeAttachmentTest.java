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
package org.apache.cloudstack.backup;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import java.util.List;
import java.util.Map;
import org.apache.cloudstack.storage.to.PrimaryDataStoreTO;
import org.apache.cloudstack.storage.to.VolumeObjectTO;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import com.cloud.offering.DiskOffering;
import com.cloud.serializer.GsonHelper;
import com.cloud.storage.Storage;
import com.cloud.storage.Volume;
import com.cloud.storage.VolumeVO;
import com.cloud.vm.VMInstanceVO;
import com.cloud.vm.VmDetailConstants;
import com.cloud.vm.dao.VMInstanceDetailsDao;

@RunWith(MockitoJUnitRunner.class)
public class AblestackNasVolumeAttachmentTest {
    @InjectMocks private AblestackNasBackupProvider provider;
    @Mock private VMInstanceDetailsDao vmInstanceDetailsDao;

    @Test public void targetDataSettingsAndAllocationSurviveAgentAndDetachedJobSerialization() {
        VMInstanceVO vm = mock(VMInstanceVO.class);
        when(vm.getId()).thenReturn(9L); when(vm.getInstanceName()).thenReturn("target-vm");
        Map<String, String> controllers = Map.of(VmDetailConstants.ROOT_DISK_CONTROLLER, "virtio",
                VmDetailConstants.DATA_DISK_CONTROLLER, "sata");
        when(vmInstanceDetailsDao.listDetailsKeyPairs(9L, List.of(VmDetailConstants.ROOT_DISK_CONTROLLER,
                VmDetailConstants.DATA_DISK_CONTROLLER))).thenReturn(controllers);
        VolumeVO volume = mock(VolumeVO.class);
        when(volume.getUuid()).thenReturn("restored-volume"); when(volume.getPath()).thenReturn("restored-volume");
        when(volume.getName()).thenReturn("RestoredVol-data"); when(volume.getSize()).thenReturn(1073741824L);
        when(volume.getDeviceId()).thenReturn(2L); when(volume.getFormat()).thenReturn(Storage.ImageFormat.RAW);
        when(volume.getProvisioningType()).thenReturn(Storage.ProvisioningType.THIN);
        when(volume.getAccountId()).thenReturn(2L); when(volume.getPoolId()).thenReturn(7L);
        DiskOffering offering = mock(DiskOffering.class);
        when(offering.getCacheMode()).thenReturn(DiskOffering.DiskCacheMode.NONE);
        when(offering.getBytesReadRate()).thenReturn(1048576L); when(offering.getIopsWriteRate()).thenReturn(200L);
        PrimaryDataStoreTO pool = new PrimaryDataStoreTO(mock(org.apache.cloudstack.engine.subsystem.api.storage.PrimaryDataStore.class));
        pool.setUuid("pool"); pool.setPoolType(Storage.StoragePoolType.RBD); pool.setPath("rbd");
        BackupVolumeAllocation policy = new BackupVolumeAllocation();
        policy.volumeUuid = "restored-volume"; policy.intent = Map.of("policy", "off", "format", "raw");
        var attachment = provider.createRestoreVolumeAttachment(vm, volume, pool, offering, Map.of("rbd/restored-volume", policy));
        AblestackNasRestoreBackupCommand command = new AblestackNasRestoreBackupCommand();
        command.setAttachDeviceId(2L); command.setAttachVolumeCommand(attachment);
        // Both the normal Agent transport and the detached worker must retain DataTO/DataStoreTO concrete types.
        var gson = GsonHelper.getGson();
        command = gson.fromJson(gson.toJson(command), AblestackNasRestoreBackupCommand.class);
        command = gson.fromJson(gson.toJson(command), AblestackNasRestoreBackupCommand.class);
        attachment = command.getAttachVolumeCommand();
        assertEquals("target-vm", attachment.getVmName()); assertEquals(controllers, attachment.getControllerInfo());
        assertEquals(Long.valueOf(2), attachment.getDisk().getDiskSeq()); assertEquals(Volume.Type.DATADISK, attachment.getDisk().getType());
        VolumeObjectTO data = (VolumeObjectTO)attachment.getDisk().getData();
        assertEquals("restored-volume", data.getUuid()); assertEquals(data.getUuid(), data.getPath());
        assertEquals(Volume.Type.DATADISK, data.getVolumeType()); assertEquals(Storage.ImageFormat.RAW, data.getFormat());
        assertEquals(DiskOffering.DiskCacheMode.NONE, data.getCacheMode());
        assertEquals(Long.valueOf(1048576), data.getBytesReadRate()); assertEquals(Long.valueOf(200), data.getIopsWriteRate());
        assertEquals(policy.intent, data.getAllocation()); assertTrue(data.getDataStore() instanceof PrimaryDataStoreTO);
        assertSame(Storage.StoragePoolType.RBD, ((PrimaryDataStoreTO)data.getDataStore()).getPoolType());
        assertEquals("pool", data.getDataStore().getUuid());
    }
}
