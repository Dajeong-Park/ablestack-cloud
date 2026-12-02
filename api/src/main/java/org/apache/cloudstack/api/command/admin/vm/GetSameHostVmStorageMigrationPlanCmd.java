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

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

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

@APICommand(name = "getSameHostVmStorageMigrationPlan", responseObject = LiveVmStorageMigrationPlanResponse.class,
        description = "Checks live storage movement on the current host of a KVM instance",
        since = "4.23.0", requestHasSensitiveInfo = false, responseHasSensitiveInfo = false, authorized = {RoleType.Admin})
public class GetSameHostVmStorageMigrationPlanCmd extends BaseCmd implements AdminCmd {
    @Parameter(name = ApiConstants.VIRTUAL_MACHINE_ID, type = CommandType.UUID, entityType = UserVmResponse.class, required = true)
    private Long vmId;

    @Parameter(name = ApiConstants.HOST_ID, type = CommandType.UUID, entityType = HostResponse.class, required = true,
            description = "Expected current host of the virtual machine")
    private Long hostId;

    @Parameter(name = ApiConstants.MIGRATE_TO, type = CommandType.MAP, description = "Volume and pool UUIDs in each migrateto row")
    private Map<Integer, Map<String, String>> migrateTo;

    @Override
    public long getEntityOwnerId() {
        return Account.ACCOUNT_ID_SYSTEM;
    }

    @Override
    public void execute() {
        LiveVmStorageMigrationPlanResponse response = _userVmService.getSameHostVmStorageMigrationPlan(vmId, hostId, diskMappings(migrateTo));
        response.setObjectName("livemigrationplan");
        response.setResponseName(getCommandName());
        setResponseObject(response);
    }

    static Map<String, String> diskMappings(Map<?, ?> rows) {
        Map<String, String> mappings = new LinkedHashMap<>();
        if (rows == null) {
            return mappings;
        }
        for (Object value : rows.values()) {
            if (!(value instanceof Map<?, ?>)) {
                throw new InvalidParameterValueException("Each migrateto row must contain a volume and its destination pool");
            }
            Map<?, ?> row = (Map<?, ?>) value;
            if (!row.keySet().equals(Set.of("volume", "pool")) || !(row.get("volume") instanceof String)
                    || !(row.get("pool") instanceof String)
                    || mappings.putIfAbsent((String) row.get("volume"), (String) row.get("pool")) != null) {
                throw new InvalidParameterValueException("Each migrateto row must contain a unique volume and its destination pool");
            }
        }
        return mappings;
    }
}
