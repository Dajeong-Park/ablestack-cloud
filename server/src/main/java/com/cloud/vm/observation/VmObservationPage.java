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
package com.cloud.vm.observation;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import org.apache.commons.codec.digest.DigestUtils;

import com.cloud.agent.api.GetVmObservationBatchAnswer;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

final class VmObservationPage {
    static final ObjectMapper JSON = new ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final Pattern UUID = Pattern.compile("[a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12}");
    private static final Set<String> DECISIONS = Set.of("HEALTHY", "QMP_DEGRADED", "GUEST_UNRESPONSIVE", "HOST_DEGRADED",
            "STORAGE_DEGRADED", "IO_STALLED", "PROTECTED", "UNKNOWN", "SUSPECT", "HANG_CONFIRMED", "RECOVERING", "RECOVERED");
    private static final Set<String> MODES = Set.of("observe", "manual", "auto");
    private static final Set<String> STATES = Set.of("OK", "UNKNOWN", "UNSUPPORTED", "NO_PROGRESS", "PROGRESS",
            "STOPPED", "IDLE", "ALIVE", "TIMEOUT", "ABSENT", "DENIED", "ERROR", "SKIPPED", "PROTECTED",
            "STALE", "HOST_DEGRADED", "STORAGE_DEGRADED", "IO_STALLED");
    private static final Set<String> REASONS = Set.of("qmp_running", "guest_probe", "guest_activity", "unverified",
            "independent_stop", "worker_maintenance", "shared_guard", "execution_stopped", "cpu_activity_inconclusive",
            "buffered_or_shared_io", "invalid_recovery_record", "guest_recovered", "pending", "stopped", "stop_unconfirmed",
            "cooldown", "operation_identity_unknown", "operation_lock_busy", "operation_lease", "defer_ACTIVE", "defer_PROTECTED",
            "defer_UNKNOWN", "defer_STORAGE_DEGRADED", "baseline", "generation_changed", "sample_gap", "backend", "no_device",
            "mapping_changed", "counter_reset", "mapping_or_read_error", "partial_io", "partial_rx", "guest_rx", "completed_io",
            "buffered_write", "unchanged", "shared", "sample_failed", "thread_change", "blocked_or_traced", "all_stopped",
            "vcpu_executed", "sleeping", "inconclusive", "pool_stalls", "ceph_health", "multiple_qmp", "pending_without_completion",
            "no_common_delay", "storage_unverified", "ceph_unverified", "not_required", "maintenance", "drain", "api_unavailable",
            "access_denied", "network_unavailable", "api_timeout", "identity_changed", "invalid_response", "not_found",
            "bad_clock", "provider_stale", "duplicate", "out_of_order", "lease_changed", "renewed", "renewal_rollback", "ready_changed",
            "ready_unknown", "renewal_lost", "awaiting_renewal", "observation_invalid", "duplicate_key");
    private static final Set<String> DIAGNOSTICS = Set.of("vmstat_partial", "vmstat", "memory_psi", "wchan", "thread_budget",
            "qemu_thread", "host_thread", "thread_directory", "history", "tap", "disk", "qmp", "sample_gap", "none");
    private static final Set<String> COUNTERS = Set.of("qmp_rc", "qmp_ms", "failures", "qmp_age", "stopped_age", "window",
            "confirmations", "sample_ms", "net_rx_packets", "net_tx_packets", "net_rx_dropped", "net_tx_dropped",
            "disk_read_ops", "disk_write_ops", "disk_inflight", "disk_await_ms", "disk_aux", "vcpu_ran",
            "worker_age_ms", "sample_count", "lease_renewals");

    final String epoch;
    final long lastSequence;
    final List<Sample> samples = new ArrayList<>();
    final boolean gap;
    int rejected;

    VmObservationPage(GetVmObservationBatchAnswer answer, String ackEpoch, long ackSequence) throws IOException {
        epoch = answer.getEpoch();
        lastSequence = answer.getLastSequence();
        gap = answer.isGap();
        String json = answer.getItemsJson();
        require(answer.getResult() && epoch != null && UUID.matcher(epoch).matches() && lastSequence >= 0
                && json != null && json.getBytes(StandardCharsets.UTF_8).length <= 256 * 1024);
        JsonNode items = JSON.readTree(json);
        require(items.isArray() && items.size() <= 100 && lastSequence >= items.size());
        long cursor = lastSequence - items.size();
        // A new owner receives the earliest unacknowledged page, which may start above 1.
        if (epoch.equals(ackEpoch)) {
            require(cursor == ackSequence);
        }
        for (JsonNode item : items) {
            require(number(item, "seq") == ++cursor);
            try {
                samples.add(new Sample(item));
            } catch (IllegalArgumentException | java.time.DateTimeException | ArithmeticException invalidSample) {
                // Never retain rejected input. One malformed VM must not pin the host cursor.
                rejected++;
            }
        }
    }

    private static void require(boolean valid) {
        if (!valid) {
            throw new IllegalArgumentException("Invalid VM observation page or item");
        }
    }

    private static long number(JsonNode item, String key) {
        JsonNode field = item.path(key);
        require(field.isIntegralNumber() && field.canConvertToLong() && field.longValue() >= 0);
        return field.longValue();
    }

    static final class Sample {
        final String uuid;
        final String boot;
        final String generationHash;
        final long startTicks;
        final long tick;
        final long sequence;
        final String eventId;
        final long observedAt;
        final long age;
        final String decision;
        final boolean bootstrap;
        final ObjectNode payload;

        Sample(JsonNode item) {
            uuid = item.path("vm_uuid").asText("");
            boot = item.path("boot_id").asText("");
            require(UUID.matcher(uuid).matches() && UUID.matcher(boot).matches());
            String generation = item.path("generation").asText("");
            String[] parts = generation.split(":", -1);
            require(parts.length == 3 && uuid.equals(parts[0]) && Long.parseLong(parts[1]) > 0);
            startTicks = Long.parseLong(parts[2]);
            require(startTicks > 0);
            generationHash = DigestUtils.sha256Hex(generation);
            sequence = number(item, "seq");
            String event = item.path("event_id").asText("");
            require(event.matches("[A-Za-z0-9_-]{1,96}"));
            eventId = event;
            tick = number(item, "boottime_ms");
            age = number(item, "age_ms");
            observedAt = OffsetDateTime.parse(item.path("observedat").asText("")).toInstant().toEpochMilli();
            require(age <= 3600000 && observedAt > 0 && observedAt < 253402300800000L);
            decision = item.path("decision").asText("");
            require(DECISIONS.contains(decision));
            bootstrap = item.path("bootstrap").asBoolean(false);
            payload = project(item);
        }
    }

    // Never write raw agent JSON to the DB or forward an arbitrary reason to a tenant.
    static ObjectNode project(JsonNode item) {
        ObjectNode result = JSON.createObjectNode();
        String mode = item.path("effectivemode").asText("");
        result.put("effectivemode", MODES.contains(mode) ? mode : "unknown");
        for (String field : List.of("reason", "net_reason", "disk_reason", "cpu_reason", "shared_reason", "worker_reason")) {
            String value = item.path(field).asText("");
            if (REASONS.contains(value)) {
                result.put(field, value);
            }
        }
        for (String field : List.of("qga", "cpu", "net_state", "disk_state", "shared", "worker")) {
            String value = item.path(field).asText("");
            if (STATES.contains(value)) {
                result.put(field, value);
            }
        }
        for (String field : COUNTERS) {
            if (item.hasNonNull(field)) {
                result.put(field, number(item, field));
            }
        }
        if (result.path("qmp_rc").asLong() != 0 && result.path("qmp_ms").asLong() == 0) {
            result.remove("qmp_ms");
        }
        if (!result.has("sample_count") || !result.has("lease_renewals")
                || result.path("sample_count").asLong() < result.path("lease_renewals").asLong()) {
            result.remove(List.of("sample_count", "lease_renewals"));
        }
        String ready = item.path("worker_ready").asText("");
        if (Set.of("True", "False", "Unknown").contains(ready)) {
            result.put("worker_ready", ready);
        }
        String diag = item.path("diag_status").asText("");
        if (Set.of("ok", "partial", "unavailable", "invalid_sample", "collector_failed").contains(diag)) {
            result.put("diag_status", diag);
        }
        String missing = item.path("diag_missing").asText("");
        if (missing.length() <= 256 && DIAGNOSTICS.containsAll(List.of(missing.split(",", -1)))) {
            result.put("diag_missing", missing);
        }
        return result;
    }
}
