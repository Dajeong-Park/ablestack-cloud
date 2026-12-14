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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import com.cloud.agent.AgentManager;
import com.cloud.agent.api.GetVmObservationBatchAnswer;
import com.cloud.agent.api.GetVmObservationBatchCommand;
import com.cloud.event.EventTypes;
import com.cloud.host.DetailVO;
import com.cloud.host.Host;
import com.cloud.host.HostVO;
import com.cloud.host.Status;
import com.cloud.host.dao.HostDao;
import com.cloud.host.dao.HostDetailsDao;
import com.cloud.hypervisor.Hypervisor.HypervisorType;
import com.cloud.vm.dao.VmObservationDao;
import com.cloud.vm.dao.VmObservationDao.Target;
import com.cloud.vm.observation.VmObservationPage.Sample;
import com.fasterxml.jackson.databind.node.ObjectNode;

public class VmObservationServiceTest {
    private static final String VM = "11111111-1111-1111-1111-111111111111";
    private static final String BOOT = "22222222-2222-2222-2222-222222222222";
    private static final String EPOCH = "33333333-3333-3333-3333-333333333333";
    private static final String NEXT = "44444444-4444-4444-4444-444444444444";
    private static final long TTL = 150000;
    private final List<String> transitions = new ArrayList<>();
    private final VmObservationState state = new VmObservationState(new VmObservationEvents() {
        @Override
        void publish(Target target, String type, String level, String message) {
            assertEquals(12L, target.accountId);
            assertEquals(10L, target.vmId);
            assertFalse(message.contains(VM));
            transitions.add(type);
        }
    });

    private final AgentManager agent = mock(AgentManager.class);
    private final VmObservationDao dao = mock(VmObservationDao.class);
    private final HostDao hosts = mock(HostDao.class);
    private final HostDetailsDao details = mock(HostDetailsDao.class);
    private final HostVO host = mock(HostVO.class);
    private Target target;

    @Before
    public void setUp() throws Exception {
        ResultSet result = mock(ResultSet.class);
        when(result.getLong("current_id")).thenReturn(10L);
        when(result.getLong("current_host")).thenReturn(7L);
        when(result.getLong("owner_id")).thenReturn(12L);
        when(result.getString("uuid")).thenReturn(VM);
        when(result.getString("state")).thenReturn("Running");
        when(result.getString("hypervisor_type")).thenReturn("KVM");
        when(result.getBoolean("supported")).thenReturn(true);
        when(result.getString("host_status")).thenReturn("Up");
        target = new Target(result, true);
        when(host.getId()).thenReturn(7L);
        when(host.getType()).thenReturn(Host.Type.Routing);
        when(host.getHypervisorType()).thenReturn(HypervisorType.KVM);
        when(host.getManagementServerId()).thenReturn(90L);
        when(host.getStatus()).thenReturn(Status.Up);
        when(host.getUpdated()).thenReturn(6L);
        when(hosts.findById(7L, true)).thenReturn(host);
        when(hosts.lockRow(7L, false)).thenReturn(host);
        when(details.findDetail(7L, GetVmObservationBatchCommand.CAPABILITY))
                .thenReturn(new DetailVO(7, GetVmObservationBatchCommand.CAPABILITY, "1"));
        when(dao.lockPage(7L, Set.of(VM))).thenReturn(List.of(target));
    }

    private ObjectNode sample(long seq, String decision) {
        return VmObservationPage.JSON.createObjectNode().put("vm_uuid", VM).put("boot_id", BOOT)
                .put("generation", VM + ":42:100").put("seq", seq).put("boottime_ms", seq * 10000)
                .put("observedat", "2026-12-14T10:00:00+09:00").put("age_ms", 1000)
                .put("decision", decision).put("event_id", "event-" + seq).put("effectivemode", "observe");
    }

    private boolean accept(long seq, String decision) {
        return state.accept(target, new Sample(sample(seq, decision)), EPOCH, false, seq * 10000, 0, TTL);
    }

    @Test
    public void onlyTransitionsAreEmittedForRepeatedDelayedAndHealthySamples() {
        for (int seq = 1; seq <= 14; seq++) {
            assertTrue(accept(seq, "QMP_DEGRADED"));
            assertFalse(accept(seq, "QMP_DEGRADED"));
            assertEquals(seq == 1 ? 0 : 1, transitions.size());
        }
        assertFalse(accept(2, "HEALTHY"));
        assertTrue(accept(15, "HEALTHY"));
        assertEquals(1, transitions.size());
        assertTrue(accept(16, "HEALTHY"));
        assertTrue(accept(17, "HEALTHY"));
        assertEquals(List.of(EventTypes.EVENT_VM_OBSERVATION_DEGRADED, EventTypes.EVENT_VM_OBSERVATION_CLEARED), transitions);
    }

    @Test
    public void expiryAndResumeDoNotClearAnActiveWarning() {
        assertFalse(state.expire(target, 10000, TTL));
        accept(1, "SUSPECT");
        accept(2, "HANG_CONFIRMED");
        assertFalse(state.expire(target, 168999, TTL));
        assertTrue(state.expire(target, 169000, TTL));
        assertFalse(state.expire(target, 185000, TTL));
        assertFalse(accept(2, "HANG_CONFIRMED"));
        accept(19, "QMP_DEGRADED");
        accept(20, "HEALTHY");
        accept(21, "PROTECTED");
        accept(22, "HEALTHY");
        accept(23, "UNKNOWN");
        accept(24, "HEALTHY");
        assertEquals(List.of(EventTypes.EVENT_VM_OBSERVATION_ATTENTION, EventTypes.EVENT_VM_OBSERVATION_STOP_DETECTED,
                EventTypes.EVENT_VM_OBSERVATION_STALE, EventTypes.EVENT_VM_OBSERVATION_RESUMED), transitions);
        accept(25, "HEALTHY");
        assertEquals(EventTypes.EVENT_VM_OBSERVATION_CLEARED, transitions.get(4));
    }

    @Test
    public void sourceRestartReplayAndExecutionChangeDoNotReopenOrClearOldIncident() {
        accept(1, "SUSPECT");
        long first = target.current.receivedAt;
        assertFalse(state.accept(target, new Sample(sample(1, "SUSPECT")), NEXT, true, 12000, 0, TTL));
        assertEquals(first, target.current.receivedAt);
        assertFalse(state.accept(target, new Sample(sample(2, "HEALTHY")), NEXT, true, 9999, 0, TTL));
        assertTrue(state.accept(target, new Sample(sample(2, "HEALTHY").put("generation", VM + ":43:200")),
                NEXT, true, 22000, 0, TTL));
        assertNull(target.current.incidentRef);
        assertFalse(state.accept(target, new Sample(sample(3, "HEALTHY")), NEXT, false, 32000, 0, TTL));
        assertEquals(List.of(EventTypes.EVENT_VM_OBSERVATION_ATTENTION), transitions);
    }

    @Test
    public void projectionsUseOnlyApprovedFieldsAndExpireWithoutNewSamples() {
        ObjectNode raw = sample(1, "QMP_DEGRADED").put("reason", "private-host").put("qmp_rc", 143)
                .put("qmp_ms", 0).put("raw", "internal-debug-data").put("diag_status", "partial")
                .put("diag_missing", "wchan").put("worker_ready", "True").put("disk_write_ops", 77);
        assertTrue(state.accept(target, new Sample(raw), EPOCH, false, 10000, 0, TTL));
        Map<String, Object> user = state.summary(target, Set.of(7L), 20000, TTL, true, false);
        assertFalse(user.containsKey("diag_missing"));
        assertFalse(user.containsKey("qmp_ms"));
        assertFalse(user.containsKey("reason"));
        assertEquals(77L, user.get("disk_write_ops"));
        assertFalse(target.current.payloadJson.contains("internal-debug-data"));
        assertFalse(user.toString().contains(VM));
        assertEquals("wchan", state.summary(target, Set.of(7L), 20000, TTL, true, true).get("diag_missing"));
        assertFalse(state.summary(target, Set.of(7L), 20000, TTL, false, true).containsKey("disk_write_ops"));
        assertEquals("STALE", state.summary(target, Set.of(7L), 159000, TTL, false, false).get("availability"));
        assertEquals("STALE", state.summary(target, Set.of(7L), 9000, TTL, false, false).get("availability"));
        assertEquals("DISABLED", state.summary(target, Set.of(8L), 20000, TTL, true, true).get("availability"));
    }

    private VmObservationServiceImpl service(long owner) {
        VmObservationServiceImpl service = new VmObservationServiceImpl() {
            @Override Set<Long> allowedHosts() { return Set.of(7L); }
            @Override long ttl() { return TTL; }
            @Override long managementId() { return owner; }
            @Override <T> T inTransaction(Supplier<T> work) { return work.get(); }
        };
        ReflectionTestUtils.setField(service, "hostDao", hosts);
        ReflectionTestUtils.setField(service, "hostDetailsDao", details);
        ReflectionTestUtils.setField(service, "dao", dao);
        ReflectionTestUtils.setField(service, "agentManager", agent);
        return service;
    }

    private GetVmObservationBatchAnswer answer(String json, long last) {
        return new GetVmObservationBatchAnswer(new GetVmObservationBatchCommand(), true, "OK", EPOCH, last, false, json);
    }

    @Test
    public void ownerAndGenerationAreFencedAndOlderAgentsAreNeverPolled() throws Exception {
        assertTrue(VmObservationServiceImpl.parseHosts("").isEmpty());
        assertTrue(VmObservationServiceImpl.parseHosts("7,").isEmpty());
        assertEquals(Set.of(7L, 8L), VmObservationServiceImpl.parseHosts("7, 8, 7"));
        service(91L).poll(7L);
        when(details.findDetail(7L, GetVmObservationBatchCommand.CAPABILITY)).thenReturn(null);
        service(90L).poll(7L);
        verifyNoInteractions(agent);
        verify(dao, never()).save(any());
    }

    @Test
    public void pageIsNotAcknowledgedIfOwnershipChangesDuringCollection() throws Exception {
        VmObservationServiceImpl service = service(90L);
        when(agent.send(eq(7L), any(GetVmObservationBatchCommand.class))).thenAnswer(call -> {
            when(host.getUpdated()).thenReturn(7L);
            return answer("[" + sample(1, "HEALTHY") + "]", 1);
        });
        service.poll(7L);
        verify(dao, never()).save(any());
    }

    @Test
    public void deletedTargetsAreSkippedAndAckUsesCommittedPageBoundary() throws Exception {
        VmObservationServiceImpl service = service(90L);
        ObjectNode deleted = sample(2, "HEALTHY").put("vm_uuid", NEXT).put("generation", NEXT + ":88:121");
        when(dao.lockPage(7L, Set.of(VM, NEXT))).thenReturn(List.of(target));
        when(agent.send(eq(7L), any(GetVmObservationBatchCommand.class)))
                .thenReturn(answer("[" + sample(1, "HEALTHY") + "," + deleted + "]", 2), answer("[]", 2));
        service.poll(7L);
        ArgumentCaptor<GetVmObservationBatchCommand> requests = ArgumentCaptor.forClass(GetVmObservationBatchCommand.class);
        verify(agent, times(2)).send(eq(7L), requests.capture());
        assertNull(requests.getAllValues().get(0).getAckEpoch());
        assertEquals(2, requests.getValue().getAckSequence());
        verify(dao).save(target);
    }

    @Test
    public void missingSourceKeepsExpiryClockAndDoesNotAcknowledge() throws Exception {
        VmObservationServiceImpl service = service(90L);
        when(agent.send(eq(7L), any(GetVmObservationBatchCommand.class))).thenReturn(
                new GetVmObservationBatchAnswer(new GetVmObservationBatchCommand(), false, "SOURCE_MISSING", null, 0, false, "[]"));
        service.poll(7L);
        verify(dao).markUnavailable(7L);
        verify(dao, never()).save(any());
    }

    @Test
    public void eventStorageFailurePropagatesToThePageTransaction() {
        VmObservationState failing = new VmObservationState(new VmObservationEvents() {
            @Override
            void publish(Target vm, String type, String level, String message) {
                throw new IllegalStateException("event unavailable");
            }
        });
        try {
            failing.accept(target, new Sample(sample(1, "SUSPECT")), EPOCH, false, 10000, 0, TTL);
            fail("event persistence failure must prevent page ACK");
        } catch (IllegalStateException failure) {
            assertEquals("event unavailable", failure.getMessage());
        }
    }

    @Test
    public void failedPageDoesNotAdvanceCursorAndInvalidOrderIsRejected() throws Exception {
        VmObservationServiceImpl service = service(90L);
        GetVmObservationBatchAnswer first = answer("[" + sample(1, "HEALTHY") + "]", 1);
        when(agent.send(eq(7L), any(GetVmObservationBatchCommand.class))).thenReturn(first);
        doThrow(new IllegalStateException("fixture")).when(dao).save(any());
        for (int run = 0; run < 2; run++) {
            target.current = null;
            try {
                service.poll(7L);
                fail("store error was swallowed");
            } catch (IllegalStateException expected) {
                assertEquals("fixture", expected.getMessage());
            }
        }
        ArgumentCaptor<GetVmObservationBatchCommand> requests = ArgumentCaptor.forClass(GetVmObservationBatchCommand.class);
        verify(agent, times(2)).send(eq(7L), requests.capture());
        assertNull(requests.getValue().getAckEpoch());
        try {
            new VmObservationPage(first, EPOCH, 3);
            fail("reverse sequence accepted");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("Invalid"));
        }
    }
}
