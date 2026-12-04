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
package org.apache.cloudstack.api.command.admin.vm;

import java.util.HashMap;
import java.util.Map;

import org.apache.cloudstack.acl.RoleType;
import org.apache.cloudstack.api.APICommand;
import org.apache.cloudstack.api.ApiConstants;
import org.apache.cloudstack.api.BaseCmd;
import org.apache.cloudstack.api.Parameter;
import org.apache.cloudstack.api.command.admin.AdminCmd;
import org.apache.cloudstack.api.response.HostResponse;
import org.apache.cloudstack.api.response.LiveVmStorageMigrationPlanResponse;
import org.apache.cloudstack.api.response.UserVmResponse;

import com.cloud.exception.InvalidParameterValueException;
import com.cloud.user.Account;

@APICommand(name = "getLiveVmStorageMigrationPlan", responseObject = LiveVmStorageMigrationPlanResponse.class,
        description = "Checks the host and volume placement for live migration without changing the virtual machine",
        since = "4.23.0", requestHasSensitiveInfo = false, responseHasSensitiveInfo = false, authorized = {RoleType.Admin})
public class GetLiveVmStorageMigrationPlanCmd extends BaseCmd implements AdminCmd {
    @Parameter(name = ApiConstants.VIRTUAL_MACHINE_ID, type = CommandType.UUID, entityType = UserVmResponse.class, required = true)
    private Long vmId;

    @Parameter(name = ApiConstants.HOST_ID, type = CommandType.UUID, entityType = HostResponse.class, required = true)
    private Long hostId;

    @Parameter(name = ApiConstants.MIGRATE_TO, type = CommandType.MAP, description = "Optional per-volume mappings using migrateto[i].volume and migrateto[i].pool")
    private Map<Integer, Map<String, String>> migrateTo;

    @Override
    public long getEntityOwnerId() {
        return Account.ACCOUNT_ID_SYSTEM;
    }

    @Override
    public void execute() {
        Map<String, String> mappings = new HashMap<>();
        if (migrateTo != null) {
            for (Map<String, String> entry : migrateTo.values()) {
                if (entry == null || !java.util.Set.of("volume", "pool", "convertformat", "diskofferingid").containsAll(entry.keySet()) ||
                        entry.get("volume") == null || entry.get("pool") == null ||
                        mappings.putIfAbsent(entry.get("volume"), entry.get("pool")) != null) {
                    throw new InvalidParameterValueException("Each migrateTo row must contain one unique volume and its destination pool");
                }
            }
        }
        Map<String, String> conversions = MigrateVirtualMachineWithVolumeCmd.parseConversionOfferings(migrateTo);
        LiveVmStorageMigrationPlanResponse response = conversions.isEmpty()
                ? _userVmService.getLiveVmStorageMigrationPlan(vmId, hostId, mappings)
                : _userVmService.getLiveVmStorageMigrationPlan(vmId, hostId, mappings, conversions);
        response.setObjectName("livemigrationplan");
        response.setResponseName(getCommandName());
        setResponseObject(response);
    }
}
