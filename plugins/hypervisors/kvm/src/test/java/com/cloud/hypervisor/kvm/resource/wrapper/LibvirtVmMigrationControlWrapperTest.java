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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.concurrent.CompletableFuture;

import org.apache.cloudstack.command.VmMigrationControlAnswer;
import org.apache.cloudstack.command.VmMigrationControlCommand;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.libvirt.Connect;
import org.libvirt.Domain;
import org.libvirt.DomainInfo;
import org.libvirt.DomainJobInfo;

import com.cloud.agent.api.MigrateCommand;
import com.cloud.agent.api.to.VirtualMachineTO;
import com.cloud.hypervisor.kvm.resource.LibvirtComputingResource;

public class LibvirtVmMigrationControlWrapperTest {
    private static final String OPERATION = "023cfd98-1ada-437a-b9dd-d9309568c2b5";
    private static final String VM_UUID = "f08a2cd4-0eea-4b6a-854b-09e3f38f4246";
    private static final String VM_NAME = "i-2-801-VM";

    private final LibvirtVmMigrationControlWrapper wrapper = new LibvirtVmMigrationControlWrapper();
    private final Domain domain = mock(Domain.class);
    private final DomainJobInfo job = mock(DomainJobInfo.class);
    private final DomainInfo info = new DomainInfo();
    private final LibvirtComputingResource resource = mock(LibvirtComputingResource.class);
    private final CompletableFuture<Domain> worker = new CompletableFuture<>();
    private MigrateCommand migration;

    @Before
    public void setUp() throws Exception {
        VirtualMachineTO vm = mock(VirtualMachineTO.class);
        when(vm.getUuid()).thenReturn(VM_UUID);
        migration = new MigrateCommand(VM_NAME, "192.0.2.10", false, vm, true);
        migration.setOperationId(OPERATION);
        migration.deferSourceStorageCleanup("98f514fb-3e08-401d-b731-8e7263498647");
        LibvirtUtilitiesHelper helper = mock(LibvirtUtilitiesHelper.class);
        Connect connection = mock(Connect.class);
        when(resource.getLibvirtUtilitiesHelper()).thenReturn(helper);
        when(helper.getConnectionByVmName(VM_NAME)).thenReturn(connection);
        when(connection.domainLookupByName(VM_NAME)).thenReturn(domain);
        when(domain.getUUIDString()).thenReturn(VM_UUID);
        when(domain.getJobInfo()).thenReturn(job);
        when(domain.getInfo()).thenReturn(info);
        info.state = DomainInfo.DomainState.VIR_DOMAIN_RUNNING;
        when(job.getType()).thenReturn(2);
        when(job.getDataTotal()).thenReturn(100L);
        when(job.getDataRemaining()).thenReturn(35L);
        LibvirtVmMigrationControlWrapper.attach(migration, worker);
    }

    @After
    public void clearOperation() {
        LibvirtVmMigrationControlWrapper.detach(migration);
    }

    @Test
    public void measuresTheSourceJobAndOnlyAbortsOnRequest() throws Exception {
        VmMigrationControlAnswer observed = control(OPERATION, VM_UUID, false);
        assertTrue(observed.isCancelable());
        assertEquals(Integer.valueOf(65), observed.getProgressPercent());
        verify(domain, never()).abortJob();

        assertTrue(control(OPERATION, VM_UUID, true).getResult());
        verify(domain).abortJob();
    }

    @Test
    public void completedAttemptCannotAbortTheDomain() throws Exception {
        worker.complete(domain);
        assertFalse(control(OPERATION, VM_UUID, true).getResult());
        verify(domain, never()).abortJob();
    }

    @Test
    public void wrongAttemptOrVmCannotAbortTheDomain() throws Exception {
        assertFalse(control("ae079cb1-4723-41e6-a3ec-35b44faf995f", VM_UUID, true).getResult());
        assertFalse(control(OPERATION, "2fa480c4-a699-45cf-8bc6-f3c1e28c7f9a", true).getResult());
        verify(domain, never()).abortJob();
    }

    @Test
    public void cutoverCannotBeAborted() throws Exception {
        info.state = DomainInfo.DomainState.VIR_DOMAIN_PAUSED;
        when(job.getDataRemaining()).thenReturn(0L);
        assertFalse(control(OPERATION, VM_UUID, true).getResult());
        verify(domain, never()).abortJob();
    }

    private VmMigrationControlAnswer control(String operation, String vmUuid, boolean cancel) {
        return (VmMigrationControlAnswer) wrapper.execute(new VmMigrationControlCommand(operation, VM_NAME, vmUuid, cancel), resource);
    }
}
