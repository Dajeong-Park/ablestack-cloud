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

package com.cloud.hypervisor.kvm.resource;

import org.junit.Test;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SolarisDeviceTest {
    @Test
    public void xinuosUsesLegacyPcWithLsiAndAhci() {
        for (String name : java.util.List.of("UnixWare 7 (32-bit)", "OpenServer 6 (32-bit)")) {
            assertTrue(LibvirtComputingResource.requiresLegacyPc(name));
            assertTrue(LibvirtComputingResource.isXinuosGuest(name));
            assertFalse(LibvirtComputingResource.isSolaris10Guest(name));
        }
        assertFalse(LibvirtComputingResource.isXinuosGuest("OpenServer 5 (32-bit)"));
        assertFalse(LibvirtComputingResource.isXinuosGuest(null));
        assertTrue(new LibvirtVMDef.LsiScsiDef().toString().contains("model='lsilogic'"));
    }

    @Test
    public void stopGuardOnlyTargetsSolaris10WithNormalRebootPolicy() {
        String xml = "<domain><description>Solaris 10 1/13 (64-bit)</description>"
                + "<os><type machine='pc-i440fx-11.1'>hvm</type></os><on_reboot>restart</on_reboot></domain>";
        assertTrue(LibvirtComputingResource.solaris10ResetsOnPoweroff(xml));
        assertFalse(LibvirtComputingResource.solaris10ResetsOnPoweroff(xml.replace("restart", "destroy")));
        assertFalse(LibvirtComputingResource.solaris10ResetsOnPoweroff(xml.replace("pc-i440fx-", "pc-q35-")));
        assertFalse(LibvirtComputingResource.solaris10ResetsOnPoweroff(xml.replace("10 1/13", "11.4.90 CBE")));
    }

    @Test
    public void explicitModernDoesNotChangeOtherVirtioDefaults() {
        LibvirtVMDef.InterfaceDef nic = new LibvirtVMDef.InterfaceDef();
        nic.defBridgeNet("br0", "vnet0", "52:54:00:12:34:56", LibvirtVMDef.InterfaceDef.NicModel.VIRTIO);
        assertTrue(nic.toString().contains("type='virtio'"));
        nic.useModernVirtio();
        assertTrue(nic.toString().contains("type='virtio-non-transitional'"));
        nic.useE1000();
        assertTrue(nic.toString().contains("type='e1000'"));
        assertTrue(LibvirtComputingResource.isSolaris10Guest("Solaris 10 1/13 (64-bit)"));
        nic.useModernVirtio();
        nic.useTransitionalVirtio();
        assertTrue(nic.toString().contains("type='virtio-transitional'"));
        assertFalse(nic.toString().contains("<driver name='qemu'/>"));
        nic.forceTransitionalVirtio();
        assertTrue(nic.toString().contains("<driver name='qemu'/>"));
        assertTrue(LibvirtVMDef.USBDef.disabled().toString().contains("model='none'"));
        assertTrue(new LibvirtVMDef.USBDef().toString().contains("model='qemu-xhci'"));
    }
}
