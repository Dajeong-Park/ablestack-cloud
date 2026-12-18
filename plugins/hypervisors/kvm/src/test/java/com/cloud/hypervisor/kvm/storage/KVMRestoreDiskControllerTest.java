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
package com.cloud.hypervisor.kvm.storage;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.when;
import java.util.List;
import java.util.Map;
import com.cloud.hypervisor.kvm.resource.LibvirtComputingResource;
import com.cloud.hypervisor.kvm.resource.LibvirtDomainXMLParser;
import com.cloud.storage.Storage;
import org.libvirt.Connect;
import org.libvirt.Domain;
import com.cloud.hypervisor.kvm.resource.LibvirtVMDef.DiskDef;
import com.cloud.vm.VmDetailConstants;
import org.junit.Test;

public class KVMRestoreDiskControllerTest {
    private final KVMStorageProcessor processor = new KVMStorageProcessor(mock(KVMStoragePoolManager.class), mock(LibvirtComputingResource.class));
    private DiskDef root(DiskDef.DiskBus bus) {
        DiskDef disk = new DiskDef();
        disk.defFileBasedDisk("/pool/root", 0, bus, DiskDef.DiskFmtType.QCOW2);
        return disk;
    }
    @Test public void explicitDataControllerOverridesEveryRootBus() {
        for (DiskDef.DiskBus rootBus : List.of(DiskDef.DiskBus.SCSI, DiskDef.DiskBus.VIRTIO, DiskDef.DiskBus.SATA)) {
            for (DiskDef.DiskBus dataBus : List.of(DiskDef.DiskBus.SCSI, DiskDef.DiskBus.VIRTIO, DiskDef.DiskBus.SATA, DiskDef.DiskBus.VIRTIOBLK)) {
                Map<String, String> details = Map.of(VmDetailConstants.ROOT_DISK_CONTROLLER, rootBus.toString(),
                        VmDetailConstants.DATA_DISK_CONTROLLER, dataBus.toString());
                assertEquals("ROOT=" + rootBus + ", DATA=" + dataBus, dataBus,
                        processor.getAttachDiskBusType(1, List.of(root(rootBus)), details));
            }
        }
    }
    @Test public void absentDataSettingUsesStandardCloudStackFallback() {
        assertEquals(DiskDef.DiskBus.SCSI, processor.getAttachDiskBusType(1, List.of(root(DiskDef.DiskBus.SCSI)), Map.of()));
        assertEquals(DiskDef.DiskBus.VIRTIOBLK, processor.getAttachDiskBusType(1, List.of(root(DiskDef.DiskBus.VIRTIOBLK)), Map.of()));
        assertEquals(DiskDef.DiskBus.VIRTIO, processor.getAttachDiskBusType(1, List.of(root(DiskDef.DiskBus.SATA)), Map.of()));
    }

    @Test public void ableStackRbdGeneratedXmlHonorsDataControllerForBothMappingModes() throws Exception {
        LibvirtComputingResource resource = mock(LibvirtComputingResource.class);
        CapturingProcessor attaching = new CapturingProcessor(resource);
        KVMPhysicalDisk disk = mock(KVMPhysicalDisk.class);
        KVMStoragePool pool = mock(KVMStoragePool.class);
        when(disk.getPool()).thenReturn(pool); when(disk.getPath()).thenReturn("restored-volume");
        when(pool.getType()).thenReturn(Storage.StoragePoolType.RBD);
        Connect connection = mock(Connect.class); Domain domain = mock(Domain.class);
        when(connection.domainLookupByName("vm")).thenReturn(domain); when(domain.getXMLDesc(0)).thenReturn("<domain/>");
        when(resource.mapRbdDevice(disk, false)).thenReturn("/dev/rbd-mapped");
        when(resource.mapRbdDevice(disk, true)).thenReturn("/dev/mapper/kvdo-data");
        try (var parsers = mockConstruction(LibvirtDomainXMLParser.class, (parser, context) -> {
            when(parser.parseDomainXML(anyString())).thenReturn(true);
            when(parser.getDisks()).thenReturn(List.of(root(DiskDef.DiskBus.SCSI)));
        })) {
            for (boolean kvdo : List.of(false, true)) {
                for (DiskDef.DiskBus bus : List.of(DiskDef.DiskBus.SCSI, DiskDef.DiskBus.VIRTIO, DiskDef.DiskBus.SATA, DiskDef.DiskBus.VIRTIOBLK)) {
                    for (String cache : new String[]{null, "none"}) {
                        attaching.attachOrDetachDisk(connection, true, "vm", disk, 1, "serial",
                                null, null, null, null, null, null, null, null, null, null, null, null,
                                cache, null, "ABLESTACK", "/dev/rbd", false, kvdo, null,
                                Map.of(VmDetailConstants.DATA_DISK_CONTROLLER, bus.toString()));
                        assertEquals("kvdo=" + kvdo + ", requested DATA=" + bus, bus, attaching.xml.getBusType());
                        assertEquals(cache == null ? DiskDef.DiskCacheMode.WRITEBACK : DiskDef.DiskCacheMode.NONE, attaching.xml.getCacheMode());
                    }
                }
            }
        }
    }

    private static class CapturingProcessor extends KVMStorageProcessor {
        private DiskDef xml;
        CapturingProcessor(LibvirtComputingResource resource) { super(mock(KVMStoragePoolManager.class), resource); }
        @Override protected synchronized void attachOrDetachDevice(Connect connection, boolean attach, String vm, DiskDef disk, long wait) {
            xml = disk;
        }
    }
}
