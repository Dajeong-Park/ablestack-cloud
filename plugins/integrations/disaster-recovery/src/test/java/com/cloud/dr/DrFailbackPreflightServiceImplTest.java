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

import javax.inject.Provider;

import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.Spy;
import org.springframework.test.util.ReflectionTestUtils;
import org.mockito.junit.MockitoJUnitRunner;

import com.cloud.dr.dao.DrPlanDao;
import com.cloud.dr.dao.DrRestorePointDao;
import com.cloud.dr.dao.DrSiteDao;
import com.cloud.dr.adapter.ftctl.FtctlDrUnifiedActionAdapter;
import com.cloud.agent.api.FtctlDrReversePreflightAnswer;
import com.cloud.utils.db.GlobalLock;

@RunWith(MockitoJUnitRunner.class)
public class DrFailbackPreflightServiceImplTest {
    @Mock private DrPlanDao drPlanDao;
    @Mock private DrSiteDao drSiteDao;
    @Mock private DrSiteService drSiteService;
    @Mock private DrRestorePointDao drRestorePointDao;
    @Mock private DrSiteCredentialService drSiteCredentialService;
    @Mock private DrSourceIsolationPreflightService drSourceIsolationPreflightService;
    @Mock private DrCurrentAuthorityResolver drCurrentAuthorityResolver;
    @Mock private Provider<FtctlDrUnifiedActionAdapter> ftctlDrUnifiedActionAdapterProvider;
    @Mock private FtctlDrUnifiedActionAdapter ftctlDrUnifiedActionAdapter;
    @Mock private FtctlDrReversePreflightAnswer reversePreflightAnswer;

    @Spy
    @InjectMocks
    private DrFailbackPreflightServiceImpl service;

    private DrPlanVO plan;
    private DrSiteVO sourceSite;
    private DrSiteVO targetSite;
    private DrRestorePointVO checkpoint;

    @Before
    public void setUp() {
        plan = new DrPlanVO("failback-plan", 1L, 2L, DrConstants.DIRECTION_VMWARE_TO_KVM);
        plan.setState(DrConstants.PLAN_STATE_FAILED_OVER);
        plan.setActiveSide("TARGET");
        sourceSite = site("source-vcenter", "VMWARE_DIRECT", DrConstants.HYPERVISOR_TYPE_VMWARE);
        targetSite = site("target-mold", "MOLD_KVM", DrConstants.HYPERVISOR_TYPE_KVM);
        ReflectionTestUtils.setField(sourceSite, "id", 1L);
        ReflectionTestUtils.setField(targetSite, "id", 2L);
        checkpoint = new DrRestorePointVO(plan.getId(), "FTCTL_DR_CHECKPOINT");
        checkpoint.setTargetReadyAt(new Date());

        Mockito.when(drPlanDao.findById(plan.getId())).thenReturn(plan);
        Mockito.when(drSiteDao.findById(1L)).thenReturn(sourceSite);
        Mockito.when(drSiteDao.findById(2L)).thenReturn(targetSite);
        Mockito.when(drRestorePointDao.findLatestTargetReadyByPlanId(plan.getId())).thenReturn(checkpoint);
        Mockito.when(drSiteCredentialService.hasUsableCredential(sourceSite)).thenReturn(true);
        Mockito.when(drSiteCredentialService.hasUsableCredential(targetSite)).thenReturn(true);
        Mockito.when(drCurrentAuthorityResolver.resolve(plan)).thenReturn(authority("TARGET", true));
        Mockito.when(drSourceIsolationPreflightService.validate(
                Mockito.eq(plan), Mockito.isNull(), Mockito.eq(DrConstants.RUN_TYPE_FAILBACK)))
                .thenReturn(DrSourceIsolationPreflightResult.success(
                        DrConstants.RUN_TYPE_FAILBACK, 3L, "ACKNOWLEDGED",
                        "POWERED_OFF", "POWERED_ON", "{\"ready\":true}"));
        Mockito.when(ftctlDrUnifiedActionAdapterProvider.get()).thenReturn(ftctlDrUnifiedActionAdapter);
        Mockito.when(ftctlDrUnifiedActionAdapter.probeReversePreflight(plan, null))
                .thenReturn(reversePreflightAnswer);
        Mockito.when(reversePreflightAnswer.getResult()).thenReturn(true);
        Mockito.when(reversePreflightAnswer.getReady()).thenReturn(Boolean.TRUE);
        Mockito.when(reversePreflightAnswer.getOperationIntent()).thenReturn("FAILBACK_FINAL");
        Mockito.when(reversePreflightAnswer.getRequestedMode()).thenReturn("AUTO");
        Mockito.when(reversePreflightAnswer.getEffectiveMode()).thenReturn("FULL_REVERSE_SEED");
        Mockito.when(reversePreflightAnswer.getStatusEvidenceContractVersion()).thenReturn(1);
        Mockito.when(reversePreflightAnswer.getStatusEvidencePublicationReady()).thenReturn(Boolean.TRUE);
    }

    @Test
    public void derivesFailbackRouteFromRegisteredSites() {
        DrFailbackPreflightResult result = service.validate(plan.getId());

        Assert.assertTrue(result.isReady());
        Assert.assertSame(targetSite, result.getActiveSite());
        Assert.assertSame(sourceSite, result.getDestinationSite());
        Assert.assertSame(checkpoint, result.getCheckpoint());
    }

    @Test
    public void rejectsFailbackWhenTargetAuthorityIsNotCommitted() {
        plan.setActiveSide("SOURCE");
        Mockito.when(drCurrentAuthorityResolver.resolve(plan)).thenReturn(authority("SOURCE", true));

        DrFailbackPreflightResult result = service.validate(plan);

        Assert.assertFalse(result.isReady());
        Assert.assertEquals(DrConstants.ERROR_FAILBACK_REQUIRES_TARGET_ACTIVE, result.getErrorCode());
    }

    @Test
    public void acceptsRetryWhenFailedOperationRetainsCommittedTargetAuthority() {
        plan.setState(DrConstants.PLAN_STATE_ERROR);

        DrFailbackPreflightResult result = service.validate(plan);

        Assert.assertTrue(result.isReady());
        Assert.assertSame(targetSite, result.getActiveSite());
    }

    @Test
    public void rejectsFailbackWhenDestinationCredentialIsMissing() {
        Mockito.when(drSiteCredentialService.hasUsableCredential(sourceSite)).thenReturn(false);

        DrFailbackPreflightResult result = service.validate(plan);

        Assert.assertFalse(result.isReady());
        Assert.assertEquals(DrConstants.ERROR_FAILBACK_CREDENTIAL_NOT_READY, result.getErrorCode());
        Assert.assertEquals("MISSING", result.getDestinationCredentialState());
    }

    @Test
    public void propagatesInternalSourceIsolationFailure() {
        Mockito.when(drSourceIsolationPreflightService.validate(
                Mockito.eq(plan), Mockito.isNull(), Mockito.eq(DrConstants.RUN_TYPE_FAILBACK)))
                .thenReturn(DrSourceIsolationPreflightResult.failure(
                        DrConstants.ERROR_SOURCE_ISOLATION_NOT_READY,
                        "Source site is not isolated", DrConstants.RUN_TYPE_FAILBACK,
                        3L, "PENDING", "POWERED_ON", "POWERED_ON", null));

        DrFailbackPreflightResult result = service.validate(plan);

        Assert.assertFalse(result.isReady());
        Assert.assertEquals(DrConstants.ERROR_SOURCE_ISOLATION_NOT_READY, result.getErrorCode());
        Assert.assertNotNull(result.getTransitionPreflight());
    }

    @Test
    public void blocksFailbackWhenHostCannotPublishDurableEvidence() {
        Mockito.when(reversePreflightAnswer.getStatusEvidencePublicationReady()).thenReturn(Boolean.FALSE);

        DrFailbackPreflightResult result = service.validate(plan);

        Assert.assertFalse(result.isReady());
        Assert.assertEquals("DR_FAILBACK_DATA_EVIDENCE_CONTRACT_UNSUPPORTED", result.getErrorCode());
        Assert.assertEquals("REVERSE_DATA", result.getFailureStage());
    }

    @Test
    public void rechecksAnExpiredDisconnectedSiteAndPreservesWriteReadinessChecks() {
        sourceSite.setHealthState(DrConstants.HEALTH_DISCONNECTED);
        sourceSite.setLastChecked(new Date(System.currentTimeMillis() - 180_000));
        GlobalLock lock = prepareSiteLock(true);
        Mockito.when(drSiteService.checkSite(1L, true, DrConstants.HEALTH_TRIGGER_PREFLIGHT, null)).thenAnswer(invocation -> {
            sourceSite.setHealthState(DrConstants.HEALTH_CONNECTED);
            sourceSite.setLastChecked(new Date());
            return sourceSite;
        });

        DrFailbackPreflightResult result = service.validate(plan);

        Assert.assertTrue(result.isReady());
        Mockito.verify(drSiteService).checkSite(1L, true, DrConstants.HEALTH_TRIGGER_PREFLIGHT, null);
        Mockito.verify(ftctlDrUnifiedActionAdapter).probeReversePreflight(plan, null);
        Mockito.verify(lock).unlock();
        Mockito.verify(lock).releaseRef();
    }

    @Test
    public void recheckStillBlocksWhenTheSiteRemainsDisconnected() {
        sourceSite.setHealthState(DrConstants.HEALTH_DISCONNECTED);
        sourceSite.setLastChecked(new Date(System.currentTimeMillis() - 20_000));
        targetSite.setLastChecked(new Date(System.currentTimeMillis() + 2_000));

        Assert.assertEquals(DrConstants.ERROR_FAILBACK_SITE_NOT_READY, service.validate(plan).getErrorCode());
        Mockito.verifyNoInteractions(drSiteService);
        prepareSiteLock(true);
        Mockito.when(drSiteService.checkSite(1L, true, DrConstants.HEALTH_TRIGGER_PREFLIGHT, null)).thenAnswer(invocation -> {
            sourceSite.setLastChecked(new Date());
            return sourceSite;
        });

        DrFailbackPreflightResult refreshed = service.validate(plan.getId(), true);
        Assert.assertFalse(refreshed.isReady());
        Assert.assertEquals(DrConstants.ERROR_FAILBACK_SITE_NOT_READY, refreshed.getErrorCode());
        Mockito.verify(drSiteService).checkSite(1L, true, DrConstants.HEALTH_TRIGGER_PREFLIGHT, null);
        Mockito.verifyNoInteractions(ftctlDrUnifiedActionAdapter);
    }

    @Test
    public void usesTheCheckPublishedByAnotherConcurrentRequest() {
        DrSiteVO previous = site("same-source", "VMWARE_DIRECT", DrConstants.HYPERVISOR_TYPE_VMWARE);
        ReflectionTestUtils.setField(previous, "id", 1L);
        previous.setHealthState(DrConstants.HEALTH_DISCONNECTED);
        previous.setLastChecked(new Date(System.currentTimeMillis() - 180_000));
        Mockito.when(drSiteDao.findById(1L)).thenReturn(previous, sourceSite);
        GlobalLock lock = prepareSiteLock(true);

        Assert.assertTrue(service.validate(plan).isReady());
        Mockito.verifyNoInteractions(drSiteService);
        Mockito.verify(lock).unlock();
    }

    @Test
    public void returnsARecheckPendingReasonWithoutLaunchingASecondProbe() {
        sourceSite.setHealthState(DrConstants.HEALTH_DISCONNECTED);
        sourceSite.setLastChecked(new Date(System.currentTimeMillis() - 180_000));
        GlobalLock lock = prepareSiteLock(false);

        DrFailbackPreflightResult result = service.validate(plan);

        Assert.assertFalse(result.isReady());
        Assert.assertEquals("DR_FAILBACK_SITE_HEALTH_CHECK_PENDING", result.getErrorCode());
        Mockito.verifyNoInteractions(drSiteService, ftctlDrUnifiedActionAdapter);
        Mockito.verify(lock, Mockito.never()).unlock();
        Mockito.verify(lock).releaseRef();
    }

    private GlobalLock prepareSiteLock(boolean acquired) {
        GlobalLock lock = Mockito.mock(GlobalLock.class);
        Mockito.doReturn(lock).when(service).siteHealthCheckLock(1L);
        Mockito.when(lock.lock(1)).thenReturn(acquired);
        return lock;
    }

    private DrSiteVO site(String name, String siteType, String hypervisorType) {
        DrSiteVO site = new DrSiteVO(name, siteType, hypervisorType);
        site.setHealthState(DrConstants.HEALTH_CONNECTED);
        site.setLastChecked(new Date());
        return site;
    }

    private DrCurrentAuthorityProjection authority(String side, boolean consistent) {
        return new DrCurrentAuthorityProjection(side, "FAILED_OVER_UNPROTECTED", 3L,
                consistent, null, null, null);
    }
}
