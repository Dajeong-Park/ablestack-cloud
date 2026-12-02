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

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.apache.cloudstack.command.ReconcileMigrateAnswer.RuntimeDisk;

import com.cloud.agent.api.MigrateCommand.MigrateDiskInfo;
import com.cloud.serializer.GsonHelper;
import com.cloud.utils.exception.CloudRuntimeException;

public final class LiveStorageMigrationJournal {
    private static final int VERSION = 1;
    private static final int MAX_VALUE_LENGTH = 5120;

    private final int version;
    private final long sourceHostId;
    private final long destinationHostId;
    private final String transferId;
    private String operationId;
    private final Map<String, RuntimeDisk> originalDisks;
    private final Map<String, MigrateDiskInfo> destinationDisks;
    private final Map<Long, Long> volumeIds;

    public LiveStorageMigrationJournal(long sourceHostId, long destinationHostId, Map<String, RuntimeDisk> originalDisks,
            Map<String, MigrateDiskInfo> destinationDisks, Map<Long, Long> volumeIds) {
        this.version = VERSION;
        this.sourceHostId = sourceHostId;
        this.destinationHostId = destinationHostId;
        this.transferId = UUID.randomUUID().toString();
        this.originalDisks = Map.copyOf(originalDisks);
        this.destinationDisks = Map.copyOf(destinationDisks);
        this.volumeIds = Map.copyOf(volumeIds);
    }

    public long getSourceHostId() {
        return sourceHostId;
    }

    public long getDestinationHostId() {
        return destinationHostId;
    }

    public String getTransferId() {
        return transferId;
    }

    public String getOperationId() {
        return operationId;
    }

    public void setOperationId(String operationId) {
        this.operationId = operationId;
    }

    public Map<Long, Long> getVolumeIds() {
        return volumeIds;
    }

    public Optional<String> getExpectedDestination(String sourceVolumePath) {
        return Optional.ofNullable(destinationDisks.get(sourceVolumePath)).map(MigrateDiskInfo::getSourceText);
    }

    public String encode() {
        String value = GsonHelper.getGson().toJson(this);
        if (value.length() > MAX_VALUE_LENGTH) {
            throw new CloudRuntimeException("Live storage migration exceeds the durable placement record size");
        }
        return value;
    }

    public static Optional<LiveStorageMigrationJournal> decode(String value) {
        try {
            LiveStorageMigrationJournal journal = GsonHelper.getGson().fromJson(value, LiveStorageMigrationJournal.class);
            if (journal != null && journal.version == VERSION && journal.sourceHostId > 0
                    && journal.destinationHostId > 0 && journal.sourceHostId != journal.destinationHostId
                    && journal.originalDisks != null && journal.destinationDisks != null && journal.volumeIds != null
                    && !journal.volumeIds.isEmpty() && journal.destinationDisks.size() == journal.volumeIds.size()
                    && journal.originalDisks.keySet().containsAll(journal.destinationDisks.keySet())) {
                return Optional.of(journal);
            }
        } catch (RuntimeException ignored) {
            // An old or invalid record cannot authorize a power or storage change.
        }
        return Optional.empty();
    }

    public boolean confirmsDestination(ReconcileMigrateAnswer source, ReconcileMigrateAnswer destination) {
        return source != null && source.confirmsInactiveDomain() && matchesDisks(destination, originalDisks, destinationDisks);
    }

    public boolean confirmsSource(ReconcileMigrateAnswer source, ReconcileMigrateAnswer destination) {
        return source != null && source.confirmsFailedSourceTransfer() && destination != null
                && destination.confirmsInactiveDomain() && matchesDisks(source, originalDisks, Map.of());
    }

    public static boolean matchesDisks(ReconcileMigrateAnswer runtime, Map<String, RuntimeDisk> original,
            Map<String, MigrateDiskInfo> placement) {
        if (runtime == null || runtime.getRuntimeDisks() == null || runtime.getRuntimeDisks().size() != original.size()) {
            return false;
        }
        return original.entrySet().stream().allMatch(entry -> {
            RuntimeDisk sourceDisk = entry.getValue();
            MigrateDiskInfo target = placement.get(entry.getKey());
            String path = target == null ? sourceDisk.getSource() : target.getSourceText();
            String format = target == null ? sourceDisk.getFormat() : target.getDriverType().toString();
            return runtime.findLiveDisk(path, format, sourceDisk.getCapacity())
                    .map(disk -> sourceDisk.getDevice().equals(disk.getDevice())).orElse(false);
        });
    }
}
