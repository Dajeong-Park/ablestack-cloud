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
package com.cloud.vm;

import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.cloud.agent.AgentManager;
import com.cloud.agent.api.Answer;
import com.cloud.agent.api.CheckVmMachineTypeCommand;
import com.cloud.hypervisor.Hypervisor.HypervisorType;
import com.cloud.utils.exception.CloudRuntimeException;
import com.cloud.vm.dao.UserVmDao;
import org.apache.cloudstack.api.command.user.vm.CreateVMFromBackupCmd;
import org.apache.cloudstack.backup.AblestackRestoreInstanceCleanup;
import org.junit.Before;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

public class BackupRestoreStartMachineTypeTest {
    private final UserVmManagerImpl manager = new UserVmManagerImpl();
    private final UserVmDao vms = mock(UserVmDao.class);
    private final AgentManager agents = mock(AgentManager.class);
    private final UserVmVO vm = mock(UserVmVO.class);
    @Before public void setup() {
        ReflectionTestUtils.setField(manager, "_vmDao", vms);
        ReflectionTestUtils.setField(manager, "_agentMgr", agents);
        when(vms.findById(44L)).thenReturn(vm);
        when(vm.getHypervisorType()).thenReturn(HypervisorType.KVM);
        when(vm.getDetail(VmDetailConstants.KVM_GUEST_OS_MACHINE_TYPE)).thenReturn("pc-q35-rhel9.8.0");
    }
    @Test public void unsupportedExplicitHostIsRejectedBeforePreparingStorage() throws Exception {
        var cleanup = mock(AblestackRestoreInstanceCleanup.class);
        ReflectionTestUtils.setField(manager, "ablestackRestoreInstanceCleanup", cleanup);
        when(cleanup.cleanup(7L, 44L)).thenReturn(true);
        when(agents.easySend(eq(14L), any(CheckVmMachineTypeCommand.class))).thenAnswer(call ->
                new Answer(call.getArgument(1), false, "machine is not supported"));
        var command = mock(CreateVMFromBackupCmd.class);
        when(command.getEntityId()).thenReturn(44L); when(command.getHostId()).thenReturn(14L);
        when(command.getBackupId()).thenReturn(7L); when(command.getStartVm()).thenReturn(true);
        assertTrue(assertThrows(CloudRuntimeException.class, () -> manager.restoreVMFromBackup(command))
                .getMessage().contains("KVM_MACHINE_TYPE_UNSUPPORTED"));
        var order = inOrder(cleanup, agents);
        order.verify(cleanup).prepare(7L, 44L);
        order.verify(agents).easySend(eq(14L), any(CheckVmMachineTypeCommand.class));
        order.verify(cleanup).cleanup(7L, 44L);
        verify(vms).loadDetails(vm);
    }
    @Test public void compatibleExplicitHostIsAccepted() {
        when(agents.easySend(eq(1L), any(CheckVmMachineTypeCommand.class))).thenAnswer(call -> {
            CheckVmMachineTypeCommand command = call.getArgument(1);
            org.junit.Assert.assertEquals("pc-q35-rhel9.8.0", command.getMachineType());
            return new Answer(command, true, null);
        });
        manager.validateRestoreStartMachineType(44L, 1L);
    }
    @Test public void unavailableHostVerificationIsRejected() {
        assertTrue(assertThrows(CloudRuntimeException.class, () -> manager.validateRestoreStartMachineType(44L, 14L))
                .getMessage().contains("verification unavailable"));
    }
    @Test public void automaticPlacementDoesNotPerformAnExplicitHostCheck() {
        manager.validateRestoreStartMachineType(44L, null);
        verifyNoInteractions(vms, agents);
    }
    @Test public void ordinaryVmsWithoutAnInheritedMachineAndOtherHypervisorsKeepTheirPath() {
        when(vm.getDetail(VmDetailConstants.KVM_GUEST_OS_MACHINE_TYPE)).thenReturn(null);
        manager.validateRestoreStartMachineType(44L, 14L);
        when(vm.getHypervisorType()).thenReturn(HypervisorType.VMware);
        manager.validateRestoreStartMachineType(44L, 14L);
        verifyNoInteractions(agents);
    }
}
