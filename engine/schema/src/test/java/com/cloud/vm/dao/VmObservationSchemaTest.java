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
package com.cloud.vm.dao;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;

import org.junit.Test;

import com.cloud.upgrade.dao.EuropaVmObservationUpgrade;

public class VmObservationSchemaTest {
    @Test
    public void allThreeInstallationPathsAgreeOnTheStorageContract() throws IOException {
        Path root = Path.of("").toAbsolutePath();
        while (root != null && !Files.isRegularFile(root.resolve("setup/db/create-schema.sql"))) {
            root = root.getParent();
        }
        if (root == null) {
            throw new IllegalStateException("Missing database schema fixture");
        }
        Path scripts = root.resolve("engine/schema/src/main/resources/META-INF/db");
        String fresh = table(root.resolve("setup/db/create-schema.sql"));
        assertEquals(fresh, table(scripts.resolve("schema-Europa-After.sql")));
        assertEquals(fresh, table(scripts.resolve("schema-europa-4.23-vm-observation.sql")));
        assertTrue(fresh.contains("PRIMARY KEY (`vm_id`)"));
        assertTrue(fresh.contains("REFERENCES `vm_instance` (`id`) ON DELETE CASCADE"));
        assertTrue(fresh.contains("OCTET_LENGTH(`payload_json`) <= " + VmObservationDao.MAX_BYTES));
    }

    private static String table(Path path) throws IOException {
        String text = Files.readString(path).replace("CREATE TABLE IF NOT EXISTS", "CREATE TABLE");
        int start = text.indexOf("CREATE TABLE `cloud`.`vm_observation_current`");
        assertTrue(start >= 0);
        return text.substring(start, text.indexOf(';', start)).replaceAll("\\s+", " ");
    }

    @Test
    public void rerunningSameVersionMigrationUsesAnIdempotentStatement() throws Exception {
        Connection connection = mock(Connection.class);
        Statement statement = mock(Statement.class);
        when(connection.createStatement()).thenReturn(statement);
        EuropaVmObservationUpgrade.migrate(connection);
        EuropaVmObservationUpgrade.migrate(connection);
        verify(statement, times(2)).execute(contains("CREATE TABLE IF NOT EXISTS `cloud`.`vm_observation_current`"));
    }
}
