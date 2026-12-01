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

import com.cloud.agent.api.Answer;
import com.cloud.agent.api.CopyRemoteVolumeAnswer;
import com.cloud.agent.api.CopyRemoteVolumeCommand;
import com.cloud.agent.api.to.StorageFilerTO;
import com.cloud.hypervisor.kvm.resource.LibvirtComputingResource;
import com.cloud.hypervisor.kvm.storage.KVMPhysicalDisk;
import com.cloud.hypervisor.kvm.storage.KVMStoragePool;
import com.cloud.hypervisor.kvm.storage.KVMStoragePoolManager;
import com.cloud.storage.Storage;
import org.apache.cloudstack.storage.volume.VolumeOnStorageTO;
import org.apache.cloudstack.utils.qemu.QemuImg;
import org.apache.cloudstack.utils.qemu.QemuImgException;
import org.apache.cloudstack.utils.qemu.QemuImgFile;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class LibvirtCopyRemoteVolumeCommandWrapperTest {
    private static final String IMAGE = "c41e55f4-4aab-4c7a-99ed-6d9f3d95d27b";
    private static final String SOURCE = "/dev/rbd/source/volume";
    private static final String RBD_URI = "rbd:destination/" + IMAGE;
    private static final long CAPACITY = 1073741824L;

    private final LibvirtCopyRemoteVolumeCommandWrapper wrapper = new LibvirtCopyRemoteVolumeCommandWrapper();
    private final LibvirtComputingResource resource = mock(LibvirtComputingResource.class);
    private final KVMStoragePool pool = mock(KVMStoragePool.class);
    private final CopyRemoteVolumeCommand command = mock(CopyRemoteVolumeCommand.class);
    private Path staging;

    @Before
    public void setUp() {
        KVMStoragePoolManager poolManager = mock(KVMStoragePoolManager.class);
        StorageFilerTO storage = mock(StorageFilerTO.class);
        when(resource.getStoragePoolMgr()).thenReturn(poolManager);
        when(poolManager.getStoragePool(Storage.StoragePoolType.RBD, "pool-uuid")).thenReturn(pool);
        when(pool.getType()).thenReturn(Storage.StoragePoolType.RBD);
        when(pool.getSourceDir()).thenReturn("destination");
        when(storage.getType()).thenReturn(Storage.StoragePoolType.RBD);
        when(storage.getUuid()).thenReturn("pool-uuid");
        when(command.getStorageFilerTO()).thenReturn(storage);
        when(command.getRemoteIp()).thenReturn("source.test");
        when(command.getUsername()).thenReturn("operator");
        when(command.getPassword()).thenReturn("password");
        when(command.getSrcFile()).thenReturn(SOURCE);
        when(command.getTmpPath()).thenReturn("/tmp");
        when(command.getWait()).thenReturn(120);
        when(command.getSourceSshPort()).thenReturn(22);
        when(resource.copyVolume(eq("source.test"), eq("operator"), eq("password"), anyString(),
                eq(SOURCE), eq("/tmp"), eq(120), eq(22), isNull())).thenAnswer(invocation -> {
                    String localDirectory = invocation.getArgument(3);
                    staging = Path.of(localDirectory);
                    Files.createFile(staging.resolve(IMAGE));
                    return IMAGE;
                });
    }

    @Test
    public void copiesStagedDiskIntoRawRbdAndReturnsRegisteredVolume() throws Exception {
        KVMPhysicalDisk disk = new KVMPhysicalDisk("destination/" + IMAGE, IMAGE, pool);
        disk.setVirtualSize(CAPACITY);
        disk.setFormat(QemuImg.PhysicalDiskFormat.RAW);
        when(pool.getPhysicalDisk(IMAGE)).thenReturn(disk);

        try (MockedStatic<KVMPhysicalDisk> disks = mockStatic(KVMPhysicalDisk.class);
             MockedConstruction<QemuImg> images = mockConstruction(QemuImg.class, (image, context) ->
                     when(image.info(any(QemuImgFile.class))).thenReturn(Map.of(QemuImg.VIRTUAL_SIZE, Long.toString(CAPACITY))))) {
            disks.when(() -> KVMPhysicalDisk.RBDStringBuilder(pool, "destination/" + IMAGE)).thenReturn(RBD_URI);
            Answer result = wrapper.execute(command, resource);

            assertTrue(result.getDetails(), result.getResult());
            CopyRemoteVolumeAnswer answer = (CopyRemoteVolumeAnswer) result;
            assertEquals(IMAGE, answer.getFilename());
            assertEquals(CAPACITY, answer.getSize());
            assertEquals("raw", answer.getVolumeDetails().get(VolumeOnStorageTO.Detail.FILE_FORMAT));
            verify(pool).createPhysicalDisk(IMAGE, QemuImg.PhysicalDiskFormat.RAW, Storage.ProvisioningType.THIN, CAPACITY, null);
            verify(pool, never()).getLocalPath();
            verify(pool, never()).deletePhysicalDisk(IMAGE, Storage.ImageFormat.RAW);
            QemuImg image = images.constructed().get(0);
            verify(image).setSkipTargetVolumeCreation(true);
            ArgumentCaptor<QemuImgFile> arguments = ArgumentCaptor.forClass(QemuImgFile.class);
            verify(image).convert(arguments.capture(), arguments.capture(), eq(true));
            assertEquals(staging.resolve(IMAGE).toString(), arguments.getAllValues().get(0).getFileName());
            assertEquals(RBD_URI, arguments.getAllValues().get(1).getFileName());
            assertFalse(Files.exists(staging));
        }
    }

    @Test
    public void removesStagingAndNewRbdImageOnConversionFailure() {
        when(pool.deletePhysicalDisk(IMAGE, Storage.ImageFormat.RAW)).thenReturn(true);
        try (MockedStatic<KVMPhysicalDisk> disks = mockStatic(KVMPhysicalDisk.class);
             MockedConstruction<QemuImg> images = mockConstruction(QemuImg.class, (image, context) -> {
                 when(image.info(any(QemuImgFile.class))).thenReturn(Map.of(QemuImg.VIRTUAL_SIZE, Long.toString(CAPACITY)));
                 doThrow(new QemuImgException("copy failed")).when(image).convert(any(QemuImgFile.class), any(QemuImgFile.class), eq(true));
             })) {
            disks.when(() -> KVMPhysicalDisk.RBDStringBuilder(pool, "destination/" + IMAGE)).thenReturn(RBD_URI);
            Answer answer = wrapper.execute(command, resource);

            assertFalse(answer.getResult());
            verify(pool).deletePhysicalDisk(IMAGE, Storage.ImageFormat.RAW);
            verify(pool, never()).getPhysicalDisk(IMAGE);
            assertFalse(Files.exists(staging));
        }
    }
}
