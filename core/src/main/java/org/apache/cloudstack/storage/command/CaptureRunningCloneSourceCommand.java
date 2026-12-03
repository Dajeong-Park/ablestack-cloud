/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

package org.apache.cloudstack.storage.command;

import java.util.List;

import com.cloud.agent.api.Command;

import org.apache.cloudstack.storage.command.PrepareSharedMountPointCloneCommand.VolumeCloneSpec;
import org.apache.cloudstack.storage.to.PrimaryDataStoreTO;

public class CaptureRunningCloneSourceCommand extends Command {
    private final PrimaryDataStoreTO store;
    private final String vmName;
    private final String vmUuid;
    private final String operationId;
    private final List<VolumeCloneSpec> disks;

    public CaptureRunningCloneSourceCommand(PrimaryDataStoreTO store, String vmName, String vmUuid,
            String operationId, List<VolumeCloneSpec> disks) {
        this.store = store;
        this.vmName = vmName;
        this.vmUuid = vmUuid;
        this.operationId = operationId;
        this.disks = List.copyOf(disks);
    }

    public PrimaryDataStoreTO getStore() { return store; }

    public String getVmName() { return vmName; }

    public String getVmUuid() { return vmUuid; }

    public String getOperationId() { return operationId; }

    public List<VolumeCloneSpec> getDisks() { return disks; }

    @Override
    public boolean executeInSequence() {
        return true;
    }
}
