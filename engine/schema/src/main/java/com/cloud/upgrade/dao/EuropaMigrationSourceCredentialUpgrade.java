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

import com.cloud.utils.exception.CloudRuntimeException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

public final class EuropaMigrationSourceCredentialUpgrade {
    public static final String KEY = "europa-migration-source-credential-v1";

    private EuropaMigrationSourceCredentialUpgrade() {
    }

    public static void migrate(Connection connection) {
        try (Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE IF NOT EXISTS cloud.migration_source_profile ("
                    + "uuid CHAR(36) NOT NULL PRIMARY KEY, provider VARCHAR(12) NOT NULL, name VARCHAR(80), "
                    + "revision BIGINT NOT NULL, active TINYINT NOT NULL, checked DATETIME(6), check_status VARCHAR(32), "
                    + "removed DATETIME(6), UNIQUE KEY i_migration_source_profile_name (provider,name)"
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
            statement.execute("CREATE TABLE IF NOT EXISTS cloud.migration_source_version ("
                    + "profile_uuid CHAR(36) NOT NULL, revision BIGINT NOT NULL, endpoint VARCHAR(255) NOT NULL, "
                    + "username VARCHAR(128) NOT NULL, datacenter VARCHAR(255), ssh_port INT NOT NULL, prism_type VARCHAR(24), "
                    + "trust_mode VARCHAR(16) NOT NULL, encrypted_payload MEDIUMTEXT NOT NULL, "
                    + "PRIMARY KEY (profile_uuid,revision)"
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
            statement.execute("CREATE TABLE IF NOT EXISTS cloud.migration_source_reference ("
                    + "reference_type VARCHAR(8) NOT NULL, reference_uuid CHAR(36) NOT NULL, profile_uuid CHAR(36) NOT NULL, "
                    + "revision BIGINT NOT NULL, created DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6), "
                    + "PRIMARY KEY (reference_type,reference_uuid), KEY i_migration_source_reference (profile_uuid,revision)"
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
            statement.execute("CREATE TABLE IF NOT EXISTS cloud.migration_source_audit ("
                    + "id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY, profile_uuid CHAR(36) NOT NULL, "
                    + "actor_id BIGINT UNSIGNED NOT NULL, revision BIGINT NOT NULL, action VARCHAR(24) NOT NULL, "
                    + "outcome VARCHAR(32) NOT NULL, created DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6), "
                    + "KEY i_migration_source_audit (profile_uuid,created)"
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        } catch (SQLException e) {
            throw new CloudRuntimeException("Unable to create the migration source credential schema", e);
        }
    }
}
