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
import java.util.concurrent.TimeUnit;

import javax.inject.Inject;
import javax.inject.Provider;

import org.apache.commons.lang3.StringUtils;

import com.cloud.dr.dao.DrPlanDao;
import com.cloud.dr.dao.DrRestorePointDao;
import com.cloud.dr.dao.DrSiteDao;
import com.cloud.dr.adapter.ftctl.FtctlDrUnifiedActionAdapter;
import com.cloud.dr.health.DrSiteHealthCheckScheduler;
import com.cloud.utils.db.GlobalLock;
import com.cloud.agent.api.FtctlDrReversePreflightAnswer;
import com.cloud.utils.component.ManagerBase;

public class DrFailbackPreflightServiceImpl extends ManagerBase implements DrFailbackPreflightService {
    private static final int FAILED_HEALTH_FRESHNESS_SECONDS = 60;
    private static final int SITE_PROBE_LOCK_WAIT_SECONDS = 1;
    private static final String ERROR_SITE_HEALTH_CHECK_PENDING = "DR_FAILBACK_SITE_HEALTH_CHECK_PENDING";

    @Inject
    private DrSiteService drSiteService;
    @Inject
    private DrPlanDao drPlanDao;
    @Inject
    private DrSiteDao drSiteDao;
    @Inject
    private DrRestorePointDao drRestorePointDao;
    @Inject
    private DrSiteCredentialService drSiteCredentialService;
    @Inject
    private DrSourceIsolationPreflightService drSourceIsolationPreflightService;
    @Inject
    private DrCurrentAuthorityResolver drCurrentAuthorityResolver;
    @Inject
    private Provider<FtctlDrUnifiedActionAdapter> ftctlDrUnifiedActionAdapterProvider;

    @Override
    public DrFailbackPreflightResult validate(long planId) {
        return validate(planId, false);
    }

    @Override
    public DrFailbackPreflightResult validate(long planId, boolean refreshSiteHealth) {
        return validate(drPlanDao.findById(planId), null, refreshSiteHealth);
    }

    @Override
    public DrFailbackPreflightResult validate(DrPlanVO plan) {
        return validate(plan, null);
    }

    @Override
    public DrFailbackPreflightResult validate(DrPlanVO plan, DrRunVO run) {
        return validate(plan, run, false);
    }

    private DrFailbackPreflightResult validate(DrPlanVO plan, DrRunVO run, boolean refreshSiteHealth) {
        if (plan == null || plan.getRemoved() != null) {
            return failure(DrConstants.ERROR_PLAN_NOT_FOUND, "DR plan was not found", null, null, null);
        }

        DrSiteVO activeSite = drSiteDao.findById(plan.getTargetSiteId());
        DrSiteVO destinationSite = drSiteDao.findById(plan.getSourceSiteId());
        DrRestorePointVO checkpoint = drRestorePointDao.findLatestTargetReadyByPlanId(plan.getId());

        DrCurrentAuthorityProjection authority = drCurrentAuthorityResolver.resolve(plan);
        if (authority == null || !authority.isConsistent()
                || !StringUtils.equalsIgnoreCase(DrConstants.AUTHORITY_SIDE_TARGET,
                        authority.getAuthoritySide())) {
            return failure(DrConstants.ERROR_FAILBACK_REQUIRES_TARGET_ACTIVE,
                    "Failback requires committed TARGET authority", activeSite, destinationSite, checkpoint);
        }
        if (activeSite == null || activeSite.getRemoved() != null
                || destinationSite == null || destinationSite.getRemoved() != null) {
            return failure(DrConstants.ERROR_FAILBACK_SITE_NOT_READY,
                    "Both DR sites must still be registered before failback", activeSite, destinationSite, checkpoint);
        }
        long requestedAt = System.currentTimeMillis();
        try {
            DrSiteVO checkedActive = checkSiteIfNeeded(activeSite, refreshSiteHealth, requestedAt);
            if (checkedActive == null) {
                return failure(ERROR_SITE_HEALTH_CHECK_PENDING,
                        "A DR site connectivity check is in progress", activeSite, destinationSite, checkpoint);
            }
            activeSite = checkedActive;
            DrSiteVO checkedDestination = checkSiteIfNeeded(destinationSite, refreshSiteHealth, requestedAt);
            if (checkedDestination == null) {
                return failure(ERROR_SITE_HEALTH_CHECK_PENDING,
                        "A DR site connectivity check is in progress", activeSite, destinationSite, checkpoint);
            }
            destinationSite = checkedDestination;
        } catch (RuntimeException e) {
            logger.warn("Unable to recheck DR site connectivity for failback plan {}", plan.getUuid(), e);
            return failure(DrConstants.ERROR_FAILBACK_SITE_NOT_READY,
                    "Unable to check DR site connectivity", activeSite, destinationSite, checkpoint);
        }
        if (!siteReady(activeSite) || !siteReady(destinationSite)) {
            return failure(DrConstants.ERROR_FAILBACK_SITE_NOT_READY,
                    "Both registered DR sites must be connected before failback", activeSite, destinationSite, checkpoint);
        }
        if (!drSiteCredentialService.hasUsableCredential(activeSite)
                || !drSiteCredentialService.hasUsableCredential(destinationSite)) {
            return failure(DrConstants.ERROR_FAILBACK_CREDENTIAL_NOT_READY,
                    "Both registered DR sites require configured credentials", activeSite, destinationSite, checkpoint);
        }
        if (checkpoint == null || checkpoint.getTargetReadyAt() == null) {
            return failure(DrConstants.ERROR_FAILBACK_CHECKPOINT_NOT_READY,
                    "A durable target-ready checkpoint is required before failback",
                    activeSite, destinationSite, checkpoint);
        }
        DrSourceIsolationPreflightResult transitionPreflight =
                drSourceIsolationPreflightService.validate(plan, run, DrConstants.RUN_TYPE_FAILBACK);
        if (!transitionPreflight.isReady()) {
            return failure(transitionPreflight.getErrorCode(), transitionPreflight.getMessage(),
                    activeSite, destinationSite, checkpoint)
                    .withTransitionPreflight(transitionPreflight)
                    .appendReverseNotRun();
        }
        DrFailbackPreflightResult result = DrFailbackPreflightResult.success(
                activeSite, destinationSite, checkpoint).withTransitionPreflight(transitionPreflight);
        FtctlDrUnifiedActionAdapter adapter = ftctlDrUnifiedActionAdapterProvider != null
                ? ftctlDrUnifiedActionAdapterProvider.get() : null;
        FtctlDrReversePreflightAnswer reverse = adapter != null
                ? adapter.probeReversePreflight(plan, run) : null;
        return result.withReversePreflight(reverse);
    }

    private DrSiteVO checkSiteIfNeeded(DrSiteVO site, boolean refresh, long requestedAt) {
        int interval = siteReady(site)
                ? Math.max(FAILED_HEALTH_FRESHNESS_SECONDS, DrSiteHealthCheckScheduler.DrSiteHealthCheckSchedulerInterval.value())
                : FAILED_HEALTH_FRESHNESS_SECONDS;
        // The stored timestamp has second precision. Share checks started in the same second.
        long cutoff = refresh ? requestedAt - requestedAt % 1000 : requestedAt - TimeUnit.SECONDS.toMillis(interval);
        if (hasRecentHealthCheck(site, cutoff)) {
            return site;
        }
        GlobalLock lock = siteHealthCheckLock(site.getId());
        boolean acquired = false;
        try {
            acquired = lock.lock(SITE_PROBE_LOCK_WAIT_SECONDS);
            if (!acquired) {
                return null;
            }
            DrSiteVO latest = drSiteDao.findById(site.getId());
            if (latest == null || latest.getRemoved() != null || hasRecentHealthCheck(latest, cutoff)) {
                return latest;
            }
            return drSiteService.checkSite(site.getId(), true, DrConstants.HEALTH_TRIGGER_PREFLIGHT, null);
        } finally {
            if (acquired) {
                lock.unlock();
            }
            lock.releaseRef();
        }
    }

    GlobalLock siteHealthCheckLock(long siteId) {
        return GlobalLock.getInternLock("DrFailbackSiteHealth:" + siteId);
    }

    private boolean hasRecentHealthCheck(DrSiteVO site, long cutoff) {
        Date lastChecked = site.getLastChecked();
        return lastChecked != null && lastChecked.getTime() >= cutoff;
    }

    private boolean siteReady(DrSiteVO site) {
        return site != null && site.getRemoved() == null
                && StringUtils.equals(DrConstants.HEALTH_CONNECTED, site.getHealthState());
    }

    private DrFailbackPreflightResult failure(String errorCode, String message,
            DrSiteVO activeSite, DrSiteVO destinationSite, DrRestorePointVO checkpoint) {
        return DrFailbackPreflightResult.failure(errorCode, message, activeSite, destinationSite,
                credentialState(activeSite), credentialState(destinationSite), checkpoint);
    }

    private String credentialState(DrSiteVO site) {
        return site != null && drSiteCredentialService.hasUsableCredential(site)
                ? DrConstants.CREDENTIAL_STATE_CONFIGURED : "MISSING";
    }
}
