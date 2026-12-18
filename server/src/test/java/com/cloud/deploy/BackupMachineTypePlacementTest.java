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
package com.cloud.deploy;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Map;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;
import com.cloud.agent.AgentManager;
import com.cloud.agent.api.Answer;
import com.cloud.agent.api.CheckVmMachineTypeCommand;
import com.cloud.host.Host;
import com.cloud.hypervisor.Hypervisor.HypervisorType;
import com.cloud.vm.VirtualMachine;
import com.cloud.vm.VmDetailConstants;
import com.cloud.vm.UserVmVO;
import com.cloud.vm.dao.UserVmDao;

public class BackupMachineTypePlacementTest {
    private final DeploymentPlanningManagerImpl planner = new DeploymentPlanningManagerImpl();
    private final AgentManager agents = mock(AgentManager.class);
    private final VirtualMachine vm = mock(VirtualMachine.class);
    private final Host host = mock(Host.class);

    private void inheritedMachine() {
        ReflectionTestUtils.setField(planner, "_agentMgr", agents);
        when(vm.getHypervisorType()).thenReturn(HypervisorType.KVM);
        when(vm.getType()).thenReturn(VirtualMachine.Type.User);
        when(vm.getDetails()).thenReturn(Map.of(VmDetailConstants.KVM_GUEST_OS_MACHINE_TYPE, "pc-q35-rhel9.8.0",
                VmDetailConstants.BACKUP_RESTORE_MACHINE_TYPE_CHECK, "true"));
    }

    @Test public void restoredMachineSkipsOldHostAndCanUseCompatibleHost() throws Exception {
        inheritedMachine();
        when(agents.send(anyLong(), any(CheckVmMachineTypeCommand.class))).thenAnswer(call -> {
            CheckVmMachineTypeCommand request = call.getArgument(1);
            org.junit.Assert.assertEquals("pc-q35-rhel9.8.0", request.getMachineType());
            return new Answer(request, call.<Long>getArgument(0) == 1L, "Host capability result");
        });
        when(host.getId()).thenReturn(14L);
        assertFalse(planner.supportsRequestedMachineType(vm, host));
        when(host.getId()).thenReturn(1L);
        assertTrue(planner.supportsRequestedMachineType(vm, host));
        org.junit.Assert.assertEquals("pc-q35-rhel9.8.0", vm.getDetails().get(VmDetailConstants.KVM_GUEST_OS_MACHINE_TYPE));
    }

    @Test public void missingOrUnreachableCapabilityIsNeverAccepted() throws Exception {
        inheritedMachine();
        assertFalse(planner.supportsRequestedMachineType(vm, host));
        when(agents.send(anyLong(), any(CheckVmMachineTypeCommand.class))).thenThrow(new RuntimeException("Host unavailable"));
        assertFalse(planner.supportsRequestedMachineType(vm, host));
    }

    @Test public void ordinaryVmsWithoutInheritedMachineKeepTheirPlacementPath() {
        inheritedMachine();
        when(vm.getDetails()).thenReturn(Map.of());
        assertTrue(planner.supportsRequestedMachineType(vm, host));
        when(vm.getDetails()).thenReturn(Map.of(VmDetailConstants.KVM_GUEST_OS_MACHINE_TYPE, "pc-q35-rhel9.8.0"));
        when(vm.getHypervisorType()).thenReturn(HypervisorType.VMware);
        assertTrue(planner.supportsRequestedMachineType(vm, host));
        verifyNoInteractions(agents);
    }

    @Test public void ordinaryPinnedMachineDoesNotRequireTheNewAgentCommand() {
        inheritedMachine();
        when(vm.getDetails()).thenReturn(Map.of(VmDetailConstants.KVM_GUEST_OS_MACHINE_TYPE, "pc-q35-rhel9.8.0"));
        assertTrue(planner.supportsRequestedMachineType(vm, host));
        verifyNoInteractions(agents);
    }

    @Test public void unloadedRestoreDetailsAreReadBeforePlacement() throws Exception {
        inheritedMachine();
        UserVmDao dao = mock(UserVmDao.class);
        UserVmVO persisted = mock(UserVmVO.class);
        ReflectionTestUtils.setField(planner, "_vmDao", dao);
        when(vm.getDetails()).thenReturn(null);
        when(dao.findById(vm.getId())).thenReturn(persisted);
        when(persisted.getDetails()).thenReturn(Map.of(VmDetailConstants.KVM_GUEST_OS_MACHINE_TYPE, "pc-q35-rhel9.8.0",
                VmDetailConstants.BACKUP_RESTORE_MACHINE_TYPE_CHECK, "true"));
        when(agents.send(anyLong(), any(CheckVmMachineTypeCommand.class))).thenAnswer(call -> new Answer(call.getArgument(1), true, null));
        assertTrue(planner.supportsRequestedMachineType(vm, host));
        org.mockito.Mockito.verify(dao).loadDetails(persisted);
        org.mockito.Mockito.verify(agents).send(anyLong(), any(CheckVmMachineTypeCommand.class));
    }
}
