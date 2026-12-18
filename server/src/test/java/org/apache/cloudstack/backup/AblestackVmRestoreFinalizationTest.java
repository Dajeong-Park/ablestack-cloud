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
package org.apache.cloudstack.backup;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import java.util.List;
import org.apache.cloudstack.api.response.BackupJobStatusResponse;
import org.apache.cloudstack.backup.dao.BackupOfferingDao;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;
import com.cloud.storage.Volume;
import com.cloud.storage.VolumeVO;
import com.cloud.storage.dao.VolumeDao;
import com.cloud.vm.VMInstanceVO;
import com.cloud.vm.VirtualMachine;

public class AblestackVmRestoreFinalizationTest {
    private final BackupManagerImpl manager = new BackupManagerImpl();
    private final BackupVO backup = mock(BackupVO.class);
    private final BackupOfferingDao offerings = mock(BackupOfferingDao.class);
    private final BackupOfferingVO offering = mock(BackupOfferingVO.class);
    private final VolumeDao volumes = mock(VolumeDao.class);
    private final VMInstanceVO vm = mock(VMInstanceVO.class);
    private final VolumeVO root = mock(VolumeVO.class);

    private BackupJobStatusResponse completed(String provider) {
        ReflectionTestUtils.setField(manager, "backupOfferingDao", offerings);
        ReflectionTestUtils.setField(manager, "volumeDao", volumes);
        when(backup.getDetail(AblestackBackupFrameworkUtils.RESTORE_OPERATION_TYPE_DETAIL))
                .thenReturn(AblestackBackupFrameworkUtils.RESTORE_OPERATION_VM);
        when(offerings.findByIdIncludingRemoved(backup.getBackupOfferingId())).thenReturn(offering);
        when(offering.getProvider()).thenReturn(provider);
        when(vm.getState()).thenReturn(VirtualMachine.State.Stopped);
        when(root.getState()).thenReturn(Volume.State.Ready);
        when(volumes.findIncludingRemovedByInstanceAndType(vm.getId(), null)).thenReturn(List.of(root));
        BackupJobStatusResponse result = new BackupJobStatusResponse();
        result.setState("COMPLETED"); result.setStep("COMPLETED"); result.setProgress(100);
        return result;
    }

    @Test public void allFourProvidersWaitForImportAndCleanupAfterHostCompletion() {
        for (String provider : List.of("ablestack-nas", "ablestack-commvault", "ablestack-netbackup", "ablestack-veeam")) {
            var response = completed(provider);
            when(backup.getDetail(AblestackBackupFrameworkUtils.RESTORE_JOB_ID_DETAIL)).thenReturn("restore-attempt");
            assertTrue(provider, manager.applyRestoreSuccessFinalization(backup, vm, response));
            assertEquals("RUNNING", response.getState());
            assertEquals("FINALIZING", response.getStep());
            assertEquals(Integer.valueOf(95), response.getProgress());
            assertEquals("", response.getCapabilities());
            when(backup.getDetail(AblestackBackupFrameworkUtils.RESTORE_JOB_ID_DETAIL)).thenReturn(null);
            response.setState("COMPLETED");
            assertFalse(provider, manager.applyRestoreSuccessFinalization(backup, vm, response));
            assertEquals("COMPLETED", response.getState());
        }
    }

    @Test public void vmOrVolumeRecoveryAlsoKeepsCompletionPending() {
        var response = completed("ablestack-netbackup");
        when(vm.getState()).thenReturn(VirtualMachine.State.Restoring);
        assertTrue(manager.applyRestoreSuccessFinalization(backup, vm, response));
        when(vm.getState()).thenReturn(VirtualMachine.State.Stopped);
        when(root.getState()).thenReturn(Volume.State.Restoring);
        response.setState("COMPLETED");
        assertTrue(manager.applyRestoreSuccessFinalization(backup, vm, response));
    }

    @Test public void unrelatedOperationsProvidersAndFailuresKeepTheirResults() {
        var response = completed("ablestack-netbackup");
        when(backup.getDetail(AblestackBackupFrameworkUtils.RESTORE_JOB_ID_DETAIL)).thenReturn("restore-attempt");
        for (String operation : List.of(AblestackBackupFrameworkUtils.RESTORE_OPERATION_CREATE_INSTANCE,
                "EXTERNAL_UI")) {
            when(backup.getDetail(AblestackBackupFrameworkUtils.RESTORE_OPERATION_TYPE_DETAIL)).thenReturn(operation);
            assertFalse(manager.applyRestoreSuccessFinalization(backup, vm, response));
        }
        when(backup.getDetail(AblestackBackupFrameworkUtils.RESTORE_OPERATION_TYPE_DETAIL))
                .thenReturn(AblestackBackupFrameworkUtils.RESTORE_OPERATION_VM);
        when(offering.getProvider()).thenReturn("veeam");
        assertFalse(manager.applyRestoreSuccessFinalization(backup, vm, response));
        when(offering.getProvider()).thenReturn("ablestack-netbackup");
        response.setState("FAILED");
        assertFalse(manager.applyRestoreSuccessFinalization(backup, vm, response));
    }
    @Test public void volumeCopyWaitsForManagementAttachment() {
        var response = completed("ablestack-netbackup");
        when(backup.getDetail(AblestackBackupFrameworkUtils.RESTORE_OPERATION_TYPE_DETAIL))
                .thenReturn(AblestackBackupFrameworkUtils.RESTORE_OPERATION_VOLUME_ATTACH);
        when(backup.getDetail(AblestackBackupFrameworkUtils.RESTORE_JOB_ID_DETAIL)).thenReturn("restore-attempt");
        assertTrue(manager.applyRestoreSuccessFinalization(backup, vm, response));
        assertEquals("FINALIZING", response.getStep());
        when(backup.getDetail(AblestackBackupFrameworkUtils.RESTORE_JOB_ID_DETAIL)).thenReturn(null);
        response.setState("COMPLETED");
        assertFalse(manager.applyRestoreSuccessFinalization(backup, vm, response));
    }

}
