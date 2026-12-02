//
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
//

package org.apache.cloudstack.command;

import com.cloud.vm.VirtualMachine;

import java.util.List;
import java.util.Optional;

public class ReconcileMigrateAnswer extends ReconcileAnswer {

    Long hostId;
    String vmName;
    VirtualMachine.State vmState;
    List<String> vmDisks;
    private List<RuntimeDisk> runtimeDisks;
    private boolean migrationFailedOnSource;

    public ReconcileMigrateAnswer() {
    }

    public ReconcileMigrateAnswer(String vmName, VirtualMachine.State vmState) {
        this.vmName = vmName;
        this.vmState = vmState;
    }

    public Long getHostId() {
        return hostId;
    }

    public void setHostId(Long hostId) {
        this.hostId = hostId;
    }

    public String getVmName() {
        return vmName;
    }

    public VirtualMachine.State getVmState() {
        return vmState;
    }

    public void setVmState(VirtualMachine.State vmState) {
        this.vmState = vmState;
    }

    public List<String> getVmDisks() {
        return vmDisks;
    }

    public void setVmDisks(List<String> vmDisks) {
        this.vmDisks = vmDisks;
    }

    // Null means that runtime evidence was unavailable. An empty list with Stopped
    // means this agent positively confirmed that the identified domain is inactive.
    public List<RuntimeDisk> getRuntimeDisks() {
        return runtimeDisks;
    }

    public void setRuntimeDisks(List<RuntimeDisk> runtimeDisks) {
        this.runtimeDisks = runtimeDisks;
    }

    public Optional<RuntimeDisk> findLiveDisk(String source, String format, long capacity) {
        if (vmState != VirtualMachine.State.Running || runtimeDisks == null) {
            return Optional.empty();
        }
        return runtimeDisks.stream().filter(disk -> source.equals(disk.getSource())
                && format.equalsIgnoreCase(disk.getFormat()) && capacity == disk.getCapacity()).findFirst();
    }

    public boolean confirmsInactiveDomain() {
        return vmState == VirtualMachine.State.Stopped && runtimeDisks != null && runtimeDisks.isEmpty();
    }

    public boolean confirmsFailedSourceTransfer() {
        return migrationFailedOnSource;
    }

    public void setMigrationFailedOnSource(boolean failed) {
        migrationFailedOnSource = failed;
    }

    public static class RuntimeDisk {
        private final String device;
        private final String source;
        private final String format;
        private final long capacity;

        public RuntimeDisk(String device, String source, String format, long capacity) {
            this.device = device;
            this.source = source;
            this.format = format;
            this.capacity = capacity;
        }

        public String getDevice() {
            return device;
        }

        public String getSource() {
            return source;
        }

        public String getFormat() {
            return format;
        }

        public long getCapacity() {
            return capacity;
        }
    }
}
