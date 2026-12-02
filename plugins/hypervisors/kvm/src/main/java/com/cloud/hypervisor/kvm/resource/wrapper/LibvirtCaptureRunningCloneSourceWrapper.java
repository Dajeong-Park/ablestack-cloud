/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

package com.cloud.hypervisor.kvm.resource.wrapper;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.apache.cloudstack.storage.command.CaptureRunningCloneSourceCommand;
import org.apache.cloudstack.storage.command.PrepareSharedMountPointCloneCommand.VolumeCloneSpec;
import org.apache.commons.lang3.StringEscapeUtils;
import org.libvirt.Connect;
import org.libvirt.Domain;
import org.libvirt.DomainInfo.DomainState;
import org.libvirt.DomainSnapshot;
import org.libvirt.LibvirtException;

import com.cloud.agent.api.Answer;
import com.cloud.hypervisor.kvm.resource.KvmVmOperationGuard;
import com.cloud.hypervisor.kvm.resource.LibvirtComputingResource;
import com.cloud.hypervisor.kvm.resource.LibvirtVMDef.DiskDef;
import com.cloud.hypervisor.kvm.resource.LibvirtVMDef.DiskDef.DeviceType;
import com.cloud.resource.CommandWrapper;
import com.cloud.resource.ResourceWrapper;
import com.cloud.storage.Storage.StoragePoolType;
import com.cloud.utils.exception.CloudRuntimeException;

@ResourceWrapper(handles = CaptureRunningCloneSourceCommand.class)
public class LibvirtCaptureRunningCloneSourceWrapper extends CommandWrapper<CaptureRunningCloneSourceCommand, Answer, LibvirtComputingResource> {
    private static final int SNAPSHOT_NO_METADATA = 1 << 2;
    private static final int SNAPSHOT_DISK_ONLY = 1 << 4;
    private static final int SNAPSHOT_ATOMIC = 1 << 7;

    @Override
    public Answer execute(CaptureRunningCloneSourceCommand command, LibvirtComputingResource resource) {
        Domain domain = null;
        try {
            if (command.getStore() == null || command.getStore().getPoolType() != StoragePoolType.SharedMountPoint) {
                throw new CloudRuntimeException("CLONE_RUNNING_SOURCE_POOL_UNSUPPORTED");
            }
            Path root = Path.of(resource.getStoragePoolMgr()
                    .getStoragePool(StoragePoolType.SharedMountPoint, command.getStore().getUuid()).getLocalPath()).toRealPath();
            if (!"gfs2".equalsIgnoreCase(Files.getFileStore(root).type())) {
                throw new CloudRuntimeException("CLONE_RUNNING_SOURCE_POOL_UNSUPPORTED");
            }
            Map<String, String> paths = expectedPaths(root, command.getDisks());
            String vmName = command.getVmName();
            Connect connection = resource.getLibvirtUtilitiesHelper().getConnectionByVmName(vmName);
            domain = connection.domainLookupByName(vmName);
            if (!command.getVmUuid().equals(domain.getUUIDString()) || domain.getInfo().state != DomainState.VIR_DOMAIN_RUNNING
                    || domain.getJobInfo().getType() != 0) {
                throw new CloudRuntimeException("CLONE_RUNNING_SOURCE_DOMAIN_CHANGED");
            }
            List<DiskDef> attached = resource.getDisks(connection, vmName);
            String xml = snapshotXml(command.getOperationId(), attached, paths);
            try (KvmVmOperationGuard guard = KvmVmOperationGuard.begin(domain, "volume-snapshot")) {
                DomainSnapshot snapshot = domain.snapshotCreateXML(xml, SNAPSHOT_NO_METADATA | SNAPSHOT_DISK_ONLY | SNAPSHOT_ATOMIC);
                if (snapshot != null) {
                    snapshot.free();
                }
            }
            List<DiskDef> captured = resource.getDisks(connection, vmName);
            List<String> activePaths = captured.stream().filter(disk -> disk.getDeviceType() == DeviceType.DISK)
                    .map(DiskDef::getDiskPath).collect(java.util.stream.Collectors.toList());
            if (domain.getInfo().state != DomainState.VIR_DOMAIN_RUNNING || activePaths.size() != paths.size()
                    || !activePaths.containsAll(paths.values())) {
                throw new CloudRuntimeException("CLONE_RUNNING_CAPTURE_UNVERIFIED");
            }
            return new Answer(command, true, "sourceSnapshotCaptured");
        } catch (Exception e) {
            logger.warn("Unable to confirm the running clone capture for operation {}", command.getOperationId(), e);
            return new Answer(command, false, "CLONE_RUNNING_CAPTURE_UNVERIFIED");
        } finally {
            if (domain != null) {
                try {
                    domain.free();
                } catch (LibvirtException e) {
                    logger.debug("Unable to release clone source domain reference", e);
                }
            }
        }
    }

    private Map<String, String> expectedPaths(Path store, List<VolumeCloneSpec> disks) throws java.io.IOException {
        Map<String, String> result = new HashMap<>();
        Path overlays = store.resolve("clone/overlay");
        Files.createDirectories(overlays);
        if (!overlays.equals(overlays.toRealPath())) {
            throw new CloudRuntimeException("CLONE_RUNNING_SOURCE_PATH_UNAVAILABLE");
        }
        for (VolumeCloneSpec disk : disks) {
            Path backing = store.resolve(disk.getSourceVolumePath()).normalize();
            Path overlay = store.resolve(disk.getSourceOverlayPath()).normalize();
            if (!backing.startsWith(store) || !overlays.equals(overlay.getParent())
                    || !Files.isRegularFile(backing, LinkOption.NOFOLLOW_LINKS) || Files.exists(overlay, LinkOption.NOFOLLOW_LINKS)
                    || !backing.equals(backing.toRealPath())
                    || result.putIfAbsent(backing.toString(), overlay.toString()) != null) {
                throw new CloudRuntimeException("CLONE_RUNNING_SOURCE_PATH_UNAVAILABLE");
            }
        }
        return result;
    }

    static String snapshotXml(String operationId, List<DiskDef> attached, Map<String, String> paths) {
        int mapped = 0;
        StringBuilder xml = new StringBuilder("<domainsnapshot><name>mold-clone-")
                .append(UUID.fromString(operationId)).append("</name><memory snapshot='no'/><disks>");
        for (DiskDef disk : attached) {
            if (disk.getDiskLabel() == null) {
                throw new CloudRuntimeException("CLONE_RUNNING_SOURCE_DISK_UNAVAILABLE");
            }
            String label = StringEscapeUtils.escapeXml10(disk.getDiskLabel());
            xml.append("<disk name='").append(label);
            if (disk.getDeviceType() != DeviceType.DISK) {
                xml.append("' snapshot='no'/>");
                continue;
            }
            String overlay = paths.get(disk.getDiskPath());
            if (overlay == null || !"qcow2".equalsIgnoreCase(String.valueOf(disk.getDiskFormatType()))) {
                throw new CloudRuntimeException("CLONE_RUNNING_SOURCE_DISK_UNAVAILABLE");
            }
            xml.append("' snapshot='external'><source file='").append(StringEscapeUtils.escapeXml10(overlay)).append("'/></disk>");
            mapped++;
        }
        if (mapped == 0 || mapped != paths.size()) {
            throw new CloudRuntimeException("CLONE_RUNNING_SOURCE_DISK_UNAVAILABLE");
        }
        return xml.append("</disks></domainsnapshot>").toString();
    }
}
