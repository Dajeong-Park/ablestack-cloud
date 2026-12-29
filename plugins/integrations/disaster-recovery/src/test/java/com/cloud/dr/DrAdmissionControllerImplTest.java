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

import java.util.Arrays;
import java.util.Collections;
import java.util.Date;

import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;

import org.mockito.Mockito;

import com.cloud.dr.dao.DrResourceLeaseDao;
import com.cloud.dr.dao.DrTestSessionDao;

@RunWith(MockitoJUnitRunner.class)
public class DrAdmissionControllerImplTest {
    @Mock
    private DrResourceLeaseDao drResourceLeaseDao;

    @Mock
    private DrTestSessionDao sessions;

    @InjectMocks
    private DrAdmissionControllerImpl controller;

    @Test
    public void classifiesFullSeedIncrementalAndTransitionWithoutChangingLegacySyncDefault() {
        DrRunVO legacySync = new DrRunVO(1L, DrConstants.RUN_TYPE_SYNC);
        DrRunVO fullReseed = new DrRunVO(1L, DrConstants.RUN_TYPE_SYNC);
        fullReseed.setRequestJson("{\"mode\":\"FULL_RESEED\"}");
        DrRunVO failover = new DrRunVO(1L, DrConstants.RUN_TYPE_FAILOVER);

        Assert.assertEquals("INCREMENTAL", controller.operationClass(legacySync));
        Assert.assertEquals("FULL_SEED", controller.operationClass(fullReseed));
        Assert.assertEquals("TRANSITION", controller.operationClass(failover));
    }

    @Test
    public void usesSeparateBoundedCapacityForEveryOperationClass() {
        Assert.assertEquals(2, controller.limit("FULL_SEED"));
        Assert.assertEquals(4, controller.limit("INCREMENTAL"));
        Assert.assertEquals(1, controller.limit("TRANSITION"));
    }

    @Test
    public void onlyExplicitlyIsolatedSessionsCanShareTransitionSlots() {
        DrRunVO start = new DrRunVO(1L, DrConstants.RUN_TYPE_TEST_FAILOVER);
        DrRunVO cleanup = new DrRunVO(1L, DrConstants.RUN_TYPE_TEST_CLEANUP);
        DrTestSessionVO session = new DrTestSessionVO(1L, 42L, "ACTIVE");
        Assert.assertEquals("TRANSITION", controller.leaseClass(start, "TRANSITION"));
        Mockito.when(sessions.findActiveByRunId(start.getId())).thenReturn(session);
        Mockito.when(sessions.findActiveByPlanId(1L)).thenReturn(session);
        for (String mode : Arrays.asList(null, "UNKNOWN", "PRODUCTION_NETWORK", "ISOLATED_NETWORK", "NIC_DISABLED", "ISOLATED")) {
            session.setNetworkMode(mode);
            boolean isolated = Arrays.asList("ISOLATED_NETWORK", "NIC_DISABLED", "ISOLATED").contains(mode);
            for (DrRunVO run : Arrays.asList(start, cleanup)) {
                Assert.assertEquals(isolated ? run.getRunType() : "TRANSITION", controller.leaseClass(run, "TRANSITION"));
            }
        }
    }

    @Test
    public void exclusiveTransitionsSamePlanAndMixedPhasesStayBlocked() {
        for (String phase : Arrays.asList("TEST_FAILOVER", "TEST_CLEANUP")) {
            DrResourceLeaseVO first = new DrResourceLeaseVO("HOST:1:TRANSITION", phase, 1L, 1L, new Date());
            DrResourceLeaseVO second = new DrResourceLeaseVO("HOST:1:TRANSITION", phase, 2L, 2L, new Date());
            DrResourceLeaseVO third = new DrResourceLeaseVO("HOST:1:TRANSITION", phase, 3L, 3L, new Date());
            Assert.assertTrue(controller.hasCapacity(Arrays.asList(first, second), phase, 3L));
            Assert.assertFalse(controller.hasCapacity(Arrays.asList(first, second, third), phase, 4L));
            Assert.assertFalse(controller.hasCapacity(Collections.singletonList(first), phase, 1L));
            Assert.assertFalse(controller.hasCapacity(Collections.singletonList(first), "TRANSITION", 2L));
            for (String other : Arrays.asList("TRANSITION", "TEST_FAILOVER", "TEST_CLEANUP")) {
                DrResourceLeaseVO lease = new DrResourceLeaseVO("HOST:1:TRANSITION", other, 2L, 2L, new Date());
                Assert.assertEquals(phase.equals(other), controller.hasCapacity(Collections.singletonList(lease), phase, 1L));
            }
        }
    }
}
