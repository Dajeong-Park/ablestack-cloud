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
package com.cloud.hypervisor.kvm.resource.wrapper;

import java.io.IOException;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Reduce the local hangctl v2 stream. No raw event, command or device name leaves this class. */
final class VmObservationStream {
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,96}");
    private static final Pattern UUID = Pattern.compile("[a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12}");
    // Imported KVM guests can retain their original domain names. Only the
    // management server can establish ownership (VM UUID, host, type and placement).
    private static final Pattern DOMAIN = Pattern.compile("[A-Za-z0-9_.:-]{1,128}");
    private static final Pattern SYSTEM_VM = Pattern.compile("(?i)(?:scvm|ccvm|[rsv]-[0-9]+-VM)");
    private static final Pattern NUMBER = Pattern.compile("0|[1-9][0-9]{0,18}");
    private static final Set<String> DECISIONS = Set.of("HEALTHY", "QMP_DEGRADED", "GUEST_UNRESPONSIVE",
            "HOST_DEGRADED", "STORAGE_DEGRADED", "IO_STALLED", "PROTECTED", "UNKNOWN", "SUSPECT",
            "HANG_CONFIRMED", "RECOVERING", "RECOVERED");
    private static final Set<String> REASONS = Set.of("qmp_running", "guest_probe", "guest_activity",
            "unverified", "independent_stop", "worker_maintenance", "shared_guard", "execution_stopped",
            "cpu_activity_inconclusive", "buffered_or_shared_io", "invalid_recovery_record", "guest_recovered",
            "pending", "stopped", "stop_unconfirmed", "cooldown", "operation_identity_unknown",
            "operation_lock_busy", "operation_lease", "defer_ACTIVE", "defer_PROTECTED", "defer_UNKNOWN",
            "defer_STORAGE_DEGRADED", "baseline", "generation_changed", "sample_gap", "backend", "no_device",
            "mapping_changed", "counter_reset", "mapping_or_read_error", "partial_io", "partial_rx",
            "guest_rx", "completed_io", "buffered_write", "unchanged", "shared", "sample_failed",
            "thread_change", "blocked_or_traced", "all_stopped", "vcpu_executed", "sleeping",
            "inconclusive", "pool_stalls", "ceph_health", "multiple_qmp", "pending_without_completion",
            "no_common_delay", "storage_unverified", "ceph_unverified", "not_required", "maintenance",
            "drain", "api_unavailable", "access_denied", "network_unavailable", "api_timeout",
            "identity_changed", "invalid_response", "not_found", "bad_clock", "provider_stale",
            "duplicate", "out_of_order", "lease_changed", "renewed", "renewal_rollback", "ready_changed",
            "ready_unknown", "renewal_lost", "awaiting_renewal", "observation_invalid", "duplicate_key");
    private static final Set<String> SIGNALS = Set.of("OK", "UNKNOWN", "UNSUPPORTED", "NO_PROGRESS", "PROGRESS",
            "STOPPED", "IDLE", "ALIVE", "TIMEOUT", "ABSENT", "DENIED", "ERROR", "SKIPPED", "PROTECTED",
            "STALE", "HOST_DEGRADED", "STORAGE_DEGRADED", "IO_STALLED");
    private static final Set<String> DIAGNOSTICS = Set.of("vmstat_partial", "vmstat", "memory_psi", "wchan",
            "thread_budget", "qemu_thread", "host_thread", "thread_directory", "history", "tap", "disk",
            "qmp", "sample_gap", "none");

    private final String boot;
    private final Map<String, Boolean> scans = new LinkedHashMap<>();
    private final Map<String, JsonNode> activities = new LinkedHashMap<>();
    private final Map<String, Long> seen = new LinkedHashMap<>();
    private final Map<String, LeaseWindow> leases = new HashMap<>();
    private final Map<String, Long> observed = new LinkedHashMap<>();
    private final Map<String, Long> generations = new HashMap<>();
    private boolean globalDisabled;
    private long skipped;

    VmObservationStream(String boot) {
        this.boot = boot;
    }

    void setGlobalDisabled(boolean disabled) {
        globalDisabled = disabled;
    }

    long skipped() {
        return skipped;
    }

    void lost() {
        skipped++;
        leases.clear();
        activities.clear();
    }

    private static <T> void remember(Map<String, T> values, String key, T value, int limit) {
        values.put(key, value);
        if (values.size() > limit) {
            values.remove(values.keySet().iterator().next());
        }
    }

    private static String text(JsonNode json, String key) {
        return json.path(key).isTextual() ? json.get(key).textValue() : "";
    }

    private static boolean regular(JsonNode event) {
        for (JsonNode fields : Arrays.asList(event, event.path("details"))) {
            if (fields.has("scope") && !Set.of("normal", "regular").contains(text(fields, "scope"))) {
                return false;
            }
            if (fields.has("command") && !"scan".equals(text(fields, "command"))) {
                return false;
            }
            if (fields.has("dry_run") && !"0".equals(text(fields, "dry_run"))) {
                return false;
            }
        }
        return "0".equals(text(event, "dry_run"));
    }

    private static JsonNode parse(byte[] bytes) throws IOException {
        // Bound nesting before databinding on the Java 11/Jackson 2.13 agent.
        try (JsonParser parser = JSON.createParser(bytes)) {
            int depth = 0;
            JsonToken token;
            while ((token = parser.nextToken()) != null) {
                if (token.isStructStart() && ++depth > 4) {
                    throw new IOException("Excessive JSON depth");
                }
                if (token.isStructEnd()) {
                    depth--;
                }
            }
        }
        return JSON.readTree(bytes);
    }

    ObjectNode accept(byte[] bytes, long now) {
        try {
            JsonNode event = parse(bytes);
            if (event == null || !event.isObject()) {
                lost();
                return null;
            }
            if (!event.path("schema_version").isIntegralNumber() || event.path("schema_version").asLong() != 2
                    || !boot.equals(text(event, "boot_id"))) {
                return null;
            }
            String scan = text(event, "scan_id");
            String type = text(event, "event");
            String id = text(event, "event_id");
            if (!ID.matcher(scan).matches() || !ID.matcher(id).matches()) {
                lost();
                return null;
            }
            if (seen.containsKey(id)) {
                return null;
            }
            remember(seen, id, now, 16384);
            if ("scan.start".equals(type)) {
                if (regular(event) && "scan".equals(text(event, "stage")) && "ok".equals(text(event, "result"))) {
                    remember(scans, scan, true, 64);
                }
                return null;
            }
            if ("scan.end".equals(type) || ("scan.targets".equals(type) && event.path("details").has("filter_vm"))) {
                scans.remove(scan);
                return null;
            }
            if (!scans.containsKey(scan) || !regular(event) || !"detect".equals(text(event, "stage"))
                    || !DOMAIN.matcher(text(event, "vm")).matches() || SYSTEM_VM.matcher(text(event, "vm")).matches()
                    || !("vm.decision".equals(type) || "vm.activity".equals(type) || "vm.operation_guard".equals(type))) {
                return null;
            }
            return sample(event, now, scan, type, id);
        } catch (IOException | IllegalArgumentException | DateTimeParseException | ArithmeticException failure) {
            lost();
            return null;
        }
    }

    private ObjectNode sample(JsonNode event, long now, String scan, String type, String id) {
        String uuid = text(event, "vm_uuid");
        String generation = text(event, "generation");
        String[] parts = generation.split(":", -1);
        String incident = text(event, "incident_id");
        String policy = text(event, "policy_version");
        JsonNode details = event.path("details");
        JsonNode mono = event.path("boottime_ms");
        if (!UUID.matcher(uuid).matches() || parts.length != 3 || !parts[0].equals(uuid)
                || !NUMBER.matcher(parts[1]).matches() || !NUMBER.matcher(parts[2]).matches()
                || Long.parseLong(parts[1]) < 1 || Long.parseLong(parts[2]) < 1
                || !mono.isIntegralNumber() || !mono.canConvertToLong() || mono.longValue() < 0 || mono.longValue() > now
                || (!incident.isEmpty() && !ID.matcher(incident).matches()) || !details.isObject()) {
            lost();
            return null;
        }
        long tick = mono.longValue();
        long start = Long.parseLong(parts[2]);
        if (tick <= observed.getOrDefault(uuid, -1L) || start < generations.getOrDefault(uuid, 0L)) {
            return null;
        }
        String key = scan + ":" + uuid;
        if ("vm.activity".equals(type)) {
            // Two competing activity rows are ambiguous on producers without sample IDs.
            if (activities.containsKey(key)) {
                activities.put(key, null);
            } else {
                remember(activities, key, event, 128);
            }
            return null;
        }
        String timestamp = text(event, "ts");
        OffsetDateTime.parse(timestamp).toInstant().toEpochMilli();
        String decision = text(details, "final");
        String reason = text(details, "reason");
        if ("vm.operation_guard".equals(type)) {
            if (Set.of("operation_lock_busy", "operation_lease", "defer_ACTIVE", "defer_PROTECTED").contains(reason)) {
                decision = "PROTECTED";
            } else {
                decision = "defer_STORAGE_DEGRADED".equals(reason) ? "STORAGE_DEGRADED" : "UNKNOWN";
            }
        }
        if (!DECISIONS.contains(decision)) {
            lost();
            return null;
        }
        if (!observed.containsKey(uuid) && observed.size() >= 4096) {
            String expired = observed.keySet().iterator().next();
            observed.remove(expired);
            generations.remove(expired);
            leases.remove(expired);
        }
        observed.put(uuid, tick);
        generations.put(uuid, start);
        String mode = text(event, "mode");
        String effective = "unknown";
        if ("observe".equals(mode) && globalDisabled || "auto".equals(mode) || "manual".equals(mode)) {
            effective = mode;
        }
        ObjectNode item = JSON.createObjectNode().put("vm_uuid", uuid).put("boot_id", boot)
                .put("generation", generation).put("event_id", id).put("observedat", timestamp)
                .put("boottime_ms", tick).put("decision", decision).put("effectivemode", effective)
                .put("reason", REASONS.contains(reason) ? reason : "unknown");
        if (!incident.isEmpty()) {
            item.put("incident_id", incident);
        }
        JsonNode activity = activities.remove(key);
        if ("vm.operation_guard".equals(type)) {
            leases.remove(uuid);
            return item;
        }
        numbers(item, details, "qmp_rc", "qmp_ms", "failures", "qmp_age", "stopped_age", "window", "confirmations");
        if (item.path("qmp_rc").asLong() != 0 && item.path("qmp_ms").asLong() == 0) {
            item.remove("qmp_ms");
        }
        for (String field : Arrays.asList("qga", "cpu", "net_state", "disk_state", "shared")) {
            String value = text(details, field);
            if (SIGNALS.contains(value)) {
                item.put(field, value);
            }
        }
        String diagnostic = text(details, "diag_status");
        if (Set.of("ok", "partial", "unavailable", "invalid_sample", "collector_failed").contains(diagnostic)) {
            item.put("diag_status", diagnostic);
        }
        String missing = text(details, "diag_missing");
        if (missing.length() <= 256 && DIAGNOSTICS.containsAll(Arrays.asList(missing.split(",", -1)))) {
            item.put("diag_missing", missing);
        }
        if (activity != null && matches(activity, event)) {
            JsonNode signal = activity.get("details");
            numbers(item, signal, "sample_ms", "net_rx_packets", "net_tx_packets", "net_rx_dropped", "net_tx_dropped",
                    "disk_read_ops", "disk_write_ops", "disk_inflight", "disk_await_ms", "disk_aux", "vcpu_ran");
            for (String field : Arrays.asList("net_reason", "disk_reason", "cpu_reason", "shared_reason")) {
                if (REASONS.contains(text(signal, field))) {
                    item.put(field, text(signal, field));
                }
            }
            if ("worker".equals(text(details, "workload")) && "observe".equals(mode)
                    && policy.matches("[a-f0-9]{64}")) {
                appendWorker(item, signal, text(details, "worker"), generation + ":" + policy + ":" + incident);
                return item;
            }
        }
        leases.remove(uuid);
        return item;
    }

    private static boolean matches(JsonNode activity, JsonNode decision) {
        long elapsed = decision.path("boottime_ms").longValue() - activity.path("boottime_ms").longValue();
        for (String key : Arrays.asList("vm", "generation", "incident_id", "mode", "policy_version", "sample_id")) {
            if (!text(activity, key).equals(text(decision, key))) {
                return false;
            }
        }
        return elapsed >= 0 && elapsed <= 5000
                && text(activity.path("details"), "net_state").equals(text(decision.path("details"), "net_state"))
                && text(activity.path("details"), "disk_state").equals(text(decision.path("details"), "disk_state"));
    }

    private static void numbers(ObjectNode item, JsonNode source, String... names) {
        for (String field : names) {
            String value = text(source, field);
            if (NUMBER.matcher(value).matches()) {
                long amount = Long.parseLong(value);
                if (("disk_aux".equals(field) && amount > 1) || ("qmp_rc".equals(field) && amount > 255)) {
                    throw new IllegalArgumentException("Invalid counter");
                }
                item.put(field, amount);
            }
        }
    }

    private void appendWorker(ObjectNode item, JsonNode signal, String state, String key) {
        String vm = text(item, "vm_uuid");
        String reason = text(signal, "worker_reason");
        if (Set.of("UNKNOWN", "PROGRESS", "PROTECTED", "STALE", "UNSUPPORTED").contains(state)) {
            item.put("worker", state);
        }
        if (REASONS.contains(reason)) {
            item.put("worker_reason", reason);
        }
        numbers(item, signal, "worker_age_ms");
        String ready = text(signal, "worker_ready");
        if (Set.of("True", "False", "Unknown").contains(ready)) {
            item.put("worker_ready", ready);
        }
        boolean renewed = "PROGRESS".equals(state) && "renewed".equals(reason);
        boolean complete = ("UNKNOWN".equals(state) && ("baseline".equals(reason) || "awaiting_renewal".equals(reason)))
                || ("STALE".equals(state) && "renewal_lost".equals(reason)) || renewed;
        LeaseWindow previous = leases.get(vm);
        if (!complete || !item.has("worker_age_ms") || !item.has("worker_ready")
                || !item.has("incident_id") || "Unknown".equals(ready)) {
            leases.remove(vm);
            return;
        }
        long now = item.get("boottime_ms").longValue();
        if ("baseline".equals(reason)) {
            previous = new LeaseWindow(key);
            leases.put(vm, previous);
        }
        if (previous == null || !key.equals(previous.key) || now - previous.at > 90000 && previous.at != 0) {
            leases.remove(vm);
            return;
        }
        previous.at = now;
        previous.count++;
        if (renewed) {
            previous.renewals++;
        }
        item.put("sample_count", previous.count).put("lease_renewals", previous.renewals);
    }

    private static final class LeaseWindow {
        private final String key;
        private long at;
        private long count;
        private long renewals;

        LeaseWindow(String key) {
            this.key = key;
        }
    }
}
