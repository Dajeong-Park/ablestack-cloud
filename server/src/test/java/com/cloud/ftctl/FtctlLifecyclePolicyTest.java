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

package com.cloud.ftctl;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import com.cloud.ftctl.dao.FtctlProtectionDao;
import com.cloud.ftctl.dao.FtctlProtectionVolumeDao;
import com.cloud.host.HostVO;
import com.cloud.host.Status;
import com.cloud.host.dao.HostDao;
import com.cloud.storage.dao.VolumeDao;
import com.cloud.vm.VMInstanceDetailVO;
import com.cloud.vm.VirtualMachine.State;
import com.cloud.utils.exception.CloudRuntimeException;
import com.cloud.vm.VMInstanceVO;
import com.cloud.vm.dao.VMInstanceDao;
import com.cloud.vm.dao.VMInstanceDetailsDao;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;

@RunWith(MockitoJUnitRunner.class)
public class FtctlLifecyclePolicyTest {
    @Mock
    private FtctlProtectionDao protectionDao;
    @Mock
    private FtctlProtectionVolumeDao protectionVolumeDao;
    @Mock
    private VolumeDao volumeDao;
    @Mock
    private VMInstanceDao vmDao;
    @Mock
    private VMInstanceDetailsDao vmDetailsDao;
    @Mock
    private HostDao hostDao;
    @InjectMocks
    private FtctlLifecyclePolicy policy;

    @Test
    public void blocksBothSidesWhilePausedOrFailedOver() {
        FtctlProtectionVO protection = new FtctlProtectionVO(1L);
        protection.setMode("ft");
        protection.setAdminState("paused");
        protection.setActiveSide("secondary");
        when(protectionDao.findActiveByPrimaryVmId(1L)).thenReturn(protection);
        when(protectionDao.findActiveBySecondaryVmId(2L)).thenReturn(protection);

        for (long vmId : List.of(1L, 2L)) {
            assertTrue(assertThrows(CloudRuntimeException.class, () -> policy.checkVmOperation(vmId, "stop"))
                    .getMessage().startsWith("FT_PROTECTED_VM"));
            assertThrows(CloudRuntimeException.class, () -> policy.checkVmOperation(vmId, "migrate"));
        }
        policy.checkSecondaryCleanup(2L);
        assertThrows(CloudRuntimeException.class, () -> policy.checkSecondaryCleanup(1L));
    }

    @Test
    public void doesNotBlockUnprotectedOrDrVms() {
        FtctlProtectionVO dr = new FtctlProtectionVO(1L);
        dr.setMode("dr");
        when(protectionDao.findActiveByPrimaryVmId(1L)).thenReturn(dr);

        assertFalse(policy.isProtectedVm(1L));
        policy.checkVmOperation(2L, "stop");
    }

    @Test
    public void blocksAProtectedVmAndItsDetachedReplicaVolume() {
        FtctlProtectionVO protection = ftProtection();
        protection.setActiveSide("secondary");
        protection.setAdminState("paused");
        when(protectionDao.findActiveBySecondaryVmId(2L)).thenReturn(protection);
        when(protectionDao.findById(7L)).thenReturn(protection);
        when(protectionVolumeDao.listActiveByVolumeId(22L)).thenReturn(List.of(new FtctlProtectionVolumeVO(7L, 21L)));

        assertTrue(policy.isProtectedVolume(23L, 2L));
        assertTrue(assertThrows(CloudRuntimeException.class, () -> policy.checkVolumeOperation(22L, null, "snapshot"))
                .getMessage().startsWith("FT_PROTECTED_VOLUME"));
        protection.setMode("dr");
        assertFalse(policy.isProtectedVolume(22L, null));
    }

    @Test
    public void blocksRegisteredPeerEvenWhenTheStandbyIsNotRunning() {
        when(protectionDao.listActiveByPeerHostId(8L)).thenReturn(List.of(ftProtection()));
        assertTrue(assertThrows(CloudRuntimeException.class, () -> policy.checkHostMaintenance(8L))
                .getMessage().startsWith("FT_PROTECTED_HOST"));
    }

    @Test
    public void blocksRegisteredPrimaryHostAfterTheVmHasLeftItsInventory() {
        when(vmDetailsDao.findResourceIdsByNameAndValueIn(eq(FtctlLifecyclePolicy.REGISTERED_PRIMARY_HOST_DETAIL), any()))
                .thenReturn(List.of(1L));
        when(protectionDao.findActiveByPrimaryVmId(1L)).thenReturn(ftProtection());
        assertTrue(policy.isProtectedHost(7L));
    }

    @Test
    public void blocksTheCurrentHostOfAnFtMemberAndAllowsAnUnrelatedHost() {
        VMInstanceVO vm = mock(VMInstanceVO.class);
        when(vm.getId()).thenReturn(2L);
        when(vmDao.listByHostId(7L)).thenReturn(List.of(vm));
        when(protectionDao.findActiveBySecondaryVmId(2L)).thenReturn(ftProtection());

        assertTrue(policy.isProtectedHost(7L));
        policy.checkHostMaintenance(9L);
    }

    @Test
    public void allowsOnlyAPreparedStandbyHostWithThePrimaryStillRunning() {
        FtctlProtectionVO pair = ftProtection();
        pair.setPeerHostId(8L);
        pair.setSecondaryVmId(2L);
        pair.setActiveSide("primary");
        pair.setAdminState("paused");
        VMInstanceVO primary = mock(VMInstanceVO.class);
        VMInstanceVO secondary = mock(VMInstanceVO.class);
        HostVO source = mock(HostVO.class);
        VMInstanceDetailVO planned = mock(VMInstanceDetailVO.class);
        VMInstanceDetailVO generation = mock(VMInstanceDetailVO.class);
        when(protectionDao.listActiveByPeerHostId(8L)).thenReturn(List.of(pair));
        when(vmDao.findById(1L)).thenReturn(primary);
        when(vmDao.findById(2L)).thenReturn(secondary);
        when(primary.getId()).thenReturn(1L);
        when(primary.getState()).thenReturn(State.Running);
        when(primary.getHostId()).thenReturn(7L);
        when(secondary.getState()).thenReturn(State.Stopped);
        when(hostDao.findById(7L)).thenReturn(source);
        when(source.getStatus()).thenReturn(Status.Up);
        when(vmDetailsDao.findDetail(1L, FtctlLifecyclePolicy.PLANNED_STANDBY_DETAIL)).thenReturn(planned);
        when(vmDetailsDao.findDetail(1L, "ftctl.last.protected.generation")).thenReturn(generation);
        when(planned.getValue()).thenReturn("peer:8:protect-gen");
        when(generation.getValue()).thenReturn("protect-gen");

        pair.setTransportState("mirroring");
        assertThrows(CloudRuntimeException.class, () -> policy.checkPlannedHostMaintenance(8L));
        pair.setTransportState("standby_maintenance");
        policy.checkPlannedHostMaintenance(8L);
        assertThrows(CloudRuntimeException.class, () -> policy.checkHostMaintenance(8L));
        when(generation.getValue()).thenReturn("different-gen");
        assertThrows(CloudRuntimeException.class, () -> policy.checkPlannedHostMaintenance(8L));
    }

    private static FtctlProtectionVO ftProtection() {
        FtctlProtectionVO protection = new FtctlProtectionVO(1L);
        protection.setMode("ft");
        return protection;
    }
}
