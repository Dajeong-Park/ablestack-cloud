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

import java.util.Collections;
import java.util.Date;
import java.util.Map;

import org.apache.cloudstack.api.response.dr.DrVmPlanAssociationResponse;
import org.apache.cloudstack.api.response.dr.DrVmProtectionViewResponse;
import org.apache.cloudstack.context.CallContext;
import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.MockitoJUnitRunner;

import com.cloud.dr.dao.DrPlanDao;
import com.cloud.dr.dao.DrPlanRuntimeDao;
import com.cloud.dr.cluster.DrVolumeOperationGuard;
import com.cloud.dr.dao.DrReplicaDao;
import com.cloud.dr.dao.DrRestorePointDao;
import com.cloud.dr.dao.DrRunDao;
import com.cloud.dr.dao.DrSiteDao;
import com.cloud.dr.dao.DrTestSessionDao;
import com.cloud.dr.dao.DrTargetResourceClaimDao;
import com.cloud.exception.PermissionDeniedException;
import com.cloud.storage.dao.VolumeDao;
import com.cloud.user.Account;
import com.cloud.user.AccountManager;
import com.cloud.user.User;
import com.cloud.vm.UserVmVO;
import com.cloud.vm.dao.UserVmDao;
import com.cloud.vm.dao.VMInstanceDetailsDao;

@RunWith(MockitoJUnitRunner.Silent.class)
public class DrVmProtectionViewServiceImplTest {
    private static final long VM_ID = 42L;
    private static final long PLAN_ID = 71L;

    @Mock private UserVmDao userVmDao;
    @Mock private DrPlanDao drPlanDao;
    @Mock private DrReplicaDao drReplicaDao;
    @Mock private DrTestSessionDao drTestSessionDao;
    @Mock private DrPlanRuntimeDao drPlanRuntimeDao;
    @Mock private DrRunDao drRunDao;
    @Mock private DrSiteDao drSiteDao;
    @Mock private AccountManager accountManager;
    @Mock private Account account;
    @Mock private DrRestorePointDao drRestorePointDao;
    @Mock private DrTargetResourceClaimDao drTargetResourceClaimDao;
    @Mock private DrVmOperationPolicy drVmOperationPolicy;
    @Mock private DrVolumeOperationPolicy drVolumeOperationPolicy;
    @Mock private VMInstanceDetailsDao vmDetailsDao;
    @Mock private VolumeDao volumeDao;
    @InjectMocks private DrVmProtectionViewServiceImpl service;

    @Before
    public void registerCaller() {
        CallContext.register(Mockito.mock(User.class), account);
    }

    @After
    public void unregisterCaller() {
        CallContext.unregister();
    }

    @Test
    public void rejectsVmAccessDenialsBeforeReadingPlanData() {
        UserVmVO vm = vm("vm-42", "private");
        Mockito.when(userVmDao.findById(VM_ID)).thenReturn(vm);
        Mockito.doThrow(new PermissionDeniedException("unavailable")).when(accountManager).checkAccess(account, null, true, vm);

        Assert.assertThrows(PermissionDeniedException.class, () -> service.getView(VM_ID));
        Mockito.verifyNoInteractions(drPlanDao, drReplicaDao, vmDetailsDao);
    }

    @Test
    public void showsForeignControllerWithoutLinkingThePlanLocally() {
        UserVmVO vm = vm("vm-42", "remote");
        Mockito.when(userVmDao.findById(VM_ID)).thenReturn(vm);
        Mockito.when(vmDetailsDao.listDetailsKeyPairs(VM_ID)).thenReturn(Map.of(
                DrVolumeOperationGuard.SOURCE_PROTECTION_DETAIL_PREFIX + "286674d7-80e1-418b-8925-4742bad20552",
                DrVolumeOperationGuard.SOURCE_PROTECTION_HELD));

        DrVmPlanAssociationResponse association = service.getView(VM_ID).getAssociations().get(0);
        Assert.assertFalse(association.isLocalPlan());
        Assert.assertEquals("PROTECTED", association.getProtectionState());
        Assert.assertEquals("UNKNOWN", association.getAuthorityRole());
        Assert.assertNull(association.getCheckpointSequence());
    }

    @Test
    public void releasedTargetRequiresCompletedReleaseAndMatchingClaim() {
        UserVmVO vm = vm("vm-42", "retained");
        Mockito.when(userVmDao.findById(VM_ID)).thenReturn(vm);
        DrTargetResourceClaimVO claim = Mockito.mock(DrTargetResourceClaimVO.class);
        Mockito.when(claim.getPlanId()).thenReturn(PLAN_ID);
        Mockito.when(claim.getResourceUuid()).thenReturn("vm-42");
        Mockito.when(drTargetResourceClaimDao.findLatestVmClaim("vm-42")).thenReturn(claim);
        DrPlanVO plan = plan("plan-71", VM_ID + 1, "TARGET");
        Mockito.when(plan.getState()).thenReturn(DrConstants.PLAN_STATE_UNPROTECTED);
        Mockito.when(plan.getAdminState()).thenReturn(DrConstants.ADMIN_STATE_DISABLED);
        Mockito.when(drPlanDao.findById(PLAN_ID)).thenReturn(plan);
        DrRunVO run = new DrRunVO(PLAN_ID, DrConstants.RUN_TYPE_RELEASE);
        run.setState(DrConstants.RUN_STATE_SUCCEEDED);
        run.setCompleted(new Date());
        Mockito.when(drRunDao.findLatestByPlanId(PLAN_ID)).thenReturn(run);

        DrVmPlanAssociationResponse association = service.getView(VM_ID).getAssociations().get(0);
        Assert.assertTrue(association.isLocalPlan());
        Assert.assertEquals("RELEASED", association.getAuthorityRole());
        Assert.assertEquals("RELEASED", association.getProtectionState());
        Assert.assertNull(association.getCheckpointSequence());
        Mockito.verifyNoInteractions(drRestorePointDao);
    }

    @Test
    public void returnsNotManagedHereWithoutRemoteFallback() {
        UserVmVO vm = vm("vm-42", "unprotected");
        Mockito.when(userVmDao.findById(VM_ID)).thenReturn(vm);
        Mockito.when(drPlanDao.listActiveBySourceVmId(VM_ID)).thenReturn(Collections.emptyList());
        Mockito.when(drReplicaDao.listActiveByTargetVmId(VM_ID)).thenReturn(Collections.emptyList());
        Mockito.when(drTestSessionDao.listActiveByTargetVmId(VM_ID)).thenReturn(Collections.emptyList());

        DrVmProtectionViewResponse response = service.getView(VM_ID);

        Assert.assertFalse(response.isConfigured());
        Assert.assertEquals("NOT_MANAGED_HERE", response.getProjectionState());
        Assert.assertTrue(response.getAssociations().isEmpty());
    }

    @Test
    public void resolvesRecoveryTargetByPersistedTargetVmId() {
        UserVmVO viewedVm = vm("target-vm-uuid", "recovery-target");
        DrSiteVO sourceSite = site("source-site", "Source");
        DrSiteVO targetSite = site("target-site", "Target");
        DrPlanVO plan = plan("plan-71", VM_ID + 1, "SOURCE");
        Mockito.when(plan.getSourceExternalRef()).thenReturn("source-vm-uuid");
        Mockito.when(plan.getMappingJson()).thenReturn("{\"sourceVmName\":\"source-vm\"}");
        DrReplicaVO replica = Mockito.mock(DrReplicaVO.class);
        Mockito.when(replica.getPlanId()).thenReturn(PLAN_ID);
        Mockito.when(replica.getTargetVmId()).thenReturn(VM_ID);
        Mockito.when(replica.getState()).thenReturn("TARGET_READY");
        Mockito.when(replica.getPowerState()).thenReturn("STOPPED");

        Mockito.when(userVmDao.findById(VM_ID)).thenReturn(viewedVm);
        Mockito.when(drPlanDao.listActiveBySourceVmId(VM_ID)).thenReturn(Collections.emptyList());
        Mockito.when(drReplicaDao.listActiveByTargetVmId(VM_ID)).thenReturn(Collections.singletonList(replica));
        Mockito.when(drTestSessionDao.listActiveByTargetVmId(VM_ID)).thenReturn(Collections.emptyList());
        Mockito.when(drPlanDao.findById(PLAN_ID)).thenReturn(plan);
        Mockito.when(drPlanRuntimeDao.findByPlanId(PLAN_ID)).thenReturn(null);
        DrRestorePointVO point = Mockito.mock(DrRestorePointVO.class);
        Mockito.when(point.getCheckpointSequence()).thenReturn(12L);
        Mockito.when(drRestorePointDao.findLatestTargetReadyByPlanId(PLAN_ID)).thenReturn(point);
        Mockito.when(drRunDao.findLatestByPlanId(PLAN_ID)).thenReturn(null);
        Mockito.when(drSiteDao.findById(10L)).thenReturn(sourceSite);
        Mockito.when(drSiteDao.findById(20L)).thenReturn(targetSite);

        DrVmProtectionViewResponse response = service.getView(VM_ID);

        Assert.assertTrue(response.isConfigured());
        Assert.assertFalse(response.isRelationConflict());
        Assert.assertEquals(1, response.getAssociations().size());
        DrVmPlanAssociationResponse association = response.getAssociations().get(0);
        Assert.assertEquals("RECOVERY_TARGET", association.getRelationshipRole());
        Assert.assertEquals("STANDBY", association.getAuthorityRole());
        Assert.assertEquals("source-vm-uuid", association.getSourceVmId());
        Assert.assertEquals("target-vm-uuid", association.getTargetVmId());
        Assert.assertEquals("UNKNOWN", association.getProjectionState());
        Assert.assertEquals(Long.valueOf(12L), association.getCheckpointSequence());
        Mockito.verify(userVmDao, Mockito.never()).findById(VM_ID + 1);
    }

    @Test
    public void doesNotUseTargetVmNameAsPersistedSourceName() {
        UserVmVO viewedVm = vm("target-vm-uuid", "recovery-target");
        DrPlanVO plan = plan("plan-71", VM_ID + 1, "SOURCE");
        Mockito.when(plan.getSourceExternalRef()).thenReturn("source-vm-uuid");
        Mockito.when(plan.getMappingJson()).thenReturn("{\"targetVmName\":\"recovery-target\",\"target\":{\"vmName\":\"recovery-target\"}}");
        DrReplicaVO replica = Mockito.mock(DrReplicaVO.class);
        Mockito.when(replica.getPlanId()).thenReturn(PLAN_ID);
        Mockito.when(replica.getTargetVmId()).thenReturn(VM_ID);

        Mockito.when(userVmDao.findById(VM_ID)).thenReturn(viewedVm);
        Mockito.when(drPlanDao.listActiveBySourceVmId(VM_ID)).thenReturn(Collections.emptyList());
        Mockito.when(drReplicaDao.listActiveByTargetVmId(VM_ID)).thenReturn(Collections.singletonList(replica));
        Mockito.when(drTestSessionDao.listActiveByTargetVmId(VM_ID)).thenReturn(Collections.emptyList());
        Mockito.when(drPlanDao.findById(PLAN_ID)).thenReturn(plan);

        DrVmPlanAssociationResponse association = service.getView(VM_ID).getAssociations().get(0);

        Assert.assertEquals("source-vm-uuid", association.getSourceVmName());
        Assert.assertEquals("recovery-target", association.getTargetVmName());
        Mockito.verify(userVmDao, Mockito.never()).findById(VM_ID + 1);
    }

    @Test
    public void reportsConflictingPermanentRelationships() {
        UserVmVO vm = vm("vm-42", "conflicted");
        DrSiteVO sourceSite = site("source-site", "Source");
        DrSiteVO targetSite = site("target-site", "Target");
        DrPlanVO sourcePlan = plan("source-plan", VM_ID, "SOURCE");
        DrPlanVO targetPlan = plan("target-plan", VM_ID + 1, "SOURCE");
        DrReplicaVO targetReplica = Mockito.mock(DrReplicaVO.class);
        Mockito.when(targetReplica.getPlanId()).thenReturn(PLAN_ID);
        Mockito.when(targetReplica.getTargetVmId()).thenReturn(VM_ID);

        Mockito.when(userVmDao.findById(VM_ID)).thenReturn(vm);
        Mockito.when(drPlanDao.listActiveBySourceVmId(VM_ID)).thenReturn(Collections.singletonList(sourcePlan));
        Mockito.when(drReplicaDao.listActiveByTargetVmId(VM_ID)).thenReturn(Collections.singletonList(targetReplica));
        Mockito.when(drTestSessionDao.listActiveByTargetVmId(VM_ID)).thenReturn(Collections.emptyList());
        Mockito.when(drReplicaDao.listActiveByPlanId(PLAN_ID)).thenReturn(Collections.emptyList());
        Mockito.when(drPlanDao.findById(PLAN_ID)).thenReturn(targetPlan);
        Mockito.when(drSiteDao.findById(10L)).thenReturn(sourceSite);
        Mockito.when(drSiteDao.findById(20L)).thenReturn(targetSite);

        DrVmProtectionViewResponse response = service.getView(VM_ID);

        Assert.assertTrue(response.isRelationConflict());
        Assert.assertEquals(2, response.getAssociations().size());
    }

    private UserVmVO vm(String uuid, String name) {
        UserVmVO vm = Mockito.mock(UserVmVO.class);
        Mockito.when(vm.getUuid()).thenReturn(uuid);
        Mockito.when(vm.getId()).thenReturn(VM_ID);
        Mockito.when(vm.getDisplayName()).thenReturn(name);
        return vm;
    }

    private DrPlanVO plan(String uuid, long sourceVmId, String activeSide) {
        DrPlanVO plan = Mockito.mock(DrPlanVO.class);
        Mockito.when(plan.getId()).thenReturn(PLAN_ID);
        Mockito.when(plan.getUuid()).thenReturn(uuid);
        Mockito.when(plan.getName()).thenReturn(uuid);
        Mockito.when(plan.getSourceSiteId()).thenReturn(10L);
        Mockito.when(plan.getTargetSiteId()).thenReturn(20L);
        Mockito.when(plan.getSourceVmId()).thenReturn(sourceVmId);
        Mockito.when(plan.getState()).thenReturn("READY");
        Mockito.when(plan.getActiveSide()).thenReturn(activeSide);
        return plan;
    }

    private DrSiteVO site(String uuid, String name) {
        DrSiteVO site = Mockito.mock(DrSiteVO.class);
        Mockito.when(site.getUuid()).thenReturn(uuid);
        Mockito.when(site.getName()).thenReturn(name);
        return site;
    }
}
