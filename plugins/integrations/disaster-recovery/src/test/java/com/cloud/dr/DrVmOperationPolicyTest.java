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

import java.util.Date;
import java.util.List;

import org.apache.cloudstack.context.CallContext;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import org.springframework.test.util.ReflectionTestUtils;

import com.cloud.dr.cluster.DrVmOperationGuard;
import com.cloud.dr.cluster.DrVmOperationGuard.Operation;
import com.cloud.dr.dao.DrCutoverSessionDao;
import com.cloud.dr.dao.DrPlanDao;
import com.cloud.dr.dao.DrReplicaDao;
import com.cloud.dr.dao.DrRunDao;
import com.cloud.dr.dao.DrTargetResourceClaimDao;
import com.cloud.dr.dao.DrTestSessionDao;
import com.cloud.exception.InvalidParameterValueException;
import com.cloud.user.Account;
import com.cloud.user.User;
import com.cloud.vm.VmWork;
import com.cloud.vm.VmWorkSerializer;
import com.cloud.vm.dao.VMInstanceDetailsDao;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@RunWith(MockitoJUnitRunner.class)
public class DrVmOperationPolicyTest {
    private static final long VM_ID = 61L;
    private static final long PLAN_ID = 7L;
    private static final long RUN_ID = 58L;
    private static final String PLAN_UUID = "b2cf8ed9-386d-4d37-91d1-db51209bcd05";

    @Mock private DrPlanDao planDao;
    @Mock private DrReplicaDao replicaDao;
    @Mock private DrTestSessionDao testSessionDao;
    @Mock private DrTargetResourceClaimDao claimDao;
    @Mock private DrRunDao runDao;
    @Mock private DrCutoverSessionDao cutoverSessionDao;
    @Mock private VMInstanceDetailsDao detailsDao;
    @InjectMocks private DrVmOperationPolicy policy;

    @Before
    public void setUp() {
        User user = mock(User.class);
        Account account = mock(Account.class);
        lenient().when(account.getType()).thenReturn(Account.Type.NORMAL);
        CallContext.register(user, account);
    }

    @After
    public void after() {
        CallContext.unregister();
    }

    @Test
    public void standbyAndPausedTargetAreBlockedAcrossOrdinaryVmChanges() {
        DrPlanVO plan = replicaPlan(DrConstants.AUTHORITY_SIDE_SOURCE);
        for (String state : List.of(DrConstants.PLAN_STATE_READY, DrConstants.PLAN_STATE_PAUSED)) {
            plan.setState(state);
            for (Operation operation : Operation.values()) {
                assertDenied(operation, "PROTECTED_STANDBY");
            }
            assertEquals(Operation.values().length, policy.ordinaryRestrictions(VM_ID).size());
        }
    }

    @Test
    public void operatingTargetMayUsePowerUntilNewRunIsAdmitted() {
        replicaPlan(DrConstants.AUTHORITY_SIDE_TARGET);
        for (Operation operation : List.of(Operation.START, Operation.STOP, Operation.REBOOT)) {
            policy.check(VM_ID, operation, null);
        }
        assertDenied(Operation.DESTROY, "FAILBACK_RESOURCES_PROTECTED");
        when(runDao.findActiveByPlanId(PLAN_ID)).thenReturn(new DrRunVO(PLAN_ID, DrConstants.RUN_TYPE_FAILBACK));
        assertDenied(Operation.STOP, "OPERATION_IN_PROGRESS");
        assertEquals("OPERATION_IN_PROGRESS", policy.ordinaryRestrictions(VM_ID).get("start"));
    }

    @Test
    public void explicitlyReleasedOrUnprotectedVmKeepsGeneralOperations() {
        policy.check(VM_ID, Operation.DESTROY, null);
        assertTrue(policy.ordinaryRestrictions(VM_ID).isEmpty());
        DrPlanVO plan = replicaPlan(DrConstants.AUTHORITY_SIDE_TARGET);
        plan.setState(DrConstants.PLAN_STATE_UNPROTECTED);
        plan.setAdminState(DrConstants.ADMIN_STATE_DISABLED);
        policy.check(VM_ID, Operation.CHANGE_OFFERING, null);
        assertTrue(policy.ordinaryRestrictions(VM_ID).isEmpty());
    }

    @Test
    public void completedReleaseSupportsOldRowsAfterTheReplicaWasRemoved() {
        DrPlanVO plan = plan(DrConstants.AUTHORITY_SIDE_TARGET);
        plan.setState(DrConstants.PLAN_STATE_UNPROTECTED);
        plan.setAdminState(DrConstants.ADMIN_STATE_DISABLED);
        DrTargetResourceClaimVO claim = new DrTargetResourceClaimVO(PLAN_ID, 4L, null, null, "VM", VM_ID, null,
                null, 1L, "VM:" + VM_ID, "target");
        when(claimDao.findActiveByResourceKey("VM:" + VM_ID)).thenReturn(claim);
        DrRunVO release = new DrRunVO(PLAN_ID, DrConstants.RUN_TYPE_RELEASE);
        when(runDao.findLatestByPlanId(PLAN_ID)).thenReturn(release);
        assertDenied(Operation.START, "PROTECTED_STANDBY");
        release.setCompleted(new Date());
        release.setState(DrConstants.RUN_STATE_SUCCEEDED);
        policy.check(VM_ID, Operation.START, null);
        assertTrue(policy.ordinaryRestrictions(VM_ID).isEmpty());
    }

    @Test
    public void activeClaimFailsClosedEvenWhenReplicaProjectionIsMissing() {
        DrTargetResourceClaimVO claim = mock(DrTargetResourceClaimVO.class);
        when(claim.getPlanId()).thenReturn(PLAN_ID);
        when(claimDao.findActiveByResourceKey("VM:" + VM_ID)).thenReturn(claim);

        assertDenied(Operation.START, "OWNERSHIP_NEEDS_RECONCILIATION");
    }

    @Test
    public void testGrantRequiresTheExactRunVmAndOperationAfterQueueSerialization() {
        plan(DrConstants.AUTHORITY_SIDE_SOURCE);
        when(testSessionDao.listActiveByTargetVmId(VM_ID)).thenReturn(List.of(new DrTestSessionVO(PLAN_ID, RUN_ID, DrTestSessionState.ACTIVE)));
        DrRunVO run = mock(DrRunVO.class);
        when(run.getPlanId()).thenReturn(PLAN_ID);
        when(run.getId()).thenReturn(RUN_ID);
        when(run.getRunType()).thenReturn(DrConstants.RUN_TYPE_TEST_FAILOVER);
        when(runDao.findById(RUN_ID)).thenReturn(run);

        assertDenied(Operation.STOP, "ISOLATED_TEST_VM");
        VmWork work;
        try (var scope = DrVmOperationGuard.internal(PLAN_ID, RUN_ID, VM_ID, Operation.START)) {
            assertNull(DrVmOperationGuard.grantFor(VM_ID + 1L));
            work = VmWorkSerializer.deserialize(VmWork.class, VmWorkSerializer.serialize(new VmWork(1L, 1L, VM_ID, "test")));
        }
        assertNull(DrVmOperationGuard.grantFor(VM_ID));
        assertFalse(work.getDrVmGrant().permits(VM_ID, Operation.STOP));
        policy.check(VM_ID, Operation.START, work.getDrVmGrant());

        when(run.getCompleted()).thenReturn(new Date());
        try {
            policy.check(VM_ID, Operation.START, work.getDrVmGrant());
            fail("Completed test run must not authorize queued work");
        } catch (InvalidParameterValueException expected) {
            assertTrue(expected.getMessage().contains("ISOLATED_TEST_VM"));
        }
    }

    @Test
    public void releaseGrantRequiresMatchingRunAndSourceAuthority() {
        DrPlanVO plan = replicaPlan(DrConstants.AUTHORITY_SIDE_SOURCE);
        DrRunVO release = new DrRunVO(PLAN_ID, DrConstants.RUN_TYPE_RELEASE);
        when(runDao.findById(RUN_ID)).thenReturn(release);
        try (var scope = DrVmOperationGuard.internal(PLAN_ID, RUN_ID, VM_ID, Operation.DESTROY)) {
            policy.check(VM_ID, Operation.DESTROY, DrVmOperationGuard.grantFor(VM_ID));
            plan.setActiveSide(DrConstants.AUTHORITY_SIDE_TARGET);
            try {
                policy.check(VM_ID, Operation.DESTROY, DrVmOperationGuard.grantFor(VM_ID));
                fail("Release must preserve the operating target");
            } catch (InvalidParameterValueException expected) {
                assertTrue(expected.getMessage().contains("FAILBACK_RESOURCES_PROTECTED"));
            }
        }
    }

    private DrPlanVO replicaPlan(String side) {
        when(replicaDao.listActiveByTargetVmId(VM_ID)).thenReturn(List.of(new DrReplicaVO(PLAN_ID, 2L)));
        return plan(side);
    }

    private DrPlanVO plan(String side) {
        DrPlanVO plan = new DrPlanVO("VM guard test plan", 1L, 2L, DrConstants.DIRECTION_KVM_TO_KVM);
        ReflectionTestUtils.setField(plan, "id", PLAN_ID);
        ReflectionTestUtils.setField(plan, "uuid", PLAN_UUID);
        plan.setActiveSide(side);
        plan.setState(DrConstants.PLAN_STATE_READY);
        when(planDao.findById(PLAN_ID)).thenReturn(plan);
        return plan;
    }

    private void assertDenied(Operation operation, String reason) {
        try {
            policy.check(VM_ID, operation, null);
            fail("Expected operation to be blocked: " + operation);
        } catch (InvalidParameterValueException expected) {
            assertTrue(expected.getMessage().contains("DR_VM_OPERATION_BLOCKED"));
            assertTrue(expected.getMessage().contains(reason));
            assertFalse(expected.getMessage().contains(PLAN_UUID));
        }
    }
}
