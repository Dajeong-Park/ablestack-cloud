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

import java.util.List;
import java.util.Optional;

import com.google.gson.Gson;

public final class SameHostStorageMigrationJournal {
    public enum Stage { PREPARING, COPYING, CUTOVER, ABORTING, COMMITTED }

    private static final String PREFIX = "same-host-v1:";
    private static final Gson GSON = new Gson();

    private final String operationId;
    private final long hostId;
    private final List<Move> moves;
    private Stage stage = Stage.PREPARING;

    public SameHostStorageMigrationJournal(String operationId, long hostId, List<Move> moves) {
        this.operationId = operationId;
        this.hostId = hostId;
        this.moves = List.copyOf(moves);
    }

    public String getOperationId() {
        return operationId;
    }

    public long getHostId() {
        return hostId;
    }

    public List<Move> getMoves() {
        return moves;
    }

    public Stage getStage() {
        return stage;
    }

    public void setStage(Stage stage) {
        this.stage = stage;
    }

    public String encode() {
        return PREFIX + GSON.toJson(this);
    }

    public static Optional<SameHostStorageMigrationJournal> decode(String value) {
        if (value == null || !value.startsWith(PREFIX)) {
            return Optional.empty();
        }
        try {
            SameHostStorageMigrationJournal journal = GSON.fromJson(value.substring(PREFIX.length()), SameHostStorageMigrationJournal.class);
            if (journal == null || journal.operationId == null || journal.hostId <= 0 || journal.stage == null
                    || journal.moves == null || journal.moves.isEmpty() || journal.moves.stream().anyMatch(move ->
                            move == null || move.sourceId <= 0 || move.targetId <= 0 || move.sourceId == move.targetId
                                    || move.sourceUuid == null || move.disk == null || move.disk.getDevice() == null)) {
                return Optional.empty();
            }
            return Optional.of(journal);
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }

    public static final class Move {
        private final long sourceId;
        private final long targetId;
        private final String sourceUuid;
        private final SameHostStorageMigrationCommand.Disk disk;

        public Move(long sourceId, long targetId, String sourceUuid, SameHostStorageMigrationCommand.Disk disk) {
            this.sourceId = sourceId;
            this.targetId = targetId;
            this.sourceUuid = sourceUuid;
            this.disk = disk;
        }

        public long getSourceId() {
            return sourceId;
        }

        public long getTargetId() {
            return targetId;
        }

        public String getSourceUuid() {
            return sourceUuid;
        }

        public SameHostStorageMigrationCommand.Disk getDisk() {
            return disk;
        }
    }
}
