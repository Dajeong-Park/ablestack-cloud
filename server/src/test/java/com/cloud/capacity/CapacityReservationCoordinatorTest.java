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
package com.cloud.capacity;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.cloud.capacity.CapacityReservationCoordinator.Budget;
import com.cloud.capacity.CapacityReservationCoordinator.Decision;
import com.cloud.capacity.CapacityReservationCoordinator.Outcome;

public class CapacityReservationCoordinatorTest {
    private final String url = "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL";
    private Connection database;

    @Before
    public void createSchema() throws Exception {
        database = DriverManager.getConnection(url);
        try (Statement statement = database.createStatement()) {
            statement.execute("CREATE TABLE op_capacity_admission_lock (lock_key VARCHAR(160) PRIMARY KEY)");
            statement.execute("CREATE TABLE op_capacity_admission_claim (" +
                    "operation_key VARCHAR(160) NOT NULL, scope_key VARCHAR(160) NOT NULL, policy_version VARCHAR(160) NOT NULL," +
                    "units BIGINT NOT NULL, completed_at BIGINT NULL, PRIMARY KEY(operation_key, scope_key))");
            statement.execute("CREATE INDEX idx_capacity_claim_scope ON op_capacity_admission_claim(scope_key, completed_at)");
        }
    }

    @After
    public void closeSchema() throws Exception {
        database.close();
    }

    @Test
    public void twoConnectionsCanOnlyReserveTheSameRemainingCapacityOnce() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Budget> requested = List.of(new Budget("cluster/1/memory", 100, 30, 2, 1_000),
                    new Budget("host/7/memory", 100, 30, 60, 1_000));
            Future<Boolean> first = executor.submit(() -> { start.await(); return reserve("work-1", requested).isAllowed(); });
            Future<Boolean> second = executor.submit(() -> { start.await(); return reserve("work-2", requested).isAllowed(); });
            start.countDown();
            assertTrue(first.get(10, TimeUnit.SECONDS) ^ second.get(10, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    public void retriesAreIdempotentAndUnknownOutcomesRemainReservedAcrossConnections() throws Exception {
        Budget budget = new Budget("pool/1", 100, 30, 50, 1_000);
        assertTrue(reserve("allocate", List.of(budget)).isAllowed());
        assertTrue(reserve("allocate", List.of(budget)).isAllowed());
        settle("allocate", Outcome.UNKNOWN, 1_100);
        Decision blocked = reserve("unrelated", List.of(budget));
        assertFalse(blocked.isAllowed());
        assertEquals("pool/1", blocked.getRejectedScope());
        assertEquals(20, blocked.getAvailable());
        settle("allocate", Outcome.NO_RESOURCE_CONSUMED, 1_200);
        assertTrue(reserve("unrelated", List.of(budget)).isAllowed());
    }

    @Test
    public void completionRemainsChargedUntilANewerSampleCanIncludeTheOperation() throws Exception {
        Budget old = new Budget("backend/1", 100, 30, 50, 1_000);
        assertTrue(reserve("prepare", List.of(old)).isAllowed());
        settle("prepare", Outcome.SUCCEEDED, 2_000);
        assertFalse(reserve("other", List.of(old)).isAllowed());
        Budget fresh = new Budget("backend/1", 100, 70, 15, 2_001);
        assertTrue(reserve("other", List.of(fresh)).isAllowed());
    }

    @Test
    public void rejectedSecondDimensionDoesNotLeakTheFirstClaim() throws Exception {
        assertFalse(reserve("fail", List.of(new Budget("cluster/1/cpu", 100, 10, 60, 1_000),
                new Budget("host/1/cpu", 100, 100, 10, 1_000))).isAllowed());
        assertTrue(reserve("success", List.of(new Budget("cluster/1/cpu", 100, 10, 60, 1_000))).isAllowed());
    }

    private Decision reserve(String operation, List<Budget> budgets) throws Exception {
        try (Connection connection = DriverManager.getConnection(url)) {
            connection.setAutoCommit(false);
            Decision result = CapacityReservationCoordinator.reserve(connection, operation, "actual-v1", budgets);
            connection.commit();
            return result;
        }
    }

    private void settle(String operation, Outcome outcome, long now) throws Exception {
        try (Connection connection = DriverManager.getConnection(url)) {
            connection.setAutoCommit(false);
            CapacityReservationCoordinator.settle(connection, operation, outcome, now);
            connection.commit();
        }
    }
}
