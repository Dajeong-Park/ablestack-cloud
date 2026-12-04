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


import org.apache.cloudstack.ha.HAConfig;
import org.apache.cloudstack.ha.HAResource;
import org.apache.cloudstack.ha.HAResourceCounter;
import org.apache.cloudstack.ha.provider.HACheckerException;
import org.apache.cloudstack.ha.provider.HAProvider;
import org.apache.cloudstack.ha.provider.HARecoveryException;

public class RecoveryTask extends BaseHATask {

    public RecoveryTask(final HAResource resource, final HAProvider<HAResource> haProvider, final HAConfig haConfig,
                        final HAProvider.HAProviderConfig haProviderConfig, final ExecutorService executor) {
        super(resource, haProvider, haConfig, haProviderConfig, executor);
    }

    public boolean performAction() throws HACheckerException, HARecoveryException {
        return getHaProvider().recover(getResource());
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
                getHaManager().transitionHAState(HAConfig.Event.RecoveryOperationThresholdExceeded, haConfig);
            }
        }
        getHaProvider().sendAlert(getResource(), HAConfig.HAState.Recovering);
    }
}
