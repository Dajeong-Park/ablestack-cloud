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

package com.cloud.api.query;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.apache.cloudstack.api.response.UserVmResponse;
import org.junit.Before;
import org.junit.Test;

import com.cloud.api.query.vo.UserVmJoinVO;
import com.cloud.user.Account;
import com.cloud.user.AccountManager;
import com.cloud.vm.UserVmVO;
import com.cloud.vm.dao.UserVmDao;
import com.cloud.vm.observation.VmObservationService;

public class VmObservationProjectionTest {
    private final QueryManagerImpl query = new QueryManagerImpl();
    private final VmObservationService observations = mock(VmObservationService.class);
    private final Account account = mock(Account.class);
    private final UserVmResponse shown = new UserVmResponse();
    private final UserVmResponse other = new UserVmResponse();
    private final UserVmJoinVO row = mock(UserVmJoinVO.class);
    private final List<UserVmJoinVO> page = Arrays.asList(row, row);

    @Before
    public void prepare() {
        query.vmObservationService = observations;
        query.accountMgr = mock(AccountManager.class);
        query.userVmDao = mock(UserVmDao.class);
        when(row.getUuid()).thenReturn("shown");
        when(row.getId()).thenReturn(10L);
        when(row.getAccountId()).thenReturn(12L);
        when(observations.isEnabled()).thenReturn(true);
        shown.setId("shown");
        other.setId("foreign");
    }

    @Test
    public void mergesOneSummaryForAuthorizedRowsOnly() {
        Map<Long, Long> owners = Collections.singletonMap(10L, 12L);
        when(observations.listSummaries(owners, false, false)).thenReturn(
                Collections.singletonMap(10L, Collections.singletonMap("decision", "QMP_DEGRADED")));
        query.attachObservationSummaries(page, Arrays.asList(shown, other), null, account, false);
        verify(observations).listSummaries(owners, false, false);
        assertEquals("QMP_DEGRADED", shown.getObservation().get("decision"));
        assertNull(other.getObservation());
        verifyNoInteractions(query.userVmDao);
    }

    @Test
    public void detailChecksCurrentOwnerAndVmAccess() {
        UserVmVO vm = mock(UserVmVO.class);
        when(vm.getUuid()).thenReturn("shown");
        when(vm.getAccountId()).thenReturn(12L);
        when(query.userVmDao.findById(10L)).thenReturn(vm);
        query.attachObservationSummaries(page, Collections.singletonList(shown), 10L, account, true);
        verify(query.accountMgr).checkAccess(account, null, true, vm);
        verify(observations).listSummaries(Collections.singletonMap(10L, 12L), true, true);
    }

    @Test
    public void ownershipChangeInvalidatesTheProjection() {
        UserVmVO vm = mock(UserVmVO.class);
        when(vm.getAccountId()).thenReturn(999L);
        when(query.userVmDao.findById(10L)).thenReturn(vm);
        query.attachObservationSummaries(page, Collections.singletonList(shown), 10L, account, false);
        verifyNoInteractions(query.accountMgr);
        assertNull(shown.getObservation());
    }

    @Test
    public void optionalStoreFailureKeepsVmListAndNeverImpliesHealth() {
        when(observations.listSummaries(Collections.singletonMap(10L, 12L), false, false)).thenThrow(new IllegalStateException());
        query.attachObservationSummaries(page, Collections.singletonList(shown), null, account, false);
        assertEquals(Collections.singletonMap("availability", "UNAVAILABLE"), shown.getObservation());
    }

    @Test
    public void emptyPageDoesNotReadObservationStore() {
        query.attachObservationSummaries(Collections.emptyList(), Collections.emptyList(), null, account, false);
        verifyNoInteractions(observations);
    }
}
