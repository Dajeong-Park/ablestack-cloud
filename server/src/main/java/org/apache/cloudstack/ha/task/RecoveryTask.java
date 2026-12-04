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

package org.apache.cloudstack.ha.task;

import java.util.concurrent.ExecutorService;

import org.apache.cloudstack.api.ApiCommandResourceType;
import org.apache.cloudstack.context.CallContext;
import org.apache.cloudstack.ha.HAConfig;
import org.apache.cloudstack.ha.HAResource;
import org.apache.cloudstack.ha.HAResourceCounter;
import org.apache.cloudstack.ha.provider.HACheckerException;
import org.apache.cloudstack.ha.provider.HAProvider;
import org.apache.cloudstack.ha.provider.HARecoveryException;

import com.cloud.domain.Domain;
import com.cloud.event.ActionEventUtils;
import com.cloud.event.EventTypes;
import com.cloud.host.Host;

public class RecoveryTask extends BaseHATask {

    private volatile String fenceUnavailableReason;

    public RecoveryTask(final HAResource resource, final HAProvider<HAResource> haProvider, final HAConfig haConfig,
                        final HAProvider.HAProviderConfig haProviderConfig, final ExecutorService executor) {
        super(resource, haProvider, haConfig, haProviderConfig, executor);
    }

    public boolean performAction() throws HACheckerException, HARecoveryException {
        final boolean recovered = getHaProvider().recover(getResource());
        if (!recovered) {
            fenceUnavailableReason = getHaProvider().getFenceUnavailableReason(getResource());
        }
        return recovered;
    }

    public void processResult(boolean result, Throwable e) {
        if (!isCurrentResult()) {
            return;
        }
        final HAConfig haConfig = getHaConfig();
        final HAResourceCounter counter = getCounter();
        counter.incrRecoveryCounter();
        counter.resetActivityCounter();

        if (result && e == null) {
            getHaManager().transitionHAState(HAConfig.Event.Recovered, haConfig);
        } else {
            Long maxRecoveryAttempts = (Long) getHaProvider().getConfigValue(HAProvider.HAProviderConfig.MaxRecoveryAttempts, getResource());
            if (maxRecoveryAttempts != null && counter.getRecoveryCounter() >= maxRecoveryAttempts) {
                if (e == null && fenceUnavailableReason != null) {
                    if (getHaManager().transitionHAState(HAConfig.Event.FencingDeferred, haConfig)) {
                        counter.resetRecoveryCounter();
                        counter.resetPowerOffCounter();
                        counter.markResourceDegraded();
                        final String hostLabel = getResource() instanceof Host ? ((Host) getResource()).getName() : String.valueOf(getResource());
                        final String message = String.format(
                                "[HA Fencing Deferred] Transitioned host HA state from: Recovering to: Degraded after activity check failure for host %s (id=%d): %s",
                                hostLabel, haConfig.getResourceId(), fenceUnavailableReason);
                        ActionEventUtils.onActionEvent(CallContext.current().getCallingUserId(), CallContext.current().getCallingAccountId(),
                                Domain.ROOT_DOMAIN, EventTypes.EVENT_HA_STATE_TRANSITION, message, haConfig.getResourceId(), ApiCommandResourceType.Host.toString());
                    }
                    return;
                }
                getHaManager().transitionHAState(HAConfig.Event.RecoveryOperationThresholdExceeded, haConfig);
            }
        }
        getHaProvider().sendAlert(getResource(), HAConfig.HAState.Recovering);
    }
}
