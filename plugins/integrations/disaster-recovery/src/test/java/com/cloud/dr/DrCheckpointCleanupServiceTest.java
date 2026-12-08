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
package com.cloud.dr;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import com.cloud.agent.AgentManager;
import com.cloud.agent.api.FtctlDrActionAnswer;
import com.cloud.agent.api.FtctlDrActionCommand;
import com.cloud.host.HostVO;
import com.cloud.host.dao.HostDao;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import com.cloud.dr.adapter.ftctl.FtctlDrUnifiedActionAdapter;
import com.cloud.dr.dao.DrEventDao;
import com.cloud.dr.dao.DrPlanDao;
import com.cloud.dr.dao.DrRestorePointDao;
import com.cloud.dr.dao.DrRunDao;
import com.cloud.dr.dao.DrTestSessionDao;
import com.cloud.exception.InvalidParameterValueException;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

public class DrCheckpointCleanupServiceTest {
    private DrCheckpointCleanupService service;
    private DrEventDao events;
    private DrPlanVO plan;
    private DrRunDao runs;

    private void inject(String name, Object value) throws Exception {
        Field field = DrCheckpointCleanupService.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(service, value);
    }

    @Before public void setup() throws Exception {
        service = new DrCheckpointCleanupService();
        events = mock(DrEventDao.class);
        runs = mock(DrRunDao.class);
        plan = new DrPlanVO("cleanup", 1L, 2L, "VMWARE_TO_KVM");
        DrPlanDao plans = mock(DrPlanDao.class);
        when(plans.findByUuid(plan.getUuid())).thenReturn(plan);
        inject("plans", plans);
        inject("events", events);
        inject("runs", runs);
        inject("tests", mock(DrTestSessionDao.class));
        FtctlDrUnifiedActionAdapter adapter = mock(FtctlDrUnifiedActionAdapter.class);
        when(adapter.buildCheckpointInventorySpec(plan)).thenReturn("{\"disks\": [{\"device\": \"sda\", \"provider\": \"FILE\", \"canonicalLocator\": \"file:/shared/volume\"}]}");
        inject("adapter", adapter);
        when(events.persist(any(DrEventVO.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test public void historyPurgeAttemptsToAcquireThePlanLock() throws Exception {
        DrPlanVO source = new DrPlanVO("history", 1L, 2L, DrConstants.DIRECTION_KVM_TO_KVM);
        source.setActiveSide(DrConstants.AUTHORITY_SIDE_SOURCE);
        DrPlanDao plans = mock(DrPlanDao.class);
        inject("plans", plans);

        service.purgeSyncHistory(source);

        // Merovingian2 skips acquisition when the wait time is zero.
        verify(plans).acquireInLockTable(source.getId(), 1);
    }

    @Test public void unregisterSnapshotIsIndependentAndHasNoCredentialPayload() {
        service.preserveUnregistered(plan);
        ArgumentCaptor<DrEventVO> event = ArgumentCaptor.forClass(DrEventVO.class);
        verify(events).persist(event.capture());
        assertEquals(null, event.getValue().getPlanId());
        JsonObject value = JsonParser.parseString(event.getValue().getDetailsJson()).getAsJsonObject();
        assertEquals(plan.getUuid(), value.get("planUuid").getAsString());
        assertEquals("REMOTE_CLEANUP_UNVERIFIED", value.get("state").getAsString());
        assertTrue(value.has("disks"));
        assertFalse(value.has("mappingJson"));
        assertFalse(value.has("credentials"));
    }

    @Test(expected = InvalidParameterValueException.class)
    public void activeRunRejectsCleanup() {
        when(runs.findActiveByPlanId(plan.getId())).thenReturn(new DrRunVO(plan.getId(), "SYNC"));
        service.manage(plan.getUuid(), 2, 0, "[{}]", "cleanup", false);
    }

    @Test(expected = InvalidParameterValueException.class)
    public void policyCannotRemoveLastRecoveryPoints() {
        service.manage(plan.getUuid(), 0, 0, null, null, false);
    }

    @Test(expected = InvalidParameterValueException.class)
    public void cleanupRequiresReason() {
        service.manage(plan.getUuid(), 2, 0, "[{}]", "", false);
    }
    @Test
    public void manualEvidenceDoesNotMakeAnUnreachableLegacyRecordComplete() {
        DrEventVO event = detachedRecord(new JsonObject());
        JsonObject value = service.reconcileUnregistered(event.getUuid(), "manual", null, "storage operator checked", 71L);
        assertEquals("REMOTE_CLEANUP_UNVERIFIED", value.get("state").getAsString());
        assertEquals(71L, value.getAsJsonObject("manual").get("operatorId").getAsLong());
        assertEquals("storage operator checked", value.getAsJsonObject("manual").get("reason").getAsString());
        verify(events).releaseFromLockTable(event.getId());
    }

    @Test(expected = InvalidParameterValueException.class)
    public void detachedSelectionRejectsAnArtifactFromAnotherPlan() {
        DrEventVO event = detachedRecord(new JsonObject());
        String selection = "[{\"checkpointRef\":\"ftctl:" + plan.getUuid()
                + ":other:1\",\"manifestSha256\":\"" + "a".repeat(64) + "\"}]";
        service.reconcileUnregistered(event.getUuid(), "cleanup", selection, "test", 71L);
    }

    @Test
    public void aFailedSelectionRefreshesTheIndependentJournalAndShowsPartialProgress() throws Exception {
        JsonObject record = new JsonObject();
        JsonObject worker = new JsonObject();
        worker.addProperty("hostId", 4L);
        worker.addProperty("hostUuid", "known-host");
        worker.addProperty("targetStorage", true);
        JsonArray workers = new JsonArray();
        workers.add(worker);
        record.add("workers", workers);
        record.add("disks", new JsonArray());
        record.addProperty("remoteSource", false);
        DrEventVO event = detachedRecord(record);

        HostDao hosts = mock(HostDao.class);
        HostVO host = mock(HostVO.class);
        when(host.getUuid()).thenReturn("known-host");
        when(hosts.findById(4L)).thenReturn(host);
        inject("hosts", hosts);
        AgentManager agents = mock(AgentManager.class);
        inject("agents", agents);
        String planId = record.get("planUuid").getAsString();
        String ref = "ftctl:" + planId + ":producer:7";
        String sha = "a".repeat(64);
        when(agents.easySend(eq(4L), any(FtctlDrActionCommand.class))).thenAnswer(invocation -> {
            FtctlDrActionCommand command = invocation.getArgument(1);
            assertEquals(planId, command.getPlanUuid());
            if ("DETACHED_RETIRE".equals(command.getActionName())) {
                assertTrue(command.isDryRun());
                return new FtctlDrActionAnswer(command, true, null, null, planId, command.getRunUuid(), "ok",
                        true, "RELEASED", "detached-plan-retired", 100, null, null, null, 0, null, "{}");
            }
            JsonObject spec = JsonParser.parseString(command.getArtifactSpecJson()).getAsJsonObject();
            assertEquals(!record.has("workerInventory"), spec.get("detached").getAsBoolean());
            if (!spec.getAsJsonArray("selected").isEmpty()) {
                return new FtctlDrActionAnswer(command, false, "one disk still pending");
            }
            JsonObject inventory = new JsonObject();
            inventory.addProperty("planUuid", planId);
            JsonObject set = new JsonObject();
            set.addProperty("checkpointRef", ref);
            set.addProperty("state", "DELETING");
            JsonArray sets = new JsonArray();
            sets.add(set);
            inventory.add("sets", sets);
            return new FtctlDrActionAnswer(command, true, null, null, planId, command.getRunUuid(), "ok",
                    true, "READY", "managed", 100, null, null, null, 0, null, inventory.toString());
        });
        String selection = "[{\"checkpointRef\":\"" + ref + "\",\"manifestSha256\":\"" + sha + "\"}]";
        JsonObject value = service.reconcileUnregistered(event.getUuid(), "cleanup", selection, "test", 71L);
        assertEquals("PARTIAL", value.get("state").getAsString());
        assertTrue(value.get("canCleanup").getAsBoolean());

        record.addProperty("workerInventory", "UNVERIFIED");
        value.addProperty("workerInventory", "UNVERIFIED");
        event.setDetailsJson(value.toString());
        JsonObject incompleteInventory = service.reconcileUnregistered(event.getUuid(), "inspect", null, null, 71L);
        assertEquals("REMOTE_CLEANUP_UNVERIFIED", incompleteInventory.get("state").getAsString());
        assertEquals(false, incompleteInventory.get("canCleanup").getAsBoolean());
    }

    @Test
    public void legacyOrDisabledPolicyDoesNotDispatchAutomaticCleanup() throws Exception {
        AgentManager agents = mock(AgentManager.class);
        inject("agents", agents);
        JsonObject policy = new JsonObject();
        policy.addProperty("keepCount", 5);
        service.runAutomatic(plan, policy, 120000);
        policy.addProperty("automaticCleanup", false);
        service.runAutomatic(plan, policy, 120000);
        verifyNoInteractions(agents);
    }

    @Test
    public void automaticFailureRetriesTheSameDurableSequenceWithTheOriginalBudget() throws Exception {
        plan.setAdminState(DrConstants.ADMIN_STATE_ENABLED);
        plan.setState(DrConstants.PLAN_STATE_READY);
        plan.setActiveSide("SOURCE");
        DrRestorePointDao checkpoints = mock(DrRestorePointDao.class);
        DrRestorePointVO latest = mock(DrRestorePointVO.class);
        when(latest.getSourceSnapshotRef()).thenReturn("latest");
        when(checkpoints.findLatestTargetReadyByPlanId(plan.getId())).thenReturn(latest);
        inject("checkpoints", checkpoints);
        DrWorkerPlacementService placement = mock(DrWorkerPlacementService.class);
        when(placement.resolveWorkerHostId(plan, DrWorkerRole.TARGET)).thenReturn(4L);
        inject("placement", placement);
        AgentManager agents = mock(AgentManager.class);
        inject("agents", agents);
        List<Long> sequences = new ArrayList<>();
        when(agents.easySend(eq(4L), any(FtctlDrActionCommand.class))).thenAnswer(invocation -> {
            FtctlDrActionCommand command = invocation.getArgument(1);
            JsonObject spec = JsonParser.parseString(command.getArtifactSpecJson()).getAsJsonObject();
            JsonObject receipt = spec.getAsJsonObject("automatic");
            sequences.add(receipt.get("sequence").getAsLong());
            assertEquals(2, receipt.get("budget").getAsInt());
            assertEquals("latest", spec.getAsJsonArray("protectedRefs").get(0).getAsString());
            assertEquals(0, spec.getAsJsonArray("selected").size());
            if (sequences.size() == 1) {
                return new FtctlDrActionAnswer(command, false, "temporary storage failure");
            }
            receipt.addProperty("state", "COMPLETED");
            receipt.add("selected", new JsonArray());
            JsonObject reply = new JsonObject();
            reply.addProperty("planUuid", plan.getUuid());
            reply.add("automaticReceipt", receipt);
            reply.add("sets", new JsonArray());
            return new FtctlDrActionAnswer(command, true, null, null, plan.getUuid(), command.getRunUuid(), "ok",
                    true, "READY", "managed", 100, null, null, null, 0, null, reply.toString());
        });

        Field id = DrEventVO.class.getDeclaredField("id");
        id.setAccessible(true);
        List<DrEventVO> ordered = new ArrayList<>();
        when(events.findLatestByPlanIdAndEventType(plan.getId(), "DR_CHECKPOINT_AUTO_CLEANUP"))
                .thenAnswer(invocation -> ordered.isEmpty() ? null : ordered.get(0));
        when(events.persist(any(DrEventVO.class))).thenAnswer(invocation -> {
            DrEventVO event = invocation.getArgument(0);
            id.setLong(event, 21L);
            ordered.add(event);
            return event;
        });
        when(events.update(eq(21L), any(DrEventVO.class))).thenReturn(true);
        JsonObject policy = new JsonObject();
        policy.addProperty("automaticCleanup", true);
        policy.addProperty("activatedAt", 0L);
        policy.addProperty("automaticIntervalMinutes", 1);
        policy.addProperty("automaticMaxSets", 2);

        service.runAutomatic(plan, policy, 59000);
        verifyNoInteractions(agents);
        service.runAutomatic(plan, policy, 60000);
        JsonObject retry = JsonParser.parseString(ordered.get(0).getDetailsJson()).getAsJsonObject();
        assertEquals("RETRY", retry.get("state").getAsString());
        assertTrue(retry.get("reason").getAsString().contains("temporary storage failure"));
        policy.addProperty("automaticMaxSets", 1);
        service.runAutomatic(plan, policy, 89999);
        assertEquals(List.of(60000L), sequences);
        service.runAutomatic(plan, policy, 90000);
        JsonObject complete = JsonParser.parseString(ordered.get(0).getDetailsJson()).getAsJsonObject();
        assertEquals("COMPLETED", complete.get("state").getAsString());
        assertEquals(1, complete.get("failureCount").getAsInt());
        assertTrue(complete.get("lastFailure").getAsString().contains("temporary storage failure"));
        assertEquals(List.of(60000L, 60000L), sequences);
        assertEquals(1, ordered.size());
    }

    private DrEventVO detachedRecord(JsonObject value) {
        value.addProperty("planUuid", UUID.randomUUID().toString());
        DrEventVO event = new DrEventVO("DR_UNREGISTERED_RESOURCES", "INFO", "CLOUD");
        event.setDetailsJson(value.toString());
        when(events.findByUuid(event.getUuid())).thenReturn(event);
        when(events.findById(event.getId())).thenReturn(event);
        when(events.acquireInLockTable(event.getId(), 5)).thenReturn(event);
        when(events.update(eq(event.getId()), any(DrEventVO.class))).thenReturn(true);
        return event;
    }

}
