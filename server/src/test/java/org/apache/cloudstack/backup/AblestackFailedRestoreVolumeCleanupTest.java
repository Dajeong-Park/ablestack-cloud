// Licensed to the Apache Software Foundation (ASF) under one
// or more contributor license agreements. See the NOTICE file
// distributed with this work for additional information
// regarding copyright ownership. The ASF licenses this file
// to you under the Apache License, Version 2.0 (the
// "License"); you may not use this file except in compliance
// with the License. You may obtain a copy of the License at
//
// http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing,
// software distributed under the License is distributed on an
// "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
// KIND, either express or implied. See the License for the
// specific language governing permissions and limitations
// under the License.
package org.apache.cloudstack.backup;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.cloud.storage.Volume;
import com.cloud.storage.VolumeApiService;
import com.cloud.storage.VolumeVO;
import com.cloud.storage.dao.VolumeDao;
import com.cloud.user.AccountVO;
import com.cloud.user.dao.AccountDao;
import com.google.gson.Gson;
import org.apache.cloudstack.backup.dao.BackupDao;
import org.apache.cloudstack.backup.dao.BackupDetailsDao;
import org.apache.cloudstack.context.CallContext;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.InOrder;
import org.mockito.MockedStatic;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

public class AblestackFailedRestoreVolumeCleanupTest {
    private final BackupManagerImpl manager = new BackupManagerImpl();
    private final BackupVO backup = mock(BackupVO.class);
    private final BackupDetailsDao details = mock(BackupDetailsDao.class);
    private final VolumeDao volumes = mock(VolumeDao.class);
    private final VolumeVO volume = mock(VolumeVO.class);
    private final VolumeApiService api = mock(VolumeApiService.class);
    private final Map<String, String> values = new HashMap<>();
    private final Gson gson = new Gson();
    private ThirdPartyBackupRestore.Operation operation;
    private MockedStatic<CallContext> contexts;

    @Before public void setup() throws Exception {
        contexts = mockStatic(CallContext.class);
        contexts.when(CallContext::current).thenReturn(null);
        ReflectionTestUtils.setField(manager, "backupDao", mock(BackupDao.class));
        ReflectionTestUtils.setField(manager, "backupDetailsDao", details);
        ReflectionTestUtils.setField(manager, "volumeDao", volumes);
        ReflectionTestUtils.setField(manager, "volumeApiService", api);
        AccountDao accounts = mock(AccountDao.class);
        when(accounts.findById(2L)).thenReturn(mock(AccountVO.class));
        ReflectionTestUtils.setField(manager, "accountDao", accounts);
        when(backup.getId()).thenReturn(6L);
        when(backup.getUuid()).thenReturn("point");
        when(backup.getAccountId()).thenReturn(2L);
        when(backup.getDomainId()).thenReturn(1L);
        when(backup.getZoneId()).thenReturn(1L);
        when(backup.getDetail(any())).thenAnswer(call -> values.get(call.getArgument(0)));
        when(volume.getId()).thenReturn(72L);
        when(volume.getUuid()).thenReturn("owned-copy");
        when(volume.getInstanceId()).thenReturn(null);
        when(volume.getVolumeType()).thenReturn(Volume.Type.DATADISK);
        when(volume.getAccountId()).thenReturn(2L);
        when(volume.getDomainId()).thenReturn(1L);
        when(volume.getDataCenterId()).thenReturn(1L);
        when(volume.getState()).thenReturn(Volume.State.Copying);
        when(volumes.findByUuid("owned-copy")).thenReturn(volume);
        when(api.stateTransitTo(volume, Volume.Event.OperationFailed)).thenReturn(true);
        when(api.deleteVolume(eq(72L), any())).thenReturn(true);

        var manifest = ThirdPartyBackupManifest.create("ablestack-netbackup", "point", "source-vm", "checkpoint",
                "FULL", "host", "/stage/point", "QCOW2", List.of(new Backup.VolumeInfo("source-data",
                "data.qcow2", Volume.Type.DATADISK, 1073741824L, 1L, null, null, null)), null, null);
        var plan = new ThirdPartyBackupRestore.Plan();
        plan.jobId = "attempt"; plan.targetVmName = "target-vm";
        plan.manifest = manifest; plan.volumeUuids = List.of("source-data");
        operation = new ThirdPartyBackupRestore.Operation(); operation.plan = plan;
        var result = new ThirdPartyBackupRestore.VmResult();
        result.jobId = "attempt"; result.sourceBackupUuid = "point";
        result.provider = "ablestack-netbackup"; result.targetVmName = "target-vm";
        result.transactionId = "transaction"; result.revision = 2; result.updatedAt = 2;
        result.phase = "ROLLED_BACK"; result.outcome = "ROLLED_BACK";
        result.rolledBackAt = 1; result.primaryCleanupState = "COMPLETED"; result.primaryCleanupCompletedAt = 2;
        var copy = new ThirdPartyBackupRestore.VmVolumeResult();
        copy.volumeUuid = "source-data"; copy.poolUuid = "pool"; copy.destination = "/pool/owned-copy";
        copy.hadOriginal = false; copy.rollbackState = "ROLLED_BACK"; copy.cleanupState = "COMPLETED"; copy.cleanedAt = 2;
        result.volumes.add(copy); operation.vmResult = result;
        values.put(ThirdPartyBackupRestore.PLAN_KEY, gson.toJson(plan));
        values.put(ThirdPartyBackupRestore.CLEANUP_STATE_KEY, "COMPLETED");
        values.put(AblestackBackupFrameworkUtils.RESTORE_TARGET_VOLUME_UUID_DETAIL, "owned-copy");
        values.put(AblestackBackupFrameworkUtils.RESTORE_OPERATION_TYPE_DETAIL, AblestackBackupFrameworkUtils.RESTORE_OPERATION_VOLUME_ATTACH);
        values.put(AblestackBackupFrameworkUtils.RESTORE_JOB_STATE_DETAIL, "FAILED");
        when(details.findDetail(6L, ThirdPartyBackupRestore.operationKey("attempt"))).thenAnswer(call ->
                new BackupDetailVO(6L, ThirdPartyBackupRestore.operationKey("attempt"), gson.toJson(operation), false));
    }

    @After public void closeContext() { contexts.close(); }

    private boolean cleanup() {
        return ReflectionTestUtils.invokeMethod(manager, "cleanupRestoredVolumeAfterAttachFailure", "owned-copy", backup);
    }

    @Test public void rolledBackCopyUsesFailureTransitionBeforeNormalDeleteForAllProviders() throws Exception {
        for (String provider : List.of("ablestack-nas", "ablestack-commvault", "ablestack-netbackup", "ablestack-veeam")) {
            operation.plan.manifest.setProvider(provider);
            operation.vmResult.provider = provider;
            values.put(ThirdPartyBackupRestore.PLAN_KEY, gson.toJson(operation.plan));
            assertTrue(provider, cleanup());
        }
        InOrder order = inOrder(api);
        for (int i = 0; i < 4; i++) {
            order.verify(api).stateTransitTo(volume, Volume.Event.OperationFailed);
            order.verify(api).deleteVolume(eq(72L), any());
        }
    }

    @Test public void failedDeleteRemainsPending() throws Exception {
        when(api.deleteVolume(eq(72L), any())).thenReturn(false);
        assertFalse(cleanup());
    }

    @Test public void unconfirmedOrForeignCopiesAreRetained() {
        values.put(ThirdPartyBackupRestore.CLEANUP_STATE_KEY, "WAITING"); assertFalse(cleanup());
        values.put(ThirdPartyBackupRestore.CLEANUP_STATE_KEY, "COMPLETED");
        operation.vmResult.primaryCleanupState = "WAITING"; assertFalse(cleanup());
        operation.vmResult.primaryCleanupState = "COMPLETED";
        operation.vmResult.volumes.get(0).hadOriginal = true; assertFalse(cleanup());
        operation.vmResult.volumes.get(0).hadOriginal = false;
        operation.vmResult.volumes.get(0).destination = "/pool/foreign-copy"; assertFalse(cleanup());
        operation.vmResult.volumes.get(0).destination = "/pool/owned-copy";
        operation.vmResult.jobId = "another-attempt"; assertFalse(cleanup());
        operation.vmResult.jobId = "attempt";
        when(volume.getInstanceId()).thenReturn(99L); assertFalse(cleanup());
        when(volume.getInstanceId()).thenReturn(null);
        when(volume.getAccountId()).thenReturn(88L); assertFalse(cleanup());
        verifyNoInteractions(api);
    }

    @Test public void retryCleansOldFailedCopyBeforeReplacingAttemptMetadata() {
        ReflectionTestUtils.invokeMethod(manager, "cleanupPreviousFailedRestoreAttachment", backup);
        verify(api).deleteVolume(eq(72L), any());
        verify(details, never()).addDetail(eq(6L), any(), any(), eq(false));
    }
}
