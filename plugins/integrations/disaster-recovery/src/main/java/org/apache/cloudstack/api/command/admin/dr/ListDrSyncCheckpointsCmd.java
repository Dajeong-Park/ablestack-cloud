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
package org.apache.cloudstack.api.command.admin.dr;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import javax.inject.Inject;

import org.apache.cloudstack.acl.RoleType;
import org.apache.cloudstack.api.APICommand;
import org.apache.cloudstack.api.BaseListCmd;
import org.apache.cloudstack.api.Parameter;
import org.apache.cloudstack.api.response.ListResponse;
import org.apache.cloudstack.api.response.dr.DrPlanResponse;
import org.apache.cloudstack.api.response.dr.DrRestorePointResponse;

import com.cloud.dr.DrConstants;
import com.cloud.dr.DrPlanVO;
import com.cloud.dr.DrProjectionService;
import com.cloud.dr.DrSyncCycleVO;
import com.cloud.dr.DrSyncHistoryRetentionService;
import com.cloud.dr.dao.DrPlanDao;
import com.cloud.dr.dao.DrSyncCycleDao;
import com.cloud.dr.DrRestorePointVO;
import com.cloud.dr.response.DrResponseGenerator;
import com.cloud.user.Account;

@APICommand(name = ListDrSyncCheckpointsCmd.APINAME,
        description = "List DR synchronization checkpoints. Checkpoints are continuity evidence and are not point-in-time restore selections.",
        responseObject = DrRestorePointResponse.class, authorized = {RoleType.Admin})
public class ListDrSyncCheckpointsCmd extends BaseListCmd {
    public static final String APINAME = "listDrSyncCheckpoints";

    @Inject
    private DrProjectionService drProjectionService;
    @Inject
    private DrResponseGenerator drResponseGenerator;

    @Inject
    private DrSyncCycleDao syncCycles;
    @Inject
    private DrPlanDao plans;

    @Inject
    private DrSyncHistoryRetentionService syncHistoryRetention;

    @Parameter(name = "planid", type = CommandType.UUID, entityType = DrPlanResponse.class, required = true,
            description = "the DR plan ID")
    private Long planId;

    @Override
    public void execute() {
        List<DrRestorePointResponse> responses = new ArrayList<DrRestorePointResponse>();
        DrPlanVO plan = plans.findById(planId);
        long count;
        if (plan != null && DrConstants.DIRECTION_KVM_TO_KVM.equalsIgnoreCase(plan.getDirection())) {
            var policy = syncHistoryRetention.policyForPlan(planId);
            Date cutoff = policy.cutoff(Instant.now());
            count = Math.min(policy.maxEntries(), syncCycles.countCompletedHistory(planId, cutoff));
            long pageSize = Math.min(getPageSizeVal(), count - getStartIndex());
            if (pageSize > 0) {
                for (DrSyncCycleVO cycle : syncCycles.listCompletedHistory(planId, cutoff, getStartIndex(), pageSize)) {
                    responses.add(drResponseGenerator.createSyncCheckpointResponse(cycle));
                }
            }
        } else {
            for (DrRestorePointVO checkpoint : drProjectionService.listRestorePoints(planId, getStartIndex(), getPageSizeVal())) {
                responses.add(drResponseGenerator.createRestorePointResponse(checkpoint));
            }
            count = drProjectionService.countRestorePoints(planId);
        }
        ListResponse<DrRestorePointResponse> response = new ListResponse<DrRestorePointResponse>();
        response.setResponses(responses, (int) count);
        response.setResponseName(getCommandName());
        setResponseObject(response);
    }

    @Override
    public String getCommandName() {
        return APINAME.toLowerCase() + RESPONSE_SUFFIX;
    }

    @Override
    public long getEntityOwnerId() {
        return Account.ACCOUNT_ID_SYSTEM;
    }
}
