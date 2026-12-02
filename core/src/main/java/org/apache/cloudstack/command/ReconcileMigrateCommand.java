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

package org.apache.cloudstack.command;

public class ReconcileMigrateCommand extends ReconcileCommand {

    private final String vmName;
    private final String vmUuid;
    private final String transferId;
    private final boolean releaseTransferRecord;

    public ReconcileMigrateCommand(String vmName) {
        this(vmName, null);
    }

    public ReconcileMigrateCommand(String vmName, String vmUuid) {
        this(vmName, vmUuid, null);
    }

    public ReconcileMigrateCommand(String vmName, String vmUuid, String transferId) {
        this(vmName, vmUuid, transferId, false);
    }

    public ReconcileMigrateCommand(String vmName, String vmUuid, String transferId, boolean releaseTransferRecord) {
        this.vmName = vmName;
        this.vmUuid = vmUuid;
        this.transferId = transferId;
        this.releaseTransferRecord = releaseTransferRecord;
    }

    public String getVmName() {
        return vmName;
    }

    public String getVmUuid() {
        return vmUuid;
    }

    public String getTransferId() {
        return transferId;
    }

    public boolean isReleaseTransferRecord() {
        return releaseTransferRecord;
    }
}
