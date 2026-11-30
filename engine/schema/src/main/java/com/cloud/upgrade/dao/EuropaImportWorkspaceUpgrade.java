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

public final class EuropaImportWorkspaceUpgrade {
    public static final String KEY = "europa-import-workspace-v1";

    private EuropaImportWorkspaceUpgrade() {
    }

    public static void migrate(Connection connection) {
        try (Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE IF NOT EXISTS cloud.import_workspace_job ( "
                + "uuid VARCHAR(36) NOT NULL, "
                + "operation VARCHAR(32) NOT NULL, "
                + "caller_id BIGINT UNSIGNED NOT NULL, "
                + "user_id BIGINT UNSIGNED NOT NULL, "
                + "account_id BIGINT UNSIGNED NOT NULL, "
                + "zone_id BIGINT UNSIGNED NOT NULL, "
                + "request_hash CHAR(64) NOT NULL, "
                + "source_name VARCHAR(255) NOT NULL, "
                + "target_name VARCHAR(255) NOT NULL, "
                + "source_host VARCHAR(255), "
                + "target_host VARCHAR(255), "
                + "result_uuid VARCHAR(36), "
                + "status VARCHAR(20) NOT NULL DEFAULT 'Queued', "
                + "created DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6), "
                + "updated DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6), "
                + "removed DATETIME(6), "
                + "PRIMARY KEY (uuid), "
                + "INDEX i_import_workspace_scope_status (zone_id, account_id, status, created), "
                + "INDEX i_import_workspace_status (status, removed) "
                + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        } catch (SQLException e) {
            throw new CloudRuntimeException("Unable to create the import workspace schema", e);
        }
    }
}
