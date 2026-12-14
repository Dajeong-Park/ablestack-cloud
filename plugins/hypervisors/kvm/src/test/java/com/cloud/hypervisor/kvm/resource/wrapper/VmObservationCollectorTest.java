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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.cloud.agent.api.GetVmObservationBatchAnswer;
import com.cloud.agent.api.GetVmObservationBatchCommand;
import com.cloud.resource.ResourceWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class VmObservationCollectorTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String BOOT = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb";
    private static final String VM = "11111111-1111-4111-8111-111111111111";
    private static final String GENERATION = VM + ":123:42";
    private static final String POLICY = "a".repeat(64);
    private static final String PRIVATE = "untrusted-extra-content";

    @Rule
    public TemporaryFolder directory = new TemporaryFolder();
    private Path log;
    private Path uptime;
    private Path boot;
    private Path config;
    private VmObservationCollector collector;

    @Before
    public void init() throws IOException {
        log = directory.newFile("events.log").toPath();
        boot = Files.writeString(directory.newFile("boot").toPath(), BOOT);
        uptime = Files.writeString(directory.newFile("uptime").toPath(), "200.00 0.00\n");
        config = Files.writeString(directory.newFile("host.conf").toPath(), "HANGCTL_LIBVIRTD_RESTART_ENABLED=\"0\"\n");
        collector = new VmObservationCollector(log, boot, uptime, config);
        line(event("scan.start", 1000));
    }

    private ObjectNode event(String type, long time) {
        ObjectNode row = JSON.createObjectNode().put("schema_version", 2).put("scan_id", "scan-a")
                .put("event_id", UUID.randomUUID().toString()).put("stage", type.startsWith("scan.") ? "scan" : "detect")
                .put("event", type).put("result", "ok").put("dry_run", "0").put("boottime_ms", time)
                .put("ts", "2026-01-01T00:01:02.333333333+09:00").put("boot_id", BOOT).put("seq", 3)
                .put("vm", "i-2-10-VM").put("vm_uuid", VM).put("generation", GENERATION)
                .put("mode", "observe").put("policy_version", POLICY);
        row.putObject("details").put("private_token", PRIVATE);
        return row;
    }

    private ObjectNode decision(long at, String state) {
        ObjectNode row = event("vm.decision", at);
        row.with("details").put("final", state).put("reason", "qmp_running").put("net_state", "PROGRESS")
                .put("disk_state", "NO_PROGRESS").put("qmp_rc", "0").put("qmp_ms", "60").put("qga", "SKIPPED");
        return row;
    }

    private ObjectNode activity(long at) {
        ObjectNode row = event("vm.activity", at);
        row.with("details").put("net_state", "PROGRESS").put("disk_state", "NO_PROGRESS")
                .put("net_rx_packets", "140").put("net_tx_packets", "10").put("net_tx_dropped", "1")
                .put("disk_read_ops", "0").put("disk_write_ops", "0").put("disk_aux", "0");
        return row;
    }

    private void append(String text) throws IOException {
        Files.writeString(log, text, StandardOpenOption.APPEND);
    }

    private void line(ObjectNode event) throws IOException {
        append(event.toString() + "\n");
    }

    private GetVmObservationBatchAnswer poll(GetVmObservationBatchAnswer previous) throws IOException {
        return collector.poll(previous == null ? new GetVmObservationBatchCommand(null, 0)
                : new GetVmObservationBatchCommand(previous.getEpoch(), previous.getLastSequence()));
    }

    private JsonNode items(GetVmObservationBatchAnswer answer) throws IOException {
        assertTrue(answer.getResult());
        assertFalse(answer.getItemsJson().contains(PRIVATE));
        assertTrue(answer.getItemsJson().getBytes(StandardCharsets.UTF_8).length <= VmObservationCollector.BYTE_LIMIT);
        return JSON.readTree(answer.getItemsJson());
    }

    @Test
    public void registrationAndInitialSnapshotAreReadOnly() throws IOException {
        assertFalse(new GetVmObservationBatchCommand().executeInSequence());
        assertEquals(GetVmObservationBatchCommand.class, LibvirtGetVmObservationBatchCommandWrapper.class
                .getAnnotation(ResourceWrapper.class).handles());
        line(decision(2000, "QMP_DEGRADED"));
        line(activity(2900));
        line(decision(3000, "HEALTHY"));
        GetVmObservationBatchAnswer first = poll(null);
        assertTrue(first.isGap());
        assertEquals(1, items(first).size());
        JsonNode one = items(first).get(0);
        assertTrue(one.get("bootstrap").booleanValue());
        assertEquals(197000, one.get("age_ms").longValue());
        assertEquals(140, one.get("net_rx_packets").intValue());
        assertEquals("SKIPPED", one.get("qga").textValue());
        assertEquals("HEALTHY", one.get("decision").textValue());
        assertEquals(first.getItemsJson(), poll(null).getItemsJson());
        GetVmObservationBatchAnswer empty = poll(first);
        assertEquals(0, items(empty).size());
        assertFalse(empty.isGap());
        assertEquals(first.getLastSequence(), empty.getLastSequence());
    }

    @Test
    public void acceptsImportedDomainOnlyWithVerifiedUuidAndGeneration() throws IOException {
        line(activity(1900).put("vm", "imported-worker"));
        line(decision(2000, "HEALTHY").put("vm", "imported-worker"));
        line(decision(2100, "UNKNOWN").put("vm", "r-12-VM"));
        line(decision(2200, "UNKNOWN").put("vm", "imported-worker").put("vm_uuid", BOOT));
        GetVmObservationBatchAnswer answer = poll(null);
        assertEquals(1, items(answer).size());
        assertEquals("HEALTHY", items(answer).get(0).get("decision").asText());
        assertEquals(140, items(answer).get(0).get("net_rx_packets").asInt());
        assertFalse(answer.getItemsJson().contains("imported-worker"));
    }

    @Test
    public void rejectsWrongScopeAndNeverJoinsAnUnverifiedGeneration() throws IOException {
        line(decision(1100, "HEALTHY").put("dry_run", "1"));
        line(decision(1200, "HEALTHY").put("scan_id", "manual"));
        line(decision(1300, "HEALTHY").put("command", "act"));
        line(decision(1400, "HEALTHY").put("boot_id", VM));
        line(decision(1500, "HEALTHY").put("generation", BOOT + ":12:50"));
        line(decision(1600, "HEALTHY").put("vm", "scvm"));
        line(event("vm.operation_guard", 1700).without("vm_uuid"));
        GetVmObservationBatchAnswer first = poll(null);
        assertEquals(0, items(first).size());
        assertTrue(first.getSkipped() >= 2);
        line(activity(1900).put("generation", VM + ":121:41"));
        line(decision(2000, "HEALTHY").put("mode", "invalid"));
        ObjectNode focus = activity(2200);
        focus.with("details").put("scope", "focus");
        line(focus);
        line(decision(2300, "UNKNOWN"));
        line(decision(2250, "HEALTHY"));
        line(decision(2400, "HEALTHY").put("generation", VM + ":121:41"));
        ObjectNode guard = event("vm.operation_guard", 2500);
        guard.with("details").put("reason", "defer_PROTECTED");
        line(guard);
        JsonNode rows = items(poll(first));
        assertEquals(3, rows.size());
        assertFalse(rows.get(0).has("net_rx_packets"));
        assertEquals("unknown", rows.get(0).get("effectivemode").textValue());
        assertFalse(rows.get(1).has("net_rx_packets"));
        assertEquals("PROTECTED", rows.get(2).get("decision").textValue());
        assertFalse(rows.get(2).has("qmp_ms"));
    }

    @Test
    public void handlesPartialRowsRotationTruncationAndAgentRestart() throws IOException {
        GetVmObservationBatchAnswer start = poll(null);
        ObjectNode sample = decision(4000, "HEALTHY");
        String part = sample.toString();
        append(part.substring(0, 100));
        assertEquals(0, items(poll(start)).size());
        append(part.substring(100) + "\n");
        line(sample);
        GetVmObservationBatchAnswer first = poll(start);
        assertEquals(1, items(first).size());
        line(decision(4100, "QMP_DEGRADED"));
        Files.move(log, log.resolveSibling("events.log.1"));
        Files.createFile(log);
        line(decision(4200, "GUEST_UNRESPONSIVE"));
        GetVmObservationBatchAnswer next = poll(first);
        assertEquals(2, items(next).size());
        assertEquals(first.getEpoch(), next.getEpoch());
        assertFalse(next.isGap());
        Files.writeString(log, "");
        line(event("scan.start", 4250));
        line(decision(4300, "HEALTHY"));
        GetVmObservationBatchAnswer gap = poll(next);
        assertTrue(gap.isGap());
        assertNotEquals(next.getEpoch(), gap.getEpoch());
        assertEquals(1, items(gap).size());
        collector = new VmObservationCollector(log, boot, uptime, config);
        GetVmObservationBatchAnswer restart = poll(gap);
        assertTrue(restart.isGap());
        assertNotEquals(gap.getEpoch(), restart.getEpoch());
        assertEquals(1, items(restart).size());
    }

    @Test
    public void hostSequenceAndAckSurviveDuplicateAndReorderedRequests() throws IOException {
        GetVmObservationBatchAnswer start = poll(null);
        for (int index = 0; index < 101; index++) {
            line(decision(3000 + index, index % 2 == 0 ? "HEALTHY" : "QMP_DEGRADED"));
        }
        GetVmObservationBatchAnswer page = poll(start);
        assertEquals(100, items(page).size());
        assertEquals(100, page.getLastSequence());
        assertFalse(collector.poll(new GetVmObservationBatchCommand(page.getEpoch(), 101)).getResult());
        assertEquals(page.getItemsJson(), poll(start).getItemsJson());
        GetVmObservationBatchAnswer last = poll(page);
        assertEquals(1, items(last).size());
        assertEquals(101, last.getLastSequence());
        assertEquals(last.getItemsJson(), poll(start).getItemsJson());
        Files.writeString(uptime, "201.00 0.00\n");
        assertEquals(1000, items(poll(null)).get(0).get("age_ms").longValue() - items(last).get(0).get("age_ms").longValue());
        assertEquals(0, items(poll(last)).size());
    }

    @Test
    public void countsOnlyCompleteWorkerObservationsAcross130Seconds() throws IOException {
        GetVmObservationBatchAnswer start = poll(null);
        for (int index = 0; index < 14; index++) {
            long stamp = 2000L + index * 10000L;
            ObjectNode activity = activity(stamp).put("incident_id", "case-1");
            activity.with("details").put("worker_reason", index == 0 ? "baseline" : "renewed")
                    .put("worker_age_ms", "600").put("worker_ready", "True");
            ObjectNode decision = decision(stamp + 1, "QMP_DEGRADED").put("incident_id", "case-1");
            decision.with("details").put("workload", "worker").put("worker", index == 0 ? "UNKNOWN" : "PROGRESS")
                    .put("qga", "ALIVE").put("qmp_rc", "143").put("qmp_ms", "5000").put("reason", "guest_activity")
                    .put("stopped_age", "0").put("qmp_age", Integer.toString(index * 10));
            line(activity);
            line(decision);
            line(decision);
        }
        JsonNode rows = items(poll(start));
        assertEquals(14, rows.size());
        for (JsonNode row : rows) {
            assertEquals("QMP_DEGRADED", row.get("decision").textValue());
            assertEquals(0, row.get("stopped_age").longValue());
        }
        assertEquals(13, rows.get(13).get("lease_renewals").intValue());
        assertEquals(14, rows.get(13).get("sample_count").intValue());
        assertEquals(130, rows.get(13).get("qmp_age").intValue());
    }

    @Test
    public void malformedRowsAndUnavailableInputsAreNotHealthySamples() throws IOException {
        append("{bad json}\n" + "x".repeat(70000) + "\n");
        line(decision(1900, "unsupported"));
        ObjectNode broken = decision(2000, "HEALTHY");
        broken.with("details").put("qmp_ms", "9999999999999999999");
        line(broken);
        GetVmObservationBatchAnswer first = poll(null);
        assertEquals(0, items(first).size());
        assertEquals(4, first.getSkipped());
        Files.delete(log);
        assertThrows(IOException.class, () -> poll(first));
        Files.createSymbolicLink(log, uptime);
        assertThrows(IOException.class, () -> poll(first));
    }

    @Test
    public void inactiveAndAmbiguousWorkerSignalsNeverImplyLeaseLossOrZeroTraffic() throws IOException {
        GetVmObservationBatchAnswer start = poll(null);
        long tick = 10000;
        for (String reason : new String[]{"baseline", "renewed", "access_denied", "api_unavailable", "provider_stale",
                "drain", "identity_changed", "ready_unknown", "lease_changed", "renewed"}) {
            ObjectNode activity = activity(tick).put("incident_id", "worker");
            activity.with("details").put("worker_reason", reason).put("worker_age_ms", "23")
                .put("worker_ready", "ready_unknown".equals(reason) ? "Unknown" : "True")
                .put("net_state", "UNKNOWN").put("net_reason", "mapping_changed").remove("net_rx_packets");
            ObjectNode decision = decision(tick + 1, "drain".equals(reason) ? "PROTECTED" : "UNKNOWN")
                    .put("incident_id", "worker");
            String status = "renewed".equals(reason) ? "PROGRESS" : "UNKNOWN";
            decision.with("details").put("net_state", "UNKNOWN").put("workload", "worker")
                    .put("worker", "drain".equals(reason) ? "PROTECTED" : status);
            line(activity);
            line(decision);
            tick += 10000;
        }
        JsonNode rows = items(poll(start));
        assertEquals(10, rows.size());
        assertEquals(1, rows.get(1).get("lease_renewals").longValue());
        assertEquals("access_denied", rows.get(2).get("worker_reason").textValue());
        assertEquals("api_unavailable", rows.get(3).get("worker_reason").textValue());
        assertEquals("provider_stale", rows.get(4).get("worker_reason").textValue());
        assertEquals("PROTECTED", rows.get(5).get("worker").textValue());
        for (int i = 2; i < rows.size(); i++) {
            assertFalse(rows.get(i).has("sample_count"));
            assertFalse(rows.get(i).has("net_rx_packets"));
            assertEquals("mapping_changed", rows.get(i).get("net_reason").textValue());
        }
    }

    @Test
    public void wallClockRollbackAndAuxiliaryWritesRemainDistinctFromGuestProgress() throws IOException {
        GetVmObservationBatchAnswer start = poll(null);
        line(decision(3000, "HEALTHY"));
        ObjectNode current = activity(4000);
        current.with("details").put("disk_aux", "1").put("disk_state", "PROGRESS")
                .put("disk_write_ops", "14").put("disk_reason", "buffered_write")
                .put("net_rx_packets", "0").put("net_state", "NO_PROGRESS");
        line(current);
        ObjectNode delayed = decision(4001, "UNKNOWN").put("ts", "2025-12-31T00:00:00Z");
        delayed.with("details").put("reason", "buffered_or_shared_io").put("disk_state", "PROGRESS")
                .put("net_state", "NO_PROGRESS").put("qmp_rc", "143").put("qmp_ms", "0");
        line(delayed);
        JsonNode row = items(poll(start)).get(1);
        assertEquals("UNKNOWN", row.get("decision").textValue());
        assertEquals(1, row.get("disk_aux").intValue());
        assertEquals(14, row.get("disk_write_ops").intValue());
        assertFalse(row.has("qmp_ms"));
        assertTrue(row.get("net_tx_packets").intValue() > 0);
        assertEquals(0, row.get("net_rx_packets").intValue());
    }

    @Test
    public void queueOverflowAndBootReplacementRequireNewBaselines() throws IOException {
        GetVmObservationBatchAnswer start = poll(null);
        StringBuilder events = new StringBuilder();
        for (int i = 0; i <= VmObservationCollector.MAX_PENDING; i++) {
            events.append(decision(3000 + i, (i & 1) == 0 ? "HEALTHY" : "QMP_DEGRADED")).append('\n');
        }
        append(events.toString());
        GetVmObservationBatchAnswer overflow = poll(start);
        assertTrue(overflow.isGap());
        assertNotEquals(start.getEpoch(), overflow.getEpoch());
        assertEquals(1, items(overflow).size());
        assertTrue(items(overflow).get(0).get("bootstrap").booleanValue());
        Files.writeString(boot, VM);
        GetVmObservationBatchAnswer reboot = poll(overflow);
        assertTrue(reboot.isGap());
        assertNotEquals(overflow.getEpoch(), reboot.getEpoch());
        assertEquals(0, items(reboot).size());
    }

    @Test
    public void skipUnsafeConfigAndManualRunsWithoutExecutingTheirContents() throws IOException {
        Path sentinel = directory.getRoot().toPath().resolve("not-executed");
        Files.writeString(config, "HANGCTL_LIBVIRTD_RESTART_ENABLED=0\ntouch " + sentinel + "\n");
        line(decision(3000, "HEALTHY").put("scope", "focus"));
        line(decision(3100, "HEALTHY").put("command", "check"));
        line(decision(3200, "HEALTHY").put("command", "replay"));
        ObjectNode sample = decision(3300, "HEALTHY");
        line(sample);
        JsonNode row = items(poll(null)).get(0);
        assertEquals(sample.get("event_id"), row.get("event_id"));
        assertEquals("unknown", row.get("effectivemode").textValue());
        assertFalse(Files.exists(sentinel));
    }
}
