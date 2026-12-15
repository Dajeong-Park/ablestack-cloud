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
package org.apache.cloudstack.vm;

import com.cloud.agent.api.AblestackN2KStatusAnswer;
import com.cloud.agent.api.AblestackV2KStatusAnswer;
import com.cloud.utils.db.Transaction;
import com.cloud.utils.db.TransactionCallback;
import com.cloud.vm.ImportVMTaskEventVO;
import com.cloud.vm.ImportVMTaskVO;
import com.cloud.vm.UserVmVO;
import com.cloud.vm.dao.ImportVMTaskDao;
import com.cloud.vm.dao.ImportVMTaskEventDao;
import com.cloud.vm.dao.UserVmDao;
import org.apache.cloudstack.api.response.ImportVMTaskResponse;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.junit.MockitoJUnitRunner;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.LinkedHashMap;
import java.util.Map;

@RunWith(MockitoJUnitRunner.class)
public class ImportVmTasksManagerImplAblestackTest {

    private ImportVmTasksManagerImpl manager;

    @Mock
    private ImportVMTaskDao importVMTaskDao;
    @Mock
    private ImportVMTaskEventDao importVMTaskEventDao;

    @Mock
    private UserVmDao userVmDao;

    @Before
    public void setUp() {
        manager = new ImportVmTasksManagerImpl();
        ReflectionTestUtils.setField(manager, "importVMTaskDao", importVMTaskDao);
        ReflectionTestUtils.setField(manager, "importVMTaskEventDao", importVMTaskEventDao);
        ReflectionTestUtils.setField(manager, "userVmDao", userVmDao);
    }

    @Test
    public void updateRuntimeStatusPersistsNormalizedFieldsRawStatusAndEventTimeline() {
        ImportVMTaskVO task = new ImportVMTaskVO();
        task.setId(42L);
        task.setCurrentPhase(ImportVmTask.MigrationPhase.Phase1.getValue());
        task.setMigrationState(ImportVmTask.MigrationState.Running.getValue());
        ImportVmTaskStatus status = new ImportVmTaskStatus("phase1", "completed", "phase2-ready",
                "/var/lib/ablestack-n2k/vm/run", "100%");

        manager.updateImportVMTaskRuntimeStatus(task, status, "{\"raw\":true}", "Phase1 completed");

        Assert.assertEquals("phase1", task.getCurrentPhase());
        Assert.assertEquals("completed", task.getMigrationState());
        Assert.assertEquals("phase2-ready", task.getMigrationStep());
        Assert.assertEquals("/var/lib/ablestack-n2k/vm/run", task.getWorkdir());
        Assert.assertEquals("{\"raw\":true}", task.getStatusJson());
        Assert.assertEquals("Phase1 completed", task.getDescription());
        Mockito.verify(importVMTaskDao).update(Mockito.eq(42L), Mockito.same(task));

        ArgumentCaptor<ImportVMTaskEventVO> eventCaptor = ArgumentCaptor.forClass(ImportVMTaskEventVO.class);
        Mockito.verify(importVMTaskEventDao).persist(eventCaptor.capture());
        ImportVMTaskEventVO event = eventCaptor.getValue();
        Assert.assertEquals(42L, event.getTaskId());
        Assert.assertEquals("status", event.getEventType());
        Assert.assertEquals("phase1", event.getPhase());
        Assert.assertEquals("completed", event.getState());
        Assert.assertEquals("phase2-ready", event.getStep());
        Assert.assertEquals("Phase1 completed", event.getMessage());
        Assert.assertNull(event.getPayloadJson());
    }

    @Test
    public void sanitizeEventPayloadMasksSensitiveValuesAndKeepsOperationalContext() {
        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("provider", "nutanix");
        payload.put("password", "super-secret");
        payload.put("apiSecretKey", "api-secret");
        payload.put("usernamehint", "admin");

        @SuppressWarnings("unchecked")
        Map<String, String> sanitized = ReflectionTestUtils.invokeMethod(manager, "sanitizeEventPayload", payload);

        Assert.assertEquals("nutanix", sanitized.get("provider"));
        Assert.assertEquals("******", sanitized.get("password"));
        Assert.assertEquals("******", sanitized.get("apiSecretKey"));
        Assert.assertEquals("admin", sanitized.get("usernamehint"));
    }

    @Test
    public void n2kCutoverDoesNotShowCompletionFromWorkerOrStoredProgressWhileRunning() {
        ImportVMTaskVO task = new ImportVMTaskVO();
        task.setMigrationTool(ImportVmTask.MigrationTool.AblestackN2K.getValue());
        task.setState(ImportVmTask.TaskState.Running);
        task.setCurrentPhase("phase2");
        task.setV2kStep(ImportVmTask.V2KStep.Phase2_In_Progress.name());
        task.setStatusJson("{\"displaystep\":\"Migration Completed\"}");
        AblestackN2KStatusAnswer status = new AblestackN2KStatusAnswer(null, true, "OK", "phase1", "completed",
                "cleanup", "100%", "/workdir", "{}", "ablestack-cloud", null);
        status.setDisplayStep("MIGRATION_COMPLETED");

        ImportVmTaskStatus running = ReflectionTestUtils.invokeMethod(manager, "normalizeN2KStatusForTask", task, status);
        Assert.assertEquals("running", running.getMigrationState());
        Assert.assertEquals("Cutover in progress", running.getDisplayStep());

        ImportVMTaskResponse response = new ImportVMTaskResponse();
        ImportTaskDisplay.applyStoredSyncProgress(response, task);
        Assert.assertEquals("Cutover in progress", response.getDisplayStep());

        status.setDisplayStep("FINAL_SYNC");
        ImportVmTaskStatus syncing = ReflectionTestUtils.invokeMethod(manager, "normalizeN2KStatusForTask", task, status);
        Assert.assertEquals("Final Sync", syncing.getDisplayStep());

        task.setState(ImportVmTask.TaskState.Completed);
        ImportVmTaskStatus completed = ReflectionTestUtils.invokeMethod(manager, "normalizeN2KStatusForTask", task, status);
        Assert.assertEquals("Migration Completed", completed.getDisplayStep());
    }

    @Test
    public void reconcileCompletedN2KCloudTaskLinksOnlyTheExpectedVm() {
        ImportVMTaskVO task = Mockito.mock(ImportVMTaskVO.class);
        Mockito.when(task.getVmId()).thenReturn(null);
        Mockito.when(task.getAccountId()).thenReturn(42L);
        Mockito.when(task.getZoneId()).thenReturn(17L);
        Mockito.when(task.getTargetVMName()).thenReturn("import-target");
        UserVmVO vm = Mockito.mock(UserVmVO.class);
        Mockito.when(vm.getAccountId()).thenReturn(31L, 42L);
        Mockito.when(vm.getDataCenterId()).thenReturn(17L);
        Mockito.when(vm.getDisplayName()).thenReturn("import-target");
        Mockito.when(vm.getId()).thenReturn(52L);
        Mockito.when(userVmDao.findByUuid("vm-uuid")).thenReturn(vm);
        AblestackN2KStatusAnswer status = new AblestackN2KStatusAnswer(null, true, "OK", "phase2", "completed",
                "cutover", "100%", "/workdir", "{}", "ablestack-cloud", "vm-uuid");

        Assert.assertEquals(Boolean.FALSE, ReflectionTestUtils.invokeMethod(manager, "reconcileCompletedN2KCloudTask", task, status));
        Assert.assertEquals(Boolean.TRUE, ReflectionTestUtils.invokeMethod(manager, "reconcileCompletedN2KCloudTask", task, status));
        Mockito.verify(task).setVmId(52L);
        Mockito.verify(task).setState(ImportVmTask.TaskState.Completed);
        Mockito.verify(task).setV2kStep(ImportVmTask.V2KStep.Completed.name());
    }

    @Test
    public void reconcilesFailedV2KPhase2WithTheExistingVmOnlyOnce() {
        ImportVMTaskVO task = failedV2KTask();
        UserVmVO vm = Mockito.mock(UserVmVO.class);
        Mockito.when(vm.getAccountId()).thenReturn(42L);
        Mockito.when(vm.getDataCenterId()).thenReturn(17L);
        Mockito.when(vm.getDisplayName()).thenReturn("import-target");
        Mockito.when(vm.getId()).thenReturn(52L);
        Mockito.when(userVmDao.findByUuid("registered-vm")).thenReturn(vm);
        Mockito.when(importVMTaskDao.lockRow(42L, true)).thenReturn(task);

        try (MockedStatic<Transaction> transactions = Mockito.mockStatic(Transaction.class)) {
            transactions.when(() -> Transaction.execute(Mockito.any(TransactionCallback.class))).thenAnswer(invocation -> {
                TransactionCallback<ImportVMTaskVO> callback = invocation.getArgument(0);
                return callback.doInTransaction(null);
            });
            AblestackV2KStatusAnswer status = v2kCompletion("/v2k/current", true);
            Assert.assertSame(task, ReflectionTestUtils.invokeMethod(manager, "reconcileV2KCloudTask", task, status));
            Assert.assertEquals(Long.valueOf(52L), task.getVmId());
            Assert.assertEquals(ImportVmTask.TaskState.Completed, task.getState());
            Assert.assertEquals(ImportVmTask.V2KStep.Completed.name(), task.getV2kStep());
            Assert.assertEquals("completed", task.getCurrentPhase());
            Assert.assertEquals("completed", task.getMigrationState());
            Assert.assertNull(task.getErrorCode());

            Assert.assertNull(ReflectionTestUtils.invokeMethod(manager, "reconcileV2KCloudTask", task, status));
        }
        Mockito.verify(importVMTaskDao).update(42L, task);
        Mockito.verify(importVMTaskEventDao).persist(Mockito.any(ImportVMTaskEventVO.class));
    }

    @Test
    public void ignoresUnverifiedV2KCompletionAndStatusFromAnotherWorkdir() {
        ImportVMTaskVO task = failedV2KTask();
        Assert.assertNull(ReflectionTestUtils.invokeMethod(manager, "reconcileV2KCloudTask",
                task, v2kCompletion("/v2k/old", true)));
        Assert.assertNull(ReflectionTestUtils.invokeMethod(manager, "reconcileV2KCloudTask",
                task, v2kCompletion("/v2k/current", false)));
        Assert.assertEquals(ImportVmTask.TaskState.Failed, task.getState());
        Mockito.verifyNoInteractions(userVmDao, importVMTaskDao);
    }

    @Test
    public void rejectsRecoveryWhenTheReturnedVmBelongsToAnotherZone() {
        ImportVMTaskVO task = failedV2KTask();
        UserVmVO vm = Mockito.mock(UserVmVO.class);
        Mockito.when(vm.getAccountId()).thenReturn(42L);
        Mockito.when(vm.getDataCenterId()).thenReturn(18L);
        Mockito.when(userVmDao.findByUuid("registered-vm")).thenReturn(vm);
        Mockito.when(importVMTaskDao.lockRow(42L, true)).thenReturn(task);

        try (MockedStatic<Transaction> transactions = Mockito.mockStatic(Transaction.class)) {
            transactions.when(() -> Transaction.execute(Mockito.any(TransactionCallback.class))).thenAnswer(invocation -> {
                TransactionCallback<ImportVMTaskVO> callback = invocation.getArgument(0);
                return callback.doInTransaction(null);
            });
            Assert.assertNull(ReflectionTestUtils.invokeMethod(manager, "reconcileV2KCloudTask",
                    task, v2kCompletion("/v2k/current", true)));
        }
        Assert.assertNull(task.getVmId());
        Assert.assertEquals(ImportVmTask.TaskState.Failed, task.getState());
        Mockito.verify(importVMTaskDao, Mockito.never()).update(Mockito.anyLong(), Mockito.any(ImportVMTaskVO.class));
    }

    private ImportVMTaskVO failedV2KTask() {
        ImportVMTaskVO task = new ImportVMTaskVO();
        task.setId(42L);
        task.setAccountId(42L);
        task.setZoneId(17L);
        task.setConvertHostId(9L);
        task.setTargetVMName("import-target");
        task.setTargetContextJson("{\"guestConfigurationMode\":\"registeronly\"}");
        task.setWorkdir("/v2k/current");
        task.setMigrationTool(ImportVmTask.MigrationTool.AblestackV2K.getValue());
        task.setTargetProvider(ImportVmTask.TargetProvider.Cloud.getValue());
        task.setV2kStep(ImportVmTask.V2KStep.Phase2_In_Progress.name());
        task.setState(ImportVmTask.TaskState.Failed);
        task.setErrorCode("FAILED");
        return task;
    }

    private AblestackV2KStatusAnswer v2kCompletion(String workdir, boolean verified) {
        AblestackV2KStatusAnswer status = new AblestackV2KStatusAnswer(null, true, "OK", "phase2", "done",
                "DONE", "100%", workdir, "ablestack-cloud", "registered-vm");
        status.setCloudCompletionVerified(verified);
        status.setRegistrationOnlyComplete(verified);
        return status;
    }
}
