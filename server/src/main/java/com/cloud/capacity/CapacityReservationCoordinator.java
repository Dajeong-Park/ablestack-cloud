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

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import com.cloud.utils.db.Transaction;
import com.cloud.utils.db.TransactionCallback;
import com.cloud.utils.db.TransactionLegacy;
import com.cloud.utils.exception.CloudRuntimeException;

/**
 * Durable admission claims. Actual capacity checks serialize by the resources they
 * could consume, independently of the management node that accepts the work.
 */
public class CapacityReservationCoordinator {
    private static final String TABLE = "op_capacity_admission_claim";
    private static final String LOCK_TABLE = "op_capacity_admission_lock";
    private static final int OWNER_LOCK_BUCKETS = 128;

    public enum Outcome {
        UNKNOWN,
        SUCCEEDED,
        NO_RESOURCE_CONSUMED
    }

    public static final class Budget {
        private final String scope;
        private final long capacity;
        private final long observedUsage;
        private final long demand;
        private final long observedAt;

        public Budget(String scope, long capacity, long observedUsage, long demand, long observedAt) {
            validateKey(scope);
            if (capacity < 0 || observedUsage < 0 || demand < 0 || observedAt <= 0) {
                throw new IllegalArgumentException("Invalid physical capacity budget");
            }
            this.scope = scope;
            this.capacity = capacity;
            this.observedUsage = observedUsage;
            this.demand = demand;
            this.observedAt = observedAt;
        }
    }

    public static final class Decision {
        private final boolean allowed;
        private final String rejectedScope;
        private final long requested;
        private final long available;

        private Decision(boolean allowed, String rejectedScope, long requested, long available) {
            this.allowed = allowed;
            this.rejectedScope = rejectedScope;
            this.requested = requested;
            this.available = available;
        }

        public boolean isAllowed() { return allowed; }
        public String getRejectedScope() { return rejectedScope; }
        public long getRequested() { return requested; }
        public long getAvailable() { return available; }
    }

    public Decision check(String operation, Collection<Budget> budgets) {
        return inTransaction(connection -> check(connection, operation, orderedBudgets(budgets).values()));
    }

    /**
     * Revalidates the budgets including outstanding claims, then writes all dimensions
     * atomically. Agent calls must happen after this transaction commits.
     */
    public Decision reserve(String operation, String policyVersion, Collection<Budget> budgets) {
        return inTransaction(connection -> reserve(connection, operation, policyVersion, budgets));
    }

    public void settle(String operation, Outcome outcome) {
        if (outcome == Outcome.UNKNOWN) {
            return;
        }
        inTransaction(connection -> {
            settle(connection, operation, outcome, System.currentTimeMillis());
            return null;
        });
    }

    private static <T> T inTransaction(SqlWork<T> work) {
        return Transaction.execute((TransactionCallback<T>) status -> {
            try {
                return work.run(TransactionLegacy.currentTxn().getConnection());
            } catch (SQLException e) {
                throw new CloudRuntimeException("Unable to access physical capacity reservations", e);
            }
        });
    }

    static Decision reserve(Connection connection, String operation, String policyVersion, Collection<Budget> proposed) throws SQLException {
        validateKey(operation);
        validateKey(policyVersion);
        Map<String, Budget> budgets = orderedBudgets(proposed);
        lock(connection, ownerLock(operation));
        lock(connection, budgets.keySet());
        boolean replay = assertExistingIdentity(connection, operation, policyVersion, budgets);
        Decision decision = check(connection, operation, budgets.values());
        if (decision.allowed && !replay) {
            for (Budget budget : budgets.values()) {
                discardObservedClaims(connection, budget);
                try (PreparedStatement insert = connection.prepareStatement(
                        "INSERT INTO " + TABLE + " (operation_key, scope_key, policy_version, units) VALUES (?, ?, ?, ?)")) {
                    insert.setString(1, operation);
                    insert.setString(2, budget.scope);
                    insert.setString(3, policyVersion);
                    insert.setLong(4, budget.demand);
                    insert.executeUpdate();
                }
            }
        }
        return decision;
    }

    private static boolean assertExistingIdentity(Connection connection, String operation, String version,
            Map<String, Budget> budgets) throws SQLException {
        Set<String> existing = new LinkedHashSet<>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT scope_key, policy_version, units FROM " + TABLE + " WHERE operation_key = ?")) {
            statement.setString(1, operation);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    String scope = rows.getString(1);
                    Budget budget = budgets.get(scope);
                    if (budget == null || budget.demand != rows.getLong(3) || !version.equals(rows.getString(2))) {
                        throw new CloudRuntimeException("The capacity reservation has a different operation identity or demand.");
                    }
                    existing.add(scope);
                }
            }
        }
        if (!existing.isEmpty() && !existing.equals(budgets.keySet())) {
            throw new CloudRuntimeException("The capacity reservation has incomplete resource dimensions.");
        }
        return !existing.isEmpty();
    }

    private static Decision check(Connection connection, String operation, Collection<Budget> budgets) throws SQLException {
        for (Budget budget : budgets) {
            long available = Math.max(0, budget.capacity - budget.observedUsage);
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT units FROM " + TABLE + " WHERE scope_key = ? AND operation_key <> ? AND (completed_at IS NULL OR completed_at >= ?)")) {
                statement.setString(1, budget.scope);
                statement.setString(2, operation);
                statement.setLong(3, budget.observedAt);
                try (ResultSet rows = statement.executeQuery()) {
                    while (available > 0 && rows.next()) {
                        available = Math.max(0, available - rows.getLong(1));
                    }
                }
            }
            if (available < budget.demand || available == 0) {
                return new Decision(false, budget.scope, budget.demand, available);
            }
        }
        return new Decision(true, null, 0, 0);
    }

    static void settle(Connection connection, String operation, Outcome outcome, long completedAt) throws SQLException {
        validateKey(operation);
        if (outcome == Outcome.UNKNOWN) {
            return;
        }
        lock(connection, ownerLock(operation));
        if (outcome == Outcome.SUCCEEDED) {
            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE " + TABLE + " SET completed_at = ? WHERE operation_key = ? AND completed_at IS NULL")) {
                statement.setLong(1, completedAt);
                statement.setString(2, operation);
                statement.executeUpdate();
            }
        } else {
            try (PreparedStatement statement = connection.prepareStatement(
                    "DELETE FROM " + TABLE + " WHERE operation_key = ? AND completed_at IS NULL")) {
                statement.setString(1, operation);
                statement.executeUpdate();
            }
        }
    }

    private static void discardObservedClaims(Connection connection, Budget budget) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "DELETE FROM " + TABLE + " WHERE scope_key = ? AND completed_at < ?")) {
            statement.setString(1, budget.scope);
            statement.setLong(2, budget.observedAt);
            statement.executeUpdate();
        }
    }

    private static String ownerLock(String operation) {
        return "op/" + Math.floorMod(operation.hashCode(), OWNER_LOCK_BUCKETS);
    }

    private static void lock(Connection connection, Collection<String> scopes) throws SQLException {
        for (String scope : scopes) {
            lock(connection, scope);
        }
    }

    private static void lock(Connection connection, String key) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO " + LOCK_TABLE + " (lock_key) VALUES (?) ON DUPLICATE KEY UPDATE lock_key = lock_key")) {
            statement.setString(1, key);
            statement.executeUpdate();
        }
    }

    private static Map<String, Budget> orderedBudgets(Collection<Budget> budgets) {
        Map<String, Budget> ordered = new TreeMap<>();
        for (Budget budget : budgets) {
            if (budget.scope.startsWith("op/") || ordered.put(budget.scope, budget) != null) {
                throw new IllegalArgumentException("Invalid or repeated capacity scope " + budget.scope);
            }
        }
        return ordered;
    }

    private static void validateKey(String key) {
        if (key == null || key.length() > 160 || !key.matches("[A-Za-z0-9_.:/-]+")) {
            throw new IllegalArgumentException("Invalid capacity reservation key");
        }
    }

    @FunctionalInterface
    private interface SqlWork<T> {
        T run(Connection connection) throws SQLException;
    }
}
