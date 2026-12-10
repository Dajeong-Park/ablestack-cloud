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
package com.cloud.upgrade.dao;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

import com.cloud.utils.exception.CloudRuntimeException;

public final class EuropaCapacityAdmissionUpgrade {
    public static final String KEY = "europa-capacity-admission-reservation-v1";

    private EuropaCapacityAdmissionUpgrade() {
    }

    public static void migrate(Connection connection) {
        try (Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE IF NOT EXISTS cloud.op_capacity_admission_lock (" +
                    "lock_key VARCHAR(160) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY) ENGINE=InnoDB");
            statement.execute("CREATE TABLE IF NOT EXISTS cloud.op_capacity_admission_claim (" +
                    "operation_key VARCHAR(160) CHARACTER SET ascii COLLATE ascii_bin NOT NULL," +
                    "scope_key VARCHAR(160) CHARACTER SET ascii COLLATE ascii_bin NOT NULL," +
                    "policy_version VARCHAR(160) CHARACTER SET ascii COLLATE ascii_bin NOT NULL," +
                    "units BIGINT UNSIGNED NOT NULL," +
                    "completed_at BIGINT UNSIGNED NULL," +
                    "PRIMARY KEY (operation_key, scope_key)," +
                    "KEY idx_capacity_claim_scope (scope_key, completed_at)) ENGINE=InnoDB");
        } catch (SQLException e) {
            throw new CloudRuntimeException("Unable to initialize physical capacity reservations", e);
        }
    }
}
