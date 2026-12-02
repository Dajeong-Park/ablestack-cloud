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

import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.Test;

import com.cloud.hypervisor.kvm.resource.LibvirtVMDef.DiskDef;
import com.cloud.hypervisor.kvm.resource.LibvirtVMDef.DiskDef.DeviceType;
import com.cloud.hypervisor.kvm.resource.LibvirtVMDef.DiskDef.DiskFmtType;
import com.cloud.utils.exception.CloudRuntimeException;

public class LibvirtCaptureRunningCloneSourceWrapperTest {
    private static final String OPERATION = "023cfd98-1ada-437a-b9dd-d9309568c2b5";

    @Test
    public void allDataDisksShareOneSnapshotAndCdromIsExcluded() {
        DiskDef cdrom = mock(DiskDef.class);
        when(cdrom.getDiskLabel()).thenReturn("sdc");
        when(cdrom.getDeviceType()).thenReturn(DeviceType.CDROM);
        String xml = LibvirtCaptureRunningCloneSourceWrapper.snapshotXml(OPERATION,
                List.of(disk("sda", "/pool/root", DiskFmtType.QCOW2), disk("sdb", "/pool/data", DiskFmtType.QCOW2), cdrom),
                Map.of("/pool/root", "/pool/clone/overlay/root", "/pool/data", "/pool/clone/overlay/data"));
        assertTrue(xml.contains("<disk name='sda' snapshot='external'><source file='/pool/clone/overlay/root'/>"));
        assertTrue(xml.contains("<disk name='sdb' snapshot='external'><source file='/pool/clone/overlay/data'/>"));
        assertTrue(xml.contains("<disk name='sdc' snapshot='no'/>"));
    }

    @Test
    public void refusesAnUnrecordedDataDisk() {
        List<DiskDef> attached = List.of(disk("sda", "/pool/root", DiskFmtType.QCOW2), disk("sdb", "/pool/data", DiskFmtType.QCOW2));
        assertThrows(CloudRuntimeException.class, () -> LibvirtCaptureRunningCloneSourceWrapper.snapshotXml(OPERATION,
                attached, Map.of("/pool/root", "/pool/clone/overlay/root")));
    }

    @Test
    public void refusesRawSourceFromTheRunningPath() {
        assertThrows(CloudRuntimeException.class, () -> LibvirtCaptureRunningCloneSourceWrapper.snapshotXml(OPERATION,
                List.of(disk("sda", "/pool/root", DiskFmtType.RAW)), Map.of("/pool/root", "/pool/clone/overlay/root")));
    }

    private DiskDef disk(String label, String path, DiskFmtType format) {
        DiskDef disk = mock(DiskDef.class);
        when(disk.getDeviceType()).thenReturn(DeviceType.DISK);
        when(disk.getDiskLabel()).thenReturn(label);
        when(disk.getDiskPath()).thenReturn(path);
        when(disk.getDiskFormatType()).thenReturn(format);
        return disk;
    }
}
