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

import javax.inject.Inject;

import org.apache.cloudstack.acl.RoleType;
import org.apache.cloudstack.api.APICommand;
import org.apache.cloudstack.api.ApiErrorCode;
import org.apache.cloudstack.api.BaseCmd;
import org.apache.cloudstack.api.Parameter;
import org.apache.cloudstack.api.ServerApiException;
import org.apache.cloudstack.api.response.dr.DrPlanResponse;
import org.apache.cloudstack.api.response.dr.DrSyncHistoryRetentionResponse;
import org.apache.cloudstack.context.CallContext;

import com.cloud.dr.DrSyncHistoryRetentionService;
import com.cloud.dr.DrSyncHistoryRetentionService.Policy;
import com.cloud.user.Account;

@APICommand(name = ManageDrSyncHistoryRetentionCmd.API_NAME,
        description = "Read or save a DR plan's completed synchronization history retention",
        responseObject = DrSyncHistoryRetentionResponse.class, authorized = {RoleType.Admin})
public class ManageDrSyncHistoryRetentionCmd extends BaseCmd {
    public static final String API_NAME = "manageDrSyncHistoryRetention";

    @Inject private DrSyncHistoryRetentionService retention;

    @Parameter(name = "planid", type = CommandType.UUID, entityType = DrPlanResponse.class, required = true,
            description = "The DR plan ID")
    private Long planId;

    @Parameter(name = "savepolicy", type = CommandType.BOOLEAN, description = "Persist the supplied history retention policy")
    private Boolean savePolicy;

    @Parameter(name = "retentiondays", type = CommandType.INTEGER, description = "Number of days to retain")
    private Integer retentionDays;

    @Parameter(name = "maxentries", type = CommandType.INTEGER, description = "Maximum number of completed entries to retain")
    private Integer maxEntries;

    @Override
    public void execute() {
        Policy policy;
        if (Boolean.TRUE.equals(savePolicy)) {
            if (getHttpMethod() != HTTPMethod.POST || retentionDays == null || maxEntries == null) {
                throw new ServerApiException(ApiErrorCode.PARAM_ERROR, "DR_SYNC_HISTORY_RETENTION_INVALID");
            }
            policy = retention.savePolicy(planId, retentionDays, maxEntries, CallContext.current().getCallingUserId());
        } else {
            if (retentionDays != null || maxEntries != null) {
                throw new ServerApiException(ApiErrorCode.PARAM_ERROR, "DR_SYNC_HISTORY_RETENTION_SAVE_REQUIRED");
            }
            policy = retention.readPolicy(planId);
        }
        DrSyncHistoryRetentionResponse response = new DrSyncHistoryRetentionResponse(policy);
        response.setResponseName("managedrsynchistoryretentionresponse");
        setResponseObject(response);
    }

    @Override
    public long getEntityOwnerId() {
        return Account.ACCOUNT_ID_SYSTEM;
    }
}
