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

package org.apache.cloudstack.framework.jobs.impl;

import com.cloud.network.Network;
import com.cloud.network.dao.NetworkDao;
import com.cloud.network.dao.NetworkVO;
import com.cloud.storage.Volume;
import com.cloud.storage.VolumeVO;
import com.cloud.storage.dao.VolumeDao;
import com.cloud.utils.fsm.NoTransitionException;
import com.cloud.vm.VMInstanceDetailVO;
import com.cloud.vm.VMInstanceVO;
import com.cloud.vm.VirtualMachine;
import com.cloud.vm.VirtualMachineManager;
import com.cloud.vm.VmDetailConstants;
import com.cloud.vm.dao.VMInstanceDao;
import com.cloud.vm.dao.VMInstanceDetailsDao;
import org.apache.cloudstack.api.ApiCommandResourceType;
import org.apache.cloudstack.api.ApiErrorCode;
import org.apache.cloudstack.api.response.ExceptionResponse;
import org.apache.cloudstack.jobs.JobInfo.Status;
import org.apache.cloudstack.engine.orchestration.service.NetworkOrchestrationService;
import org.apache.cloudstack.engine.subsystem.api.storage.VolumeDataFactory;
import org.apache.cloudstack.engine.subsystem.api.storage.VolumeInfo;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.Spy;
import org.mockito.junit.MockitoJUnitRunner;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.when;

@RunWith(MockitoJUnitRunner.class)
public class AsyncJobManagerImplTest {
    @Spy
    @InjectMocks
    AsyncJobManagerImpl asyncJobManager;
    @Mock
    VolumeDataFactory volFactory;
    @Mock
    VMInstanceDao vmInstanceDao;
    @Mock
    VirtualMachineManager virtualMachineManager;
    @Mock
    VMInstanceDetailsDao vmInstanceDetailsDao;
    @Mock
    VolumeDao volumeDao;
    @Mock
    NetworkDao networkDao;
    @Mock
    NetworkOrchestrationService networkOrchestrationService;

    @Test
    public void testCompletedJobPreservesResultAboveTextLimit() {
        AsyncJobVO job = new AsyncJobVO();
        String result = "inventory/" + "a".repeat(70_000);
        asyncJobManager.prepareJobResult(job, Status.SUCCEEDED, 0, result);

        assertEquals(Status.SUCCEEDED, job.getStatus());
        assertEquals(0, job.getResultCode());
        assertEquals(result, job.getResult());
    }

    @Test
    public void testCompletedJobFailsWhenUtf8ResultExceedsMediumTextLimit() {
        AsyncJobVO job = new AsyncJobVO();
        String maxSizeResult = "한".repeat(AsyncJobVO.MAX_RESULT_BYTES / 3);
        asyncJobManager.prepareJobResult(job, Status.SUCCEEDED, 0, maxSizeResult);
        assertEquals(Status.SUCCEEDED, job.getStatus());
        assertEquals(maxSizeResult, job.getResult());

        asyncJobManager.prepareJobResult(job, Status.SUCCEEDED, 0, maxSizeResult + "a");
        assertEquals(Status.FAILED, job.getStatus());
        assertEquals(ApiErrorCode.INTERNAL_ERROR.getHttpCode(), job.getResultCode());
        ExceptionResponse error = (ExceptionResponse) JobSerializerHelper.fromSerializedString(job.getResult());
        assertEquals("Async job result exceeds the maximum stored size", error.getErrorText());
    }

    @Test
    public void testCleanupVolumeResource() {
        AsyncJobVO job = new AsyncJobVO();
        job.setInstanceType(ApiCommandResourceType.Volume.toString());
        job.setInstanceId(1L);
        VolumeInfo volumeInfo = Mockito.mock(VolumeInfo.class);
        when(volFactory.getVolume(Mockito.anyLong())).thenReturn(volumeInfo);
        when(volumeInfo.getState()).thenReturn(Volume.State.Attaching);
        asyncJobManager.cleanupResources(job);
        Mockito.verify(volumeInfo, Mockito.times(1)).stateTransit(Volume.Event.OperationFailed);
    }

    @Test
    public void testCleanupVmResource() throws NoTransitionException {
        AsyncJobVO job = new AsyncJobVO();
        job.setInstanceType(ApiCommandResourceType.VirtualMachine.toString());
        job.setInstanceId(1L);
        VMInstanceVO vmInstanceVO = Mockito.mock(VMInstanceVO.class);
        when(vmInstanceDao.findById(Mockito.anyLong())).thenReturn(vmInstanceVO);
        when(vmInstanceVO.getState()).thenReturn(VirtualMachine.State.Starting);
        when(vmInstanceVO.getHostId()).thenReturn(1L);
        asyncJobManager.cleanupResources(job);
        Mockito.verify(virtualMachineManager, Mockito.times(1)).stateTransitTo(vmInstanceVO, VirtualMachine.Event.OperationFailed, 1L);
    }

    @Test
    public void leavesVmAndVolumesForVerifiedLiveStorageRecovery() {
        AsyncJobVO job = new AsyncJobVO();
        job.setInstanceType(ApiCommandResourceType.VirtualMachine.toString());
        job.setInstanceId(806L);
        VMInstanceVO vm = Mockito.mock(VMInstanceVO.class);
        when(vmInstanceDao.findById(806L)).thenReturn(vm);
        when(vm.getState()).thenReturn(VirtualMachine.State.Migrating);
        when(vmInstanceDetailsDao.findDetail(806L, VmDetailConstants.LIVE_STORAGE_MIGRATION_JOURNAL))
                .thenReturn(Mockito.mock(VMInstanceDetailVO.class));

        asyncJobManager.cleanupResources(job);

        Mockito.verifyNoInteractions(virtualMachineManager, volumeDao, volFactory);
    }

    @Test
    public void leavesDetachedMigrationDestinationForVerifiedLiveStorageRecovery() {
        AsyncJobVO job = new AsyncJobVO();
        job.setInstanceType(ApiCommandResourceType.Volume.toString());
        job.setInstanceId(1942L);
        VolumeInfo volume = Mockito.mock(VolumeInfo.class);
        VolumeVO stagingRecord = Mockito.mock(VolumeVO.class);
        VolumeVO original = Mockito.mock(VolumeVO.class);
        when(volFactory.getVolume(1942L)).thenReturn(volume);
        when(volume.getId()).thenReturn(1942L);
        when(volume.getInstanceId()).thenReturn(null);
        when(volume.getState()).thenReturn(Volume.State.Migrating);
        when(volumeDao.findById(1942L)).thenReturn(stagingRecord);
        when(stagingRecord.getLastId()).thenReturn(1941L);
        when(volumeDao.findById(1941L)).thenReturn(original);
        when(original.getInstanceId()).thenReturn(1340L);
        when(vmInstanceDetailsDao.findDetail(1340L, VmDetailConstants.LIVE_STORAGE_MIGRATION_JOURNAL))
                .thenReturn(Mockito.mock(VMInstanceDetailVO.class));

        asyncJobManager.cleanupResources(job);

        Mockito.verify(volume, Mockito.never()).stateTransit(Mockito.any());
    }

    @Test
    public void testCleanupNetworkResource() throws NoTransitionException {
        AsyncJobVO job = new AsyncJobVO();
        job.setInstanceType(ApiCommandResourceType.Network.toString());
        job.setInstanceId(1L);
        NetworkVO networkVO = Mockito.mock(NetworkVO.class);
        when(networkDao.findById(Mockito.anyLong())).thenReturn(networkVO);
        when(networkVO.getState()).thenReturn(Network.State.Implementing);
        asyncJobManager.cleanupResources(job);
        Mockito.verify(networkOrchestrationService, Mockito.times(1)).stateTransitTo(networkVO,
                Network.Event.OperationFailed);
    }
}
