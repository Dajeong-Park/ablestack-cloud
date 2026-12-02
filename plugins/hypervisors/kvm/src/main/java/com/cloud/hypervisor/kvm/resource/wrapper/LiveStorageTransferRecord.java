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
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

final class LiveStorageTransferRecord {
    private static final Path DIRECTORY = Path.of("/run/cloudstack-live-storage-migration");
    private static final Optional<Instant> AGENT_STARTED = ProcessHandle.current().info().startInstant();

    private LiveStorageTransferRecord() {
    }

    static synchronized Path begin(String vmUuid, String transferId) throws IOException {
        Path record = path(vmUuid, transferId);
        try {
            Files.createDirectory(DIRECTORY, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        } catch (FileAlreadyExistsException ignored) {
            // Verify the pre-existing private directory before using it.
        }
        requirePrivateDirectory();
        Files.createFile(record, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        Files.writeString(record, "STARTED");
        return record;
    }

    static synchronized void finish(Path record, boolean succeeded) throws IOException {
        requirePrivateDirectory();
        if (!Files.isRegularFile(record, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        Path draft = Files.createTempFile(DIRECTORY, "transfer-", ".tmp",
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        try {
            Files.writeString(draft, succeeded ? "SUCCEEDED" : "FAILED");
            Files.move(draft, record, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(draft);
        }
    }

    static boolean failed(String vmUuid, String transferId, boolean sourceIdle) {
        if (transferId == null) {
            return false;
        }
        try {
            requirePrivateDirectory();
            Path record = path(vmUuid, transferId);
            if (!Files.isRegularFile(record, LinkOption.NOFOLLOW_LINKS) || Files.size(record) > 9) {
                return false;
            }
            String state = Files.readString(record);
            return "FAILED".equals(state) || sourceIdle && abandoned(state,
                    Files.getLastModifiedTime(record, LinkOption.NOFOLLOW_LINKS).toInstant(), AGENT_STARTED);
        } catch (IOException | RuntimeException ignored) {
            return false;
        }
    }

    static boolean abandoned(String state, Instant recorded, Optional<Instant> agentStarted) {
        // The source must also be idle. Management independently verifies both hosts and every disk.
        return "STARTED".equals(state) && agentStarted.filter(recorded::isBefore).isPresent();
    }

    static synchronized void release(String vmUuid, String transferId) throws IOException {
        if (transferId == null || !Files.exists(DIRECTORY, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        requirePrivateDirectory();
        Path record = path(vmUuid, transferId);
        if (Files.isRegularFile(record, LinkOption.NOFOLLOW_LINKS) && Files.size(record) <= 9
                && java.util.Set.of("STARTED", "FAILED", "SUCCEEDED").contains(Files.readString(record))) {
            Files.deleteIfExists(record);
        }
    }

    private static Path path(String vmUuid, String transferId) {
        return DIRECTORY.resolve(UUID.fromString(vmUuid) + "-" + UUID.fromString(transferId) + ".state");
    }

    private static void requirePrivateDirectory() throws IOException {
        if (!Files.isDirectory(DIRECTORY, LinkOption.NOFOLLOW_LINKS)
                || !Files.getOwner(DIRECTORY, LinkOption.NOFOLLOW_LINKS).equals(Files.getOwner(Path.of("/proc/self")))
                || !Files.getPosixFilePermissions(DIRECTORY, LinkOption.NOFOLLOW_LINKS).equals(PosixFilePermissions.fromString("rwx------"))) {
            throw new IOException("Unsafe live storage migration record directory");
        }
    }
}
