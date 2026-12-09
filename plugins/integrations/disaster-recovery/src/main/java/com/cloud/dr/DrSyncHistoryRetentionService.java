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

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;

import javax.inject.Inject;

import com.cloud.dr.dao.DrEventDao;
import com.cloud.dr.dao.DrPlanDao;
import com.cloud.exception.InvalidParameterValueException;
import com.cloud.utils.exception.CloudRuntimeException;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

public class DrSyncHistoryRetentionService {
    static final String POLICY_EVENT = "DR_SYNC_HISTORY_RETENTION_POLICY";
    private static final int MAX_RETENTION_DAYS = 36_500;
    private static final int PLAN_LOCK_SECONDS = 2;
    private static final Policy DEFAULT_POLICY = new Policy(1, 1_440);

    @Inject private DrPlanDao plans;
    @Inject private DrEventDao events;

    public static final class Policy {
        private final int days;
        private final int maxEntries;

        private Policy(int days, int maxEntries) {
            if (days < 1 || days > MAX_RETENTION_DAYS || maxEntries < 1) {
                throw new InvalidParameterValueException("DR_SYNC_HISTORY_RETENTION_INVALID");
            }
            this.days = days;
            this.maxEntries = maxEntries;
        }

        public int days() {
            return days;
        }

        public int maxEntries() {
            return maxEntries;
        }

        public Date cutoff(Instant now) {
            return Date.from(now.minus(days, ChronoUnit.DAYS));
        }
    }

    public Policy policyForPlan(long planId) {
        DrEventVO saved = events.findLatestByPlanIdAndEventType(planId, POLICY_EVENT);
        if (saved == null) {
            return DEFAULT_POLICY;
        }
        JsonObject values = JsonParser.parseString(saved.getDetailsJson()).getAsJsonObject();
        return new Policy(values.get("days").getAsInt(), values.get("maxEntries").getAsInt());
    }

    public Policy readPolicy(long planId) {
        requireSupportedPlan(plans.findById(planId));
        return policyForPlan(planId);
    }

    public Policy savePolicy(long planId, int days, int maxEntries, long operatorId) {
        Policy desired = new Policy(days, maxEntries);
        requireSupportedPlan(plans.findById(planId));
        DrPlanVO locked = plans.acquireInLockTable(planId, PLAN_LOCK_SECONDS);
        if (locked == null) {
            throw new CloudRuntimeException("DR_SYNC_HISTORY_RETENTION_BUSY");
        }
        try {
            requireSupportedPlan(locked);
            Policy current = policyForPlan(planId);
            if (desired.days() == current.days() && desired.maxEntries() == current.maxEntries()) {
                return desired;
            }
            JsonObject values = new JsonObject();
            values.addProperty("days", desired.days());
            values.addProperty("maxEntries", desired.maxEntries());
            values.addProperty("operatorId", operatorId);
            DrEventVO event = new DrEventVO(POLICY_EVENT, "INFO", "CLOUD");
            event.setPlanId(planId);
            event.setMessage("Synchronization history retention updated");
            event.setDetailsJson(values.toString());
            if (events.persist(event) == null) {
                throw new CloudRuntimeException("DR_SYNC_HISTORY_RETENTION_SAVE_FAILED");
            }
            return desired;
        } finally {
            plans.releaseFromLockTable(planId);
        }
    }

    private void requireSupportedPlan(DrPlanVO plan) {
        if (plan == null || plan.getRemoved() != null) {
            throw new InvalidParameterValueException("DR_PLAN_NOT_FOUND");
        }
        if (!DrConstants.DIRECTION_KVM_TO_KVM.equalsIgnoreCase(plan.getDirection())) {
            throw new InvalidParameterValueException("DR_SYNC_HISTORY_RETENTION_UNSUPPORTED");
        }
    }
}
