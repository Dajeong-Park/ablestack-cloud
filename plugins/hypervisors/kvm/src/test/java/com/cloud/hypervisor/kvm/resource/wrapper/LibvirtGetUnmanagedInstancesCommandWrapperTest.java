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

import com.cloud.agent.api.GetUnmanagedInstancesAnswer;
import com.cloud.agent.api.GetUnmanagedInstancesCommand;
import com.cloud.hypervisor.kvm.resource.LibvirtComputingResource;
import com.cloud.hypervisor.kvm.resource.LibvirtVMDef;
import com.cloud.vm.VirtualMachine;
import org.apache.cloudstack.vm.UnmanagedInstanceTO;
import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.libvirt.Connect;
import org.libvirt.Domain;
import org.libvirt.DomainBlockInfo;
import org.libvirt.LibvirtException;
import org.mockito.Mockito;
import org.mockito.Spy;
import org.mockito.junit.MockitoJUnitRunner;

import java.util.List;
import java.util.UUID;

@RunWith(MockitoJUnitRunner.class)
public class LibvirtGetUnmanagedInstancesCommandWrapperTest {

    @Spy
    private LibvirtGetUnmanagedInstancesCommandWrapper wrapper = new LibvirtGetUnmanagedInstancesCommandWrapper();

    @Test
    public void listsStoppedUnmanagedVmWithConfiguredCpuCountAndFileDisk() throws LibvirtException {
        String path = "/mnt/glue-gfs/stopped-root";
        UnmanagedInstanceTO vm = listStoppedDomain("<vcpu current='2'>8</vcpu>",
                "<disk type='file' device='disk'><driver type='qcow2'/><source file='" + path
                        + "'/><target dev='sda' bus='scsi'/></disk>");

        Assert.assertEquals(Integer.valueOf(2), vm.getCpuCores());
        Assert.assertEquals(path, vm.getDisks().get(0).getImagePath());
        Assert.assertEquals("02:00:00:00:00:42", vm.getNics().get(0).getMacAddress());
    }

    @Test
    public void listsStoppedUnmanagedVmWithMaximumCpuCountWhenCurrentIsOmitted() throws LibvirtException {
        String path = "/dev/rbd/rbd/stopped-root";
        UnmanagedInstanceTO vm = listStoppedDomain("<vcpu>4</vcpu>",
                "<disk type='block' device='disk'><source dev='" + path + "'/><target dev='sda' bus='scsi'/></disk>");

        Assert.assertEquals(Integer.valueOf(4), vm.getCpuCores());
        Assert.assertEquals(path, vm.getDisks().get(0).getImagePath());
        Assert.assertEquals("rbd", vm.getDisks().get(0).getDatastorePath());
    }

    private UnmanagedInstanceTO listStoppedDomain(String vcpu, String disk) throws LibvirtException {
        String name = "unmanaged-stopped";
        String definition = "<domain><name>" + name + "</name>" + vcpu
                + "<devices>" + disk
                + "<interface type='bridge'><mac address='02:00:00:00:00:42'/><source bridge='cloudbr0'/>"
                + "<model type='virtio'/><address type='pci' slot='0x03'/></interface></devices></domain>";
        LibvirtComputingResource resource = Mockito.mock(LibvirtComputingResource.class);
        LibvirtUtilitiesHelper utilities = Mockito.mock(LibvirtUtilitiesHelper.class);
        Connect connection = Mockito.mock(Connect.class);
        Domain domain = Mockito.mock(Domain.class);
        DomainBlockInfo blockInfo = Mockito.mock(DomainBlockInfo.class);

        Mockito.when(resource.getLibvirtUtilitiesHelper()).thenReturn(utilities);
        Mockito.when(utilities.getConnection()).thenReturn(connection);
        Mockito.when(resource.getAllVmNames(connection)).thenReturn(List.of(name));
        Mockito.when(resource.getDomain(connection, name)).thenReturn(domain);
        Mockito.when(domain.getName()).thenReturn(name);
        Mockito.when(domain.getXMLDesc(1)).thenReturn(definition);
        Mockito.when(resource.getVmState(connection, name)).thenReturn(VirtualMachine.PowerState.PowerOff);
        Mockito.when(domain.getMaxMemory()).thenReturn(4L * 1024 * 1024);
        Mockito.when(domain.blockInfo("sda")).thenReturn(blockInfo);
        Mockito.when(blockInfo.getCapacity()).thenReturn(32L << 30);

        GetUnmanagedInstancesAnswer answer = wrapper.execute(new GetUnmanagedInstancesCommand(), resource);

        Assert.assertTrue(answer.getResult());
        UnmanagedInstanceTO vm = answer.getUnmanagedInstances().get(name);
        Assert.assertNotNull(vm);
        Assert.assertEquals(UnmanagedInstanceTO.PowerState.PowerOff, vm.getPowerState());
        Assert.assertEquals(Integer.valueOf(4096), vm.getMemory());
        Assert.assertEquals(1, vm.getDisks().size());
        Assert.assertEquals(Long.valueOf(32L << 30), vm.getDisks().get(0).getCapacity());
        Mockito.verify(domain, Mockito.never()).getVcpusInfo();
        return vm;
    }

    @Test
    public void testGetDiskRelativePathNullDisk() {
        Assert.assertNull(wrapper.getDiskRelativePath(null));
    }

    @Test
    public void testGetDiskRelativePathBlockType() {
        LibvirtVMDef.DiskDef diskDef = Mockito.mock(LibvirtVMDef.DiskDef.class);
        Mockito.when(diskDef.getDiskType()).thenReturn(LibvirtVMDef.DiskDef.DiskType.BLOCK);
        Assert.assertNull(wrapper.getDiskRelativePath(diskDef));
    }

    @Test
    public void testGetDiskRelativePathNullPath() {
        LibvirtVMDef.DiskDef diskDef = Mockito.mock(LibvirtVMDef.DiskDef.class);
        Mockito.when(diskDef.getDiskType()).thenReturn(LibvirtVMDef.DiskDef.DiskType.FILE);
        Mockito.when(diskDef.getSourcePath()).thenReturn(null);
        Assert.assertNull(wrapper.getDiskRelativePath(diskDef));
    }

    @Test
    public void testGetDiskRelativePathWithoutSlashes() {
        LibvirtVMDef.DiskDef diskDef = Mockito.mock(LibvirtVMDef.DiskDef.class);
        Mockito.when(diskDef.getDiskType()).thenReturn(LibvirtVMDef.DiskDef.DiskType.FILE);
        String imagePath = UUID.randomUUID().toString();
        Mockito.when(diskDef.getSourcePath()).thenReturn(imagePath);
        Assert.assertEquals(imagePath, wrapper.getDiskRelativePath(diskDef));
    }

    @Test
    public void testGetDiskRelativePathFullPath() {
        LibvirtVMDef.DiskDef diskDef = Mockito.mock(LibvirtVMDef.DiskDef.class);
        Mockito.when(diskDef.getDiskType()).thenReturn(LibvirtVMDef.DiskDef.DiskType.FILE);
        String relativePath = "ea4b2296-d349-4968-ab72-c8eb523b556e";
        String imagePath = String.format("/mnt/97e4c9ed-e3bc-3e26-b103-7967fc9feae1/%s", relativePath);
        Mockito.when(diskDef.getSourcePath()).thenReturn(imagePath);
        Assert.assertEquals(relativePath, wrapper.getDiskRelativePath(diskDef));
    }
}
