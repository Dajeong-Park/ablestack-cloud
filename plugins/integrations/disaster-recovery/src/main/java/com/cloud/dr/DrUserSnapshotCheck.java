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
import java.util.UUID;

import javax.inject.Inject;

import org.apache.cloudstack.storage.datastore.db.StoragePoolVO;

import com.cloud.agent.AgentManager;
import com.cloud.agent.api.Answer;
import com.cloud.agent.api.FtctlDrActionAnswer;
import com.cloud.agent.api.FtctlDrActionCommand;
import com.cloud.dr.cluster.DrVmOperationGuard.SourceAuthority;
import com.cloud.dr.cluster.DrVolumeOperationGuard.Operation;
import com.cloud.dr.inventory.DrMoldInventoryClient;
import com.cloud.exception.InvalidParameterValueException;
import com.cloud.storage.VolumeVO;
import com.cloud.vm.VMInstanceVO;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

public class DrUserSnapshotCheck {
    private static final String CONTRACT = "dr-user-snapshot-v1";
    private static final String UNAVAILABLE = "DR_USER_SNAPSHOT_EVIDENCE_UNAVAILABLE";
    private static final Set<String> HOST_REJECTIONS = Set.of(
            "DR_USER_SNAPSHOT_AUTHORITY_CHANGED", "DR_USER_SNAPSHOT_BASELINE_CHANGED",
            "DR_USER_SNAPSHOT_WORKER_BUSY", "DR_USER_SNAPSHOT_BLOCK_JOB_ACTIVE",
            "DR_USER_SNAPSHOT_VOLUME_CHANGED", "DR_USER_SNAPSHOT_DR_OWNED",
            "DR_USER_SNAPSHOT_NAME_OCCUPIED", UNAVAILABLE);

    @Inject private AgentManager agentManager;

    void verify(VolumeVO volume, VMInstanceVO vm, StoragePoolVO pool, SourceAuthority authority,
            String planUuid, Operation operation, String snapshotName) {
        if (authority == null || !authority.isConfirmed() || authority.getRunUuid() != null
                || !DrConstants.AUTHORITY_SIDE_SOURCE.equals(authority.getSide())
                || authority.getGeneration() == null || !planUuid.equals(authority.getPlanUuid())
                || !vm.getUuid().equals(authority.getVmUuid())) {
            throw denied("DR_USER_SNAPSHOT_AUTHORITY_CHANGED");
        }
        String checkpoint = authority.getCheckpointRef();
        if (checkpoint == null || !checkpoint.startsWith("ftctl:" + planUuid + ":")) {
            throw denied("DR_USER_SNAPSHOT_BASELINE_CHANGED");
        }
        if (pool == null || pool.getPoolType() == null) {
            throw denied(UNAVAILABLE);
        }
        String locator = DrMoldInventoryClient.canonicalStoragePath(pool.getPoolType().name(), pool.getPath(), volume.getPath());
        if (locator == null || !locator.startsWith("rbd:") || vm.getHostId() == null) {
            throw denied(UNAVAILABLE);
        }

        String runUuid = UUID.randomUUID().toString();
        JsonObject request = new JsonObject();
        request.addProperty("contractVersion", CONTRACT);
        request.addProperty("planUuid", planUuid);
        request.addProperty("runUuid", runUuid);
        request.addProperty("sourceVmUuid", vm.getUuid());
        request.addProperty("sourceInstanceName", vm.getInstanceName());
        request.addProperty("authorityGeneration", authority.getGeneration());
        request.addProperty("checkpointRef", checkpoint);
        request.addProperty("kind", "VOLUME");
        request.addProperty("device", locator);
        request.addProperty("operation", operation == Operation.SNAPSHOT_DELETE ? "DELETE" : "CREATE");
        if (snapshotName != null) {
            request.addProperty("snapshotName", snapshotName);
        }

        FtctlDrActionCommand command = new FtctlDrActionCommand(FtctlDrActionCommand.Action.USER_SNAPSHOT_CHECK, planUuid, runUuid);
        command.setArtifactSpecJson(request.toString());
        command.setWaitForCompletion(true);
        command.setWait(18);
        Answer answer = agentManager.easySend(vm.getHostId(), command);
        if (!(answer instanceof FtctlDrActionAnswer) || ((FtctlDrActionAnswer) answer).getStatusJson() == null) {
            throw denied(UNAVAILABLE);
        }
        JsonObject proof;
        try {
            proof = JsonParser.parseString(((FtctlDrActionAnswer) answer).getStatusJson()).getAsJsonObject();
        } catch (RuntimeException invalid) {
            throw denied(UNAVAILABLE);
        }
        if (!CONTRACT.equals(text(proof, "contractVersion")) || !planUuid.equals(text(proof, "planUuid"))
                || !runUuid.equals(text(proof, "runUuid"))) {
            throw denied(UNAVAILABLE);
        }
        if (!"true".equals(text(proof, "ready"))) {
            String reason = text(proof, "error_code");
            throw denied(reason != null && HOST_REJECTIONS.contains(reason) ? reason : UNAVAILABLE);
        }
        JsonObject evidence = proof.has("evidence") && proof.get("evidence").isJsonObject() ? proof.getAsJsonObject("evidence") : new JsonObject();
        if (!"RBD".equals(text(evidence, "provider")) || !locator.equals(text(evidence, "device"))
                || !checkpoint.equals(text(evidence, "checkpointRef"))) {
            throw denied(UNAVAILABLE);
        }
    }

    private static String text(JsonObject object, String key) {
        return object.has(key) && object.get(key).isJsonPrimitive() ? object.get(key).getAsString() : null;
    }

    private static InvalidParameterValueException denied(String reason) {
        return new InvalidParameterValueException(reason + ": The protected source volume is not ready for this snapshot operation");
    }
}
