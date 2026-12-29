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

import java.time.Instant;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;

import org.apache.cloudstack.framework.messagebus.MessageBus;
import org.apache.cloudstack.framework.messagebus.PublishScope;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.MockitoJUnitRunner;

import com.cloud.ftctl.FtctlProtectionVO;
import com.cloud.ftctl.dao.FtctlProtectionDao;
import com.cloud.vm.dao.VMInstanceDetailsDao;
import com.cloud.host.Status;
import com.cloud.host.HostVO;
import com.cloud.host.dao.HostDao;
import com.cloud.vm.dao.VMInstanceDao;

@RunWith(MockitoJUnitRunner.class)
public class VirtualMachinePowerStateSyncImplTest {
    @Mock
    MessageBus messageBus;
    @Mock
    VMInstanceDao instanceDao;
    @Mock
    HostDao hostDao;

    @Mock VMInstanceDetailsDao detailsDao;
    @Mock FtctlProtectionDao protectionDao;

    @InjectMocks
    VirtualMachinePowerStateSyncImpl virtualMachinePowerStateSync = new VirtualMachinePowerStateSyncImpl();

    @Before
    public void setup() {
        Mockito.lenient().when(instanceDao.findById(Mockito.anyLong())).thenReturn(Mockito.mock(VMInstanceVO.class));
        Mockito.lenient().when(hostDao.findById(Mockito.anyLong())).thenReturn(Mockito.mock(HostVO.class));
    }

    @Test
    public void test_updateAndPublishVmPowerStates_emptyStates() {
        virtualMachinePowerStateSync.updateAndPublishVmPowerStates(1L, new HashMap<>(), new Date());
        Mockito.verify(instanceDao, Mockito.never()).updatePowerState(Mockito.anyMap(), Mockito.anyLong(),
                Mockito.any(Date.class));
    }

    @Test
    public void test_updateAndPublishVmPowerStates_moreNotUpdated() {
        Map<Long, VirtualMachine.PowerState> powerStates = new HashMap<>();
        powerStates.put(1L, VirtualMachine.PowerState.PowerOff);
        Map<Long, VirtualMachine.PowerState> notUpdated = new HashMap<>(powerStates);
        notUpdated.put(2L, VirtualMachine.PowerState.PowerOn);
        Mockito.when(instanceDao.updatePowerState(Mockito.anyMap(), Mockito.anyLong(),
                Mockito.any(Date.class))).thenReturn(notUpdated);
        virtualMachinePowerStateSync.updateAndPublishVmPowerStates(1L, powerStates, new Date());
        Mockito.verify(messageBus, Mockito.never()).publish(Mockito.nullable(String.class), Mockito.anyString(),
                Mockito.any(PublishScope.class), Mockito.anyLong());
    }

    @Test
    public void test_updateAndPublishVmPowerStates_allUpdated() {
        Map<Long, VirtualMachine.PowerState> powerStates = new HashMap<>();
        powerStates.put(1L, VirtualMachine.PowerState.PowerOff);
        Mockito.when(instanceDao.updatePowerState(Mockito.anyMap(), Mockito.anyLong(),
                Mockito.any(Date.class))).thenReturn(new HashMap<>());
        virtualMachinePowerStateSync.updateAndPublishVmPowerStates(1L, powerStates, new Date());
        Mockito.verify(messageBus, Mockito.times(1)).publish(null,
                VirtualMachineManager.Topics.VM_POWER_STATE,
                PublishScope.GLOBAL,
                1L);
    }

    @Test
    public void test_updateAndPublishVmPowerStates_partialUpdated() {
        Map<Long, VirtualMachine.PowerState> powerStates = new HashMap<>();
        powerStates.put(1L, VirtualMachine.PowerState.PowerOn);
        powerStates.put(2L, VirtualMachine.PowerState.PowerOff);
        Map<Long, VirtualMachine.PowerState> notUpdated = new HashMap<>();
        notUpdated.put(2L, VirtualMachine.PowerState.PowerOff);
        Mockito.when(instanceDao.updatePowerState(Mockito.anyMap(), Mockito.anyLong(),
                Mockito.any(Date.class))).thenReturn(notUpdated);
        virtualMachinePowerStateSync.updateAndPublishVmPowerStates(1L, powerStates, new Date());
        Mockito.verify(messageBus, Mockito.times(1)).publish(null,
                VirtualMachineManager.Topics.VM_POWER_STATE,
                PublishScope.GLOBAL,
                1L);
        Mockito.verify(messageBus, Mockito.never()).publish(null,
                VirtualMachineManager.Topics.VM_POWER_STATE,
                PublishScope.GLOBAL,
                2L);
    }

    @Test
    public void onlyMatchingColdRegistrationCanDeferMissingReport() {
        VMInstanceVO vm = Mockito.mock(VMInstanceVO.class);
        Mockito.when(vm.getId()).thenReturn(42L);
        Mockito.when(vm.getUuid()).thenReturn("instance");
        Mockito.when(vm.getState()).thenReturn(VirtualMachine.State.Running);
        Mockito.when(vm.getType()).thenReturn(VirtualMachine.Type.User);
        Mockito.when(vm.getHostId()).thenReturn(5L);
        Mockito.when(instanceDao.findById(42L)).thenReturn(vm);
        HostVO host = Mockito.mock(HostVO.class);
        Mockito.when(hostDao.findById(5L)).thenReturn(host);
        Mockito.when(host.getStatus()).thenReturn(Status.Up);
        FtctlProtectionVO pair = new FtctlProtectionVO(42);
        pair.setMode("ft");
        pair.setProvisioningBackend("cloud-managed");
        pair.setProvisioningState("Ready");
        pair.setSecondaryVmId(43L);
        pair.setPeerHostId(6L);
        Mockito.when(protectionDao.findActiveByPrimaryVmId(42L)).thenReturn(pair);
        Instant start = Instant.parse("2026-12-29T03:54:11Z");
        Map<String, String> details = new HashMap<>();
        Mockito.when(detailsDao.findDetail(Mockito.eq(42L), Mockito.anyString())).thenAnswer(call -> {
            String value = details.get(call.getArgument(1, String.class));
            if (value == null) {
                return null;
            }
            VMInstanceDetailVO row = Mockito.mock(VMInstanceDetailVO.class);
            Mockito.when(row.getValue()).thenReturn(value);
            return row;
        });
        VirtualMachinePowerStateSyncImpl sync = virtualMachinePowerStateSync;
        org.junit.Assert.assertFalse(sync.deferFtAbsence(5, vm, start));
        details.put("ftctl.lifecycle.guard", "ft-cloud-managed-protecting");
        details.put("ftctl.lifecycle.guard.started", start.toString());
        details.put("ftctl.lifecycle.guard.primary.host.id", "5");
        details.put("ftctl.registration.window", pair.getUuid() + ":instance:5:6:" + start);
        org.junit.Assert.assertTrue(sync.deferFtAbsence(5, vm, start.plusSeconds(8)));
        org.junit.Assert.assertFalse(sync.deferFtAbsence(6, vm, start));
        org.junit.Assert.assertFalse(sync.deferFtAbsence(5, vm, start.minusSeconds(1)));
        org.junit.Assert.assertFalse(sync.deferFtAbsence(5, vm, start.plusSeconds(900)));
        Mockito.when(host.getStatus()).thenReturn(Status.Down);
        org.junit.Assert.assertFalse(sync.deferFtAbsence(5, vm, start));
        Mockito.when(host.getStatus()).thenReturn(Status.Up);
        org.junit.Assert.assertTrue(sync.deferFtAbsence(5, vm, start));
        pair.setMode("dr");
        org.junit.Assert.assertFalse(sync.deferFtAbsence(5, vm, start));
        pair.setMode("ft");
        pair.setPeerHostId(7L);
        org.junit.Assert.assertFalse(sync.deferFtAbsence(5, vm, start));
        pair.setPeerHostId(6L);
        details.put("ftctl.last.protected.generation", "complete");
        org.junit.Assert.assertFalse(sync.deferFtAbsence(5, vm, start));
        details.remove("ftctl.last.protected.generation");
        pair.setProtectionState("error");
        org.junit.Assert.assertFalse(sync.deferFtAbsence(5, vm, start));
        pair.setProtectionState("pairing");
        Mockito.when(vm.getState()).thenReturn(VirtualMachine.State.Stopping);
        org.junit.Assert.assertFalse(sync.deferFtAbsence(5, vm, start));
    }
}
