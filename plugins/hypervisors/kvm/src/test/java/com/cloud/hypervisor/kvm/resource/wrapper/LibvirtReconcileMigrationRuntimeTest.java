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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;

import com.cloud.hypervisor.kvm.resource.LibvirtComputingResource;
import com.cloud.vm.VirtualMachine.State;
import org.apache.cloudstack.command.ReconcileMigrateAnswer;
import org.apache.cloudstack.command.ReconcileMigrateCommand;
import org.junit.Before;
import org.junit.Test;
import org.libvirt.Connect;
import org.libvirt.Domain;
import org.libvirt.DomainBlockInfo;
import org.libvirt.DomainInfo;
import org.libvirt.DomainInfo.DomainState;
import org.libvirt.DomainJobInfo;
import org.libvirt.Error;
import org.libvirt.LibvirtException;

public class LibvirtReconcileMigrationRuntimeTest {
    private static final String VM_NAME = "i-2-3-VM";
    private static final String VM_UUID = "c41c0946-ffd0-481b-9a4c-ba2545d7a871";
    private static final String DISK_PATH = "/var/lib/libvirt/images/volume";
    private static final long ONE_GIB = 1L << 30;

    private final LibvirtComputingResource resource = mock(LibvirtComputingResource.class);
    private final LibvirtUtilitiesHelper utilities = mock(LibvirtUtilitiesHelper.class);
    private final Connect connection = mock(Connect.class);
    private final Domain domain = mock(Domain.class);
    private final LibvirtReconcileCommandWrapper wrapper = new LibvirtReconcileCommandWrapper();

    @Test
    public void onlyAnUnfinishedRecordFromBeforeAgentStartupCanBeAbandoned() {
        Instant startup = Instant.parse("2026-12-02T11:12:00Z");
        assertTrue(LiveStorageTransferRecord.abandoned("STARTED", startup.minusSeconds(5), Optional.of(startup)));
        assertFalse(LiveStorageTransferRecord.abandoned("STARTED", startup.plusSeconds(5), Optional.of(startup)));
        assertFalse(LiveStorageTransferRecord.abandoned("STARTED", startup.minusSeconds(5), Optional.empty()));
        assertFalse(LiveStorageTransferRecord.abandoned("SUCCEEDED", startup.minusSeconds(5), Optional.of(startup)));
    }

    @Before
    public void setUp() throws LibvirtException {
        when(resource.getLibvirtUtilitiesHelper()).thenReturn(utilities);
        when(utilities.getConnectionByVmName(VM_NAME)).thenReturn(connection);
    }

    @Test
    public void reportsRuntimeDiskIdentityAndCapacity() throws LibvirtException {
        DomainInfo running = new DomainInfo();
        running.state = DomainState.VIR_DOMAIN_RUNNING;
        when(connection.domainLookupByName(VM_NAME)).thenReturn(domain);
        when(domain.getUUIDString()).thenReturn(VM_UUID);
        when(domain.isActive()).thenReturn(1);
        when(domain.getInfo()).thenReturn(running);
        when(domain.getJobInfo()).thenReturn(mock(DomainJobInfo.class));
        when(domain.getXMLDesc(0)).thenReturn("<domain><name>" + VM_NAME + "</name><devices>"
                + "<disk type='file' device='disk'><driver type='qcow2'/><source file='" + DISK_PATH
                + "'/><target dev='sda' bus='scsi'/></disk></devices></domain>");
        DomainBlockInfo block = mock(DomainBlockInfo.class);
        when(domain.blockInfo("sda")).thenReturn(block);
        when(block.getCapacity()).thenReturn(ONE_GIB);

        ReconcileMigrateAnswer answer = inspect();

        assertEquals(State.Running, answer.getVmState());
        assertEquals(1, answer.getRuntimeDisks().size());
        ReconcileMigrateAnswer.RuntimeDisk disk = answer.getRuntimeDisks().get(0);
        assertEquals("sda", disk.getDevice());
        assertEquals(DISK_PATH, disk.getSource());
        assertEquals("qcow2", disk.getFormat());
        assertEquals(ONE_GIB, disk.getCapacity());
        verify(domain).free();
    }

    @Test
    public void onlyExplicitDomainAbsenceReportsStopped() throws LibvirtException {
        LibvirtException missing = mock(LibvirtException.class);
        Error error = mock(Error.class);
        when(missing.getError()).thenReturn(error);
        when(error.getCode()).thenReturn(Error.ErrorNumber.VIR_ERR_NO_DOMAIN);
        when(connection.domainLookupByName(VM_NAME)).thenThrow(missing);

        ReconcileMigrateAnswer answer = inspect();

        assertEquals(State.Stopped, answer.getVmState());
        assertEquals(0, answer.getRuntimeDisks().size());
    }

    @Test
    public void unavailableHypervisorKeepsDomainStateUnknown() throws LibvirtException {
        when(connection.domainLookupByName(VM_NAME)).thenThrow(mock(LibvirtException.class));

        ReconcileMigrateAnswer answer = inspect();

        assertEquals(State.Unknown, answer.getVmState());
        assertNull(answer.getRuntimeDisks());
    }

    private ReconcileMigrateAnswer inspect() {
        return (ReconcileMigrateAnswer) wrapper.execute(new ReconcileMigrateCommand(VM_NAME, VM_UUID), resource);
    }
}
