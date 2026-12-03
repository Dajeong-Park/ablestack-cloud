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

package org.apache.cloudstack.framework.jobs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.function.BooleanSupplier;

import org.apache.cloudstack.framework.jobs.dao.AsyncJobDao;
import org.apache.cloudstack.framework.jobs.impl.AsyncJobVO;
import org.apache.cloudstack.jobs.JobInfo;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.MockitoJUnitRunner;

import com.cloud.utils.db.GlobalLock;
import com.cloud.vm.VmStorageOperationVO;
import com.cloud.vm.VmStorageOperationVO.Kind;
import com.cloud.vm.VmStorageOperationVO.Phase;
import com.cloud.vm.dao.VmStorageOperationDao;

@RunWith(MockitoJUnitRunner.class)
public class VmStorageOperationsTest {
    private static final String OPERATION = "bd8eb212-ce06-4629-81ae-9ef97504f653";

    @Mock
    private AsyncJobDao jobs;
    @Mock
    private VmStorageOperationDao operations;
    @InjectMocks
    private VmStorageOperations tracker;

    @Test
    public void resolvesApiAttemptFromPersistedGenericVmWorkJob() {
        AsyncJobVO work = new AsyncJobVO();
        work.setDispatcher("VmWorkJobDispatcher");
        work.setRelated("45");
        AsyncJobVO api = mock(AsyncJobVO.class);
        when(api.getUuid()).thenReturn(OPERATION);
        when(jobs.findByIdIncludingRemoved(45L)).thenReturn(api);
        when(operations.findByUuid(OPERATION)).thenReturn(operation());

        try (MockedStatic<AsyncJobExecutionContext> context = mockStatic(AsyncJobExecutionContext.class)) {
            context.when(AsyncJobExecutionContext::getCurrent).thenReturn(new AsyncJobExecutionContext(work));
            assertEquals(OPERATION, tracker.currentOperation());
        }
    }

    @Test
    public void queuedCancellationIsIdempotentAndPreventsTheWorkerFromStarting() {
        VmStorageOperationVO row = operation();
        AsyncJobVO api = mock(AsyncJobVO.class);
        GlobalLock lock = mock(GlobalLock.class);
        when(lock.lock(5)).thenReturn(true);
        when(operations.findByUuid(OPERATION)).thenReturn(row);
        when(operations.update(row.getId(), row)).thenReturn(true);
        when(jobs.findByUuidIncludingRemoved(OPERATION)).thenReturn(api);
        when(api.getStatus()).thenReturn(JobInfo.Status.IN_PROGRESS);

        try (MockedStatic<GlobalLock> locks = mockStatic(GlobalLock.class)) {
            locks.when(() -> GlobalLock.getInternLock("vm-storage-operation-" + OPERATION)).thenReturn(lock);
            assertTrue(tracker.requestPreparationCancellation(OPERATION));
            assertEquals(Phase.CANCEL_REQUESTED, row.getPhase());
            assertTrue(tracker.requestPreparationCancellation(OPERATION));
            verify(operations).update(row.getId(), row);
            assertFalse(tracker.begin(OPERATION));
            assertEquals(Phase.CANCELLED, row.getPhase());
            verify(operations, times(2)).update(row.getId(), row);
        }
    }

    @Test
    public void switchAndVerificationDoNotContactTheHostForCancellation() {
        VmStorageOperationVO row = operation();
        row.setPhase(Phase.SWITCHING);
        AsyncJobVO api = mock(AsyncJobVO.class);
        GlobalLock lock = mock(GlobalLock.class);
        when(lock.lock(5)).thenReturn(true);
        when(operations.findByUuid(OPERATION)).thenReturn(row);
        when(jobs.findByUuidIncludingRemoved(OPERATION)).thenReturn(api);
        when(api.getStatus()).thenReturn(JobInfo.Status.IN_PROGRESS);
        BooleanSupplier abort = () -> { throw new AssertionError("An operation that is switching cannot send an abort"); };

        try (MockedStatic<GlobalLock> locks = mockStatic(GlobalLock.class)) {
            locks.when(() -> GlobalLock.getInternLock("vm-storage-operation-" + OPERATION)).thenReturn(lock);
            assertFalse(tracker.requestTransferCancellation(OPERATION, abort));
            row.setPhase(Phase.VERIFYING);
            assertFalse(tracker.requestTransferCancellation(OPERATION, abort));
        }
    }

    private VmStorageOperationVO operation() {
        return new VmStorageOperationVO(OPERATION, 21, 2, 3, 52, Kind.LIVE_STORAGE_MIGRATION, null);
    }
}
