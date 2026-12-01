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
import com.cloud.resource.CommandWrapper;
import com.cloud.resource.ResourceWrapper;
import com.cloud.storage.Storage;
import com.cloud.utils.exception.CloudRuntimeException;
import org.apache.cloudstack.storage.volume.VolumeOnStorageTO;
import org.apache.cloudstack.utils.qemu.QemuImg;
import org.apache.cloudstack.utils.qemu.QemuImgException;
import org.apache.cloudstack.utils.qemu.QemuImgFile;
import org.apache.commons.collections.MapUtils;
import org.apache.commons.io.FileUtils;
import org.apache.commons.lang3.StringUtils;
import org.libvirt.LibvirtException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@ResourceWrapper(handles = CopyRemoteVolumeCommand.class)
public final class LibvirtCopyRemoteVolumeCommandWrapper extends CommandWrapper<CopyRemoteVolumeCommand, Answer, LibvirtComputingResource> {

    private static final List<Storage.StoragePoolType> STORAGE_POOL_TYPES_SUPPORTED = Arrays.asList(Storage.StoragePoolType.Filesystem, Storage.StoragePoolType.NetworkFilesystem, Storage.StoragePoolType.SharedMountPoint, Storage.StoragePoolType.RBD);

    @Override
    public Answer execute(final CopyRemoteVolumeCommand command, final LibvirtComputingResource libvirtComputingResource) {
        String srcIp = command.getRemoteIp();
        String username = command.getUsername();
        String password = command.getPassword();
        String srcFile = command.getSrcFile();
        StorageFilerTO storageFilerTO = command.getStorageFilerTO();
        String tmpPath = command.getTmpPath();
        KVMStoragePoolManager poolMgr = libvirtComputingResource.getStoragePoolMgr();
        KVMStoragePool pool = poolMgr.getStoragePool(storageFilerTO.getType(), storageFilerTO.getUuid());
        int timeoutInSecs = command.getWait();

        try {
            if (pool.getType() == Storage.StoragePoolType.RBD) {
                return copyToRbd(command, libvirtComputingResource, pool);
            }
            if (STORAGE_POOL_TYPES_SUPPORTED.contains(storageFilerTO.getType())) {
                String filename = libvirtComputingResource.copyVolume(srcIp, username, password, pool.getLocalPath(), srcFile, tmpPath, timeoutInSecs, command.getSourceSshPort(), command.getSourceHostKey());
                logger.debug("Volume " + srcFile + " copy successful, copied to file: " + filename);
                final KVMPhysicalDisk vol = pool.getPhysicalDisk(filename);
                final String path = vol.getPath();
                try {
                    KVMPhysicalDisk.checkQcow2File(path);
                } catch (final CloudRuntimeException e) {
                    return new CopyRemoteVolumeAnswer(command, false, "", filename, 0, getVolumeDetails(pool, vol));
                }

                long size = KVMPhysicalDisk.getVirtualSizeFromFile(path);
                return new CopyRemoteVolumeAnswer(command, true, "", filename, size, getVolumeDetails(pool, vol));
            } else {
                String msg = "Unsupported storage pool type: " + storageFilerTO.getType().toString() + ", a file or RBD pool is required";
                return new Answer(command, false, msg);
            }
        } catch (final Exception e) {
            logger.error("Error while copying volume file from remote host: " + e.getMessage(), e);
            String msg = "Failed to copy volume due to: " + e.getMessage();
            return new Answer(command, false, msg);
        }
    }

    private Answer copyToRbd(CopyRemoteVolumeCommand command, LibvirtComputingResource resource, KVMStoragePool pool)
            throws IOException, LibvirtException, QemuImgException {
        Path stagingDirectory = Files.createTempDirectory("cloudstack-remote-kvm-");
        String imageName = null;
        boolean destinationCreated = false;
        boolean completed = false;
        try {
            // SCP writes a regular file. The RBD pool has no filesystem destination for it.
            imageName = resource.copyVolume(command.getRemoteIp(), command.getUsername(), command.getPassword(),
                    stagingDirectory.toString(), command.getSrcFile(), command.getTmpPath(), command.getWait(),
                    command.getSourceSshPort(), command.getSourceHostKey());
            QemuImg qemu = new QemuImg(TimeUnit.SECONDS.toMillis(command.getWait()));
            QemuImgFile source = new QemuImgFile(stagingDirectory.resolve(imageName).toString(), QemuImg.PhysicalDiskFormat.QCOW2);
            long size = Long.parseLong(qemu.info(source).get(QemuImg.VIRTUAL_SIZE));

            pool.createPhysicalDisk(imageName, QemuImg.PhysicalDiskFormat.RAW, Storage.ProvisioningType.THIN, size, null);
            destinationCreated = true;
            String rbdPath = pool.getSourceDir() + "/" + imageName;
            QemuImgFile destination = new QemuImgFile(KVMPhysicalDisk.RBDStringBuilder(pool, rbdPath), QemuImg.PhysicalDiskFormat.RAW);
            qemu.setSkipTargetVolumeCreation(true);
            qemu.convert(source, destination, true);

            KVMPhysicalDisk disk = pool.getPhysicalDisk(imageName);
            if (disk.getVirtualSize() != size) {
                throw new CloudRuntimeException("RBD volume capacity does not match the staged disk");
            }
            Map<VolumeOnStorageTO.Detail, String> details = Map.of(VolumeOnStorageTO.Detail.FILE_FORMAT, disk.getFormat().toString());
            completed = true;
            return new CopyRemoteVolumeAnswer(command, true, "", disk.getName(), disk.getVirtualSize(), details);
        } finally {
            if (!FileUtils.deleteQuietly(stagingDirectory.toFile())) {
                logger.warn("Could not remove temporary remote KVM directory {}", stagingDirectory);
            }
            if (destinationCreated && !completed) {
                try {
                    if (!pool.deletePhysicalDisk(imageName, Storage.ImageFormat.RAW)) {
                        logger.warn("Could not remove failed remote KVM volume {} from pool {}", imageName, pool.getUuid());
                    }
                } catch (RuntimeException cleanupFailure) {
                    logger.warn("Could not remove failed remote KVM volume {} from pool {}", imageName, pool.getUuid(), cleanupFailure);
                }
            }
        }
    }

    private Map<VolumeOnStorageTO.Detail, String> getVolumeDetails(KVMStoragePool pool, KVMPhysicalDisk disk) {
        Map<String, String> info = getDiskFileInfo(pool, disk, true);
        if (MapUtils.isEmpty(info)) {
            return null;
        }

        Map<VolumeOnStorageTO.Detail, String> volumeDetails = new HashMap<>();

        String backingFilePath = info.get(QemuImg.BACKING_FILE);
        if (StringUtils.isNotBlank(backingFilePath)) {
            volumeDetails.put(VolumeOnStorageTO.Detail.BACKING_FILE, backingFilePath);
        }
        String backingFileFormat = info.get(QemuImg.BACKING_FILE_FORMAT);
        if (StringUtils.isNotBlank(backingFileFormat)) {
            volumeDetails.put(VolumeOnStorageTO.Detail.BACKING_FILE_FORMAT, backingFileFormat);
        }
        String clusterSize = info.get(QemuImg.CLUSTER_SIZE);
        if (StringUtils.isNotBlank(clusterSize)) {
            volumeDetails.put(VolumeOnStorageTO.Detail.CLUSTER_SIZE, clusterSize);
        }
        String fileFormat = info.get(QemuImg.FILE_FORMAT);
        if (StringUtils.isNotBlank(fileFormat)) {
            volumeDetails.put(VolumeOnStorageTO.Detail.FILE_FORMAT, fileFormat);
        }
        String encrypted = info.get(QemuImg.ENCRYPTED);
        if (StringUtils.isNotBlank(encrypted) && encrypted.equalsIgnoreCase("yes")) {
            volumeDetails.put(VolumeOnStorageTO.Detail.IS_ENCRYPTED, String.valueOf(Boolean.TRUE));
        }
        Boolean isLocked = isDiskFileLocked(pool, disk);
        volumeDetails.put(VolumeOnStorageTO.Detail.IS_LOCKED, String.valueOf(isLocked));

        return volumeDetails;
    }

    private Map<String, String> getDiskFileInfo(KVMStoragePool pool, KVMPhysicalDisk disk, boolean secure) {
        if (!STORAGE_POOL_TYPES_SUPPORTED.contains(pool.getType())) {
            return new HashMap<>(); // unknown
        }
        try {
            QemuImg qemu = new QemuImg(0);
            QemuImgFile qemuFile = new QemuImgFile(disk.getPath(), disk.getFormat());
            return qemu.info(qemuFile, secure);
        } catch (QemuImgException | LibvirtException ex) {
            logger.error("Failed to get info of disk file: " + ex.getMessage());
            return null;
        }
    }

    private boolean isDiskFileLocked(KVMStoragePool pool, KVMPhysicalDisk disk) {
        Map<String, String> info = getDiskFileInfo(pool, disk, false);
        return info == null;
    }
}
