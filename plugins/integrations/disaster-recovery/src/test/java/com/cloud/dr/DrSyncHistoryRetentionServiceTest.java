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
package com.cloud.dr;

import java.lang.reflect.Field;
import java.time.Instant;
import java.util.Date;

import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import com.cloud.dr.dao.DrEventDao;
import com.cloud.dr.dao.DrPlanDao;
import com.cloud.exception.InvalidParameterValueException;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

public class DrSyncHistoryRetentionServiceTest {
    private final DrSyncHistoryRetentionService service = new DrSyncHistoryRetentionService();
    private final DrPlanDao plans = mock(DrPlanDao.class);
    private final DrEventDao events = mock(DrEventDao.class);

    @Before
    public void setup() throws Exception {
        inject("plans", plans);
        inject("events", events);
        DrPlanVO plan = new DrPlanVO("test", 3L, 4L, DrConstants.DIRECTION_KVM_TO_KVM);
        when(plans.findById(1L)).thenReturn(plan);
        when(plans.acquireInLockTable(1L, 2)).thenReturn(plan);
    }

    private void inject(String name, Object value) throws Exception {
        Field field = DrSyncHistoryRetentionService.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(service, value);
    }

    @Test
    public void defaultPolicyUsesOneDayAnd1440Entries() {
        var policy = service.readPolicy(1L);
        assertEquals(1, policy.days());
        assertEquals(1440, policy.maxEntries());
        assertEquals(Date.from(Instant.parse("2026-12-07T10:15:00Z")),
                policy.cutoff(Instant.parse("2026-12-08T10:15:00Z")));
    }

    @Test
    public void savesPlanScopedHistoryPolicyWithItsOwnEvent() {
        when(events.persist(any(DrEventVO.class))).thenAnswer(call -> call.getArgument(0));
        service.savePolicy(1L, 3, 70, 21L);

        ArgumentCaptor<DrEventVO> saved = ArgumentCaptor.forClass(DrEventVO.class);
        verify(events).persist(saved.capture());
        DrEventVO event = saved.getValue();
        assertEquals("DR_SYNC_HISTORY_RETENTION_POLICY", event.getEventType());
        assertEquals(Long.valueOf(1L), event.getPlanId());
        JsonObject data = JsonParser.parseString(event.getDetailsJson()).getAsJsonObject();
        assertEquals(21L, data.get("operatorId").getAsLong());
        when(events.findLatestByPlanIdAndEventType(1L, event.getEventType())).thenReturn(event);

        var persisted = service.policyForPlan(1L);
        assertEquals(3, persisted.days());
        assertEquals(70, persisted.maxEntries());
        assertEquals(1440, service.policyForPlan(2L).maxEntries());
        verify(plans).releaseFromLockTable(1L);
    }

    @Test(expected = InvalidParameterValueException.class)
    public void rejectsNonPositiveRetention() {
        service.savePolicy(1L, 1, 0, 21L);
    }

    @Test(expected = InvalidParameterValueException.class)
    public void rejectsPlansWithoutAnIndependentHistory() {
        when(plans.findById(2L)).thenReturn(new DrPlanVO("other", 3L, 4L, DrConstants.DIRECTION_VMWARE_TO_KVM));
        try {
            service.readPolicy(2L);
        } finally {
            verifyNoInteractions(events);
        }
    }
}
