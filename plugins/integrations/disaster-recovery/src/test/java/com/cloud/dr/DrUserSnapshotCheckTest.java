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

import java.util.Set;

import org.apache.cloudstack.storage.datastore.db.StoragePoolVO;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;

import com.cloud.agent.AgentManager;
import com.cloud.agent.api.FtctlDrActionAnswer;
import com.cloud.agent.api.FtctlDrActionCommand;
import com.cloud.dr.cluster.DrVmOperationGuard.SourceAuthority;
import com.cloud.dr.cluster.DrVolumeOperationGuard.Operation;
import com.cloud.exception.InvalidParameterValueException;
import com.cloud.storage.Storage.StoragePoolType;
import com.cloud.storage.VolumeVO;
import com.cloud.vm.VMInstanceVO;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@RunWith(MockitoJUnitRunner.class)
public class DrUserSnapshotCheckTest {
    private static final String PLAN = "a2038726-7513-439b-b9ad-7aac401323e2";
    private static final String CHECKPOINT = "ftctl:" + PLAN + ":run:41";
    private static final String DEVICE = "rbd:rbd/disk";

    @Mock private AgentManager agentManager;
    @Mock private VolumeVO volume;
    @Mock private VMInstanceVO vm;
    @Mock private StoragePoolVO pool;
    @InjectMocks private DrUserSnapshotCheck policy;

    @Before
    public void prepare() {
        when(vm.getUuid()).thenReturn("vm-uuid");
        when(vm.getInstanceName()).thenReturn("i-2-555-VM");
        when(vm.getHostId()).thenReturn(55L);
        when(volume.getPath()).thenReturn("disk");
        when(pool.getPoolType()).thenReturn(StoragePoolType.RBD);
        when(pool.getPath()).thenReturn("rbd");
    }

    @Test
    public void matchesDeletionToExactPlanRunDiskAndReadyCheckpoint() {
        answer("DELETE", "ordinary-volume-snapshot", true, null, DEVICE);
        policy.verify(volume, vm, pool, authority(), PLAN, Operation.SNAPSHOT_DELETE, "ordinary-volume-snapshot");
    }

    @Test
    public void rejectsAnActiveReplicationCycleWithoutAnOrdinarySnapshot() {
        answer("CREATE", null, false, "DR_USER_SNAPSHOT_WORKER_BUSY", DEVICE);
        assertTrue(assertThrows(InvalidParameterValueException.class,
                () -> policy.verify(volume, vm, pool, authority(), PLAN, Operation.SNAPSHOT, null))
                .getMessage().startsWith("DR_USER_SNAPSHOT_WORKER_BUSY:"));
    }

    @Test
    public void rejectsEvenAnAffirmativeReceiptForADifferentDisk() {
        answer("CREATE", null, true, null, "rbd:rbd/other-disk");
        assertTrue(assertThrows(InvalidParameterValueException.class,
                () -> policy.verify(volume, vm, pool, authority(), PLAN, Operation.SNAPSHOT, null))
                .getMessage().startsWith("DR_USER_SNAPSHOT_EVIDENCE_UNAVAILABLE:"));
    }

    private SourceAuthority authority() {
        return new SourceAuthority(PLAN, "vm-uuid", "SOURCE", 15L, true, null, Set.of(), CHECKPOINT);
    }

    private void answer(String action, String snapshotName, boolean ready, String error, String device) {
        when(agentManager.easySend(eq(55L), any(FtctlDrActionCommand.class))).thenAnswer(invocation -> {
            FtctlDrActionCommand command = invocation.getArgument(1);
            assertEquals(FtctlDrActionCommand.Action.USER_SNAPSHOT_CHECK, command.getAction());
            JsonObject request = JsonParser.parseString(command.getArtifactSpecJson()).getAsJsonObject();
            assertEquals(PLAN, request.get("planUuid").getAsString());
            assertEquals(CHECKPOINT, request.get("checkpointRef").getAsString());
            assertEquals(DEVICE, request.get("device").getAsString());
            assertEquals(action, request.get("operation").getAsString());
            assertEquals(snapshotName, request.has("snapshotName") ? request.get("snapshotName").getAsString() : null);
            JsonObject response = new JsonObject();
            response.addProperty("contractVersion", request.get("contractVersion").getAsString());
            response.addProperty("planUuid", PLAN);
            response.addProperty("runUuid", request.get("runUuid").getAsString());
            response.addProperty("ready", ready);
            response.addProperty("error_code", error);
            JsonObject evidence = new JsonObject();
            evidence.addProperty("provider", "RBD");
            evidence.addProperty("device", device);
            evidence.addProperty("checkpointRef", CHECKPOINT);
            response.add("evidence", evidence);
            FtctlDrActionAnswer answer = mock(FtctlDrActionAnswer.class);
            when(answer.getStatusJson()).thenReturn(response.toString());
            return answer;
        });
    }
}
