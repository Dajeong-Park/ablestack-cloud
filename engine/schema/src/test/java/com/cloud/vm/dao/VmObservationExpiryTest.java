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

package com.cloud.vm.dao;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.PreparedStatement;
import java.sql.ResultSet;

import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import com.cloud.utils.db.TransactionLegacy;

public class VmObservationExpiryTest {
    @Test
    public void noRangeLockForEmptyHostAndOnlyExpiredUuidsAreLocked() throws Exception {
        TransactionLegacy tx = mock(TransactionLegacy.class);
        PreparedStatement candidates = mock(PreparedStatement.class);
        PreparedStatement recheck = mock(PreparedStatement.class);
        ResultSet empty = mock(ResultSet.class);
        ResultSet one = mock(ResultSet.class);
        String id = "cfcb29d6-6c9c-481f-b923-8586b71c57cb";
        when(one.next()).thenReturn(true, false);
        when(one.getString(1)).thenReturn(id);
        when(tx.prepareStatement(anyString())).thenReturn(candidates, candidates, recheck);
        when(candidates.executeQuery()).thenReturn(empty, one);
        when(recheck.executeQuery()).thenReturn(empty);
        try (MockedStatic<TransactionLegacy> txn = Mockito.mockStatic(TransactionLegacy.class)) {
            txn.when(TransactionLegacy::currentTxn).thenReturn(tx);
            VmObservationDao dao = new VmObservationDao();
            assertTrue(dao.lockExpired(7, 200000, 1000).isEmpty());
            verify(tx, times(1)).prepareStatement(anyString());
            // The VM can migrate after discovery. It must be looked up again on this host.
            assertTrue(dao.lockExpired(7, 201000, 1000).isEmpty());
            ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
            verify(tx, times(3)).prepareStatement(sql.capture());
            assertFalse(sql.getAllValues().get(0).contains("FOR UPDATE"));
            assertTrue(sql.getValue().contains("v.uuid IN (?)"));
            assertTrue(sql.getValue().contains("FOR UPDATE"));
            verify(recheck).setLong(1, 7L);
            verify(recheck).setString(2, id);
        }
    }
}
