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
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.cloud.agent.api.GetVmObservationBatchAnswer;
import com.cloud.agent.api.GetVmObservationBatchCommand;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Single-writer, in-memory host cursor. A new process always starts a new source epoch. */
final class VmObservationCollector {
    static final int PAGE_LIMIT = 100;
    static final int BYTE_LIMIT = 256 * 1024;
    static final int MAX_PENDING = 4096;
    static final long RETENTION_MS = 3600000L;
    private static final int READ_LIMIT = 4 * 1024 * 1024;
    private static final int LINE_LIMIT = 65536;
    private static final int ANCHOR = 64;
    private static final Pattern SETTING = Pattern.compile("(HANGCTL_[A-Z0-9_]+)=(?:\"([^\"$\u0060]*)\"|'([^']*)'|([a-zA-Z0-9._/-]+))");
    private final Path source;
    private final Path bootFile;
    private final Path uptime;
    private final Path config;
    private final Map<String, ObjectNode> latest = new LinkedHashMap<>();
    private final Deque<ObjectNode> pending = new ArrayDeque<>();
    private VmObservationStream stream;
    private String boot;
    private String epoch;
    private Object fileKey;
    private long offset;
    private byte[] anchor = new byte[0];
    private long assigned;
    private long acknowledged;
    private long offered;
    private boolean gap;
    private boolean droppingOversize;
    private boolean snapshotRequired;

    VmObservationCollector() {
        this(Path.of("/var/log/ablestack-vm-hangctl/events.log"), Path.of("/proc/sys/kernel/random/boot_id"),
                Path.of("/proc/uptime"), Path.of("/etc/ablestack/ablestack-vm-hangctl.conf"));
    }

    // Package-private paths allow a filesystem fixture, never command parameters.
    VmObservationCollector(Path source, Path bootFile, Path uptime, Path config) {
        this.source = source;
        this.bootFile = bootFile;
        this.uptime = uptime;
        this.config = config;
    }

    private long uptimeMillis() throws IOException {
        return new BigDecimal(Files.readString(uptime).split(" ", 2)[0]).movePointRight(3).longValueExact();
    }

    GetVmObservationBatchAnswer poll(GetVmObservationBatchCommand command) throws IOException {
        String currentBoot = Files.readString(bootFile).trim();
        long now = uptimeMillis();
        if (now < 0 || !UUID.fromString(currentBoot).toString().equals(currentBoot)) {
            throw new IOException("Invalid host clock");
        }
        if (!currentBoot.equals(boot)) {
            boot = currentBoot;
            reset();
        }
        if (epoch.equals(command.getAckEpoch())) {
            long ack = command.getAckSequence();
            if (ack > offered || ack < 0) {
                return new GetVmObservationBatchAnswer(command, false, "INVALID_ACK", epoch, acknowledged, gap, "[]");
            }
            if (ack >= acknowledged) {
                while (!pending.isEmpty() && pending.peekFirst().get("seq").longValue() <= ack) {
                    pending.removeFirst();
                }
                acknowledged = ack;
                gap = !pending.isEmpty() && pending.peekFirst().path("bootstrap").asBoolean();
            }
        }
        if (!pending.isEmpty() && age(pending.peekFirst(), now) > RETENTION_MS) {
            resync(now);
        }
        if (pending.isEmpty()) {
            try {
                ingest(now);
            } catch (IOException | RuntimeException failure) {
                // A partial read must never publish a cursor ahead of a failed batch.
                reset();
                throw failure;
            }
        }
        return page(command, uptimeMillis());
    }

    private void reset() {
        stream = new VmObservationStream(boot);
        latest.clear();
        fileKey = null;
        seek(0);
        resync(0);
    }

    private void seek(long position) {
        offset = position;
        anchor = new byte[0];
        droppingOversize = false;
    }

    private void resync(long now) {
        epoch = UUID.randomUUID().toString();
        acknowledged = 0;
        offered = 0;
        assigned = 0;
        gap = true;
        snapshotRequired = false;
        pending.clear();
        latest.values().removeIf(row -> age(row, now) > RETENTION_MS);
        latest.values().forEach(row -> enqueue(row, true));
    }

    private void enqueue(ObjectNode row, boolean bootstrap) {
        pending.addLast(row.deepCopy().put("seq", ++assigned).put("bootstrap", bootstrap));
    }

    private void ingest(long now) throws IOException {
        BasicFileAttributes attrs = attributes(source);
        stream.setGlobalDisabled(observationOnly());
        if (fileKey != null && !fileKey.equals(attrs.fileKey())) {
            Path rotated = source.resolveSibling(source.getFileName() + ".1");
            if (Files.exists(rotated, LinkOption.NOFOLLOW_LINKS) && fileKey.equals(attributes(rotated).fileKey())
                    && resume(rotated, now) && offset == Files.size(rotated)) {
                fileKey = attrs.fileKey();
                seek(0);
            } else {
                reset();
            }
        }
        if (fileKey == null || !resume(source, now)) {
            reset();
            stream.setGlobalDisabled(observationOnly());
            snapshotRequired = true;
            fileKey = attrs.fileKey();
            long start = Math.max(0, attrs.size() - READ_LIMIT);
            seek(start);
            droppingOversize = start > 0;
            read(source, now);
        }
        if (snapshotRequired) {
            resync(now);
        }
        if (!fileKey.equals(attributes(source).fileKey())) {
            throw new IOException("Source changed during collection");
        }
    }

    private static BasicFileAttributes attributes(Path path) throws IOException {
        BasicFileAttributes attrs = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!attrs.isRegularFile() || attrs.fileKey() == null) {
            throw new IOException("Unsupported event source");
        }
        return attrs;
    }

    private boolean resume(Path file, long now) throws IOException {
        if (attributes(file).size() < offset) {
            return false;
        }
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            if (!Arrays.equals(anchor, suffix(channel))) {
                return false;
            }
        }
        read(file, now);
        return true;
    }

    private byte[] suffix(FileChannel channel) throws IOException {
        ByteBuffer tail = ByteBuffer.allocate((int)Math.min(offset, ANCHOR));
        channel.position(offset - tail.capacity());
        while (tail.hasRemaining()) {
            if (channel.read(tail) <= 0) {
                throw new IOException("Truncated event source");
            }
        }
        return tail.array();
    }

    private void read(Path file, long now) throws IOException {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            channel.position(offset);
            int budget = (int)Math.min(READ_LIMIT, Math.max(0, channel.size() - offset));
            ByteBuffer buffer = ByteBuffer.allocate(budget);
            while (buffer.hasRemaining() && channel.read(buffer) > 0) {
                // Bounded read; an incomplete final line is retried on the next poll.
            }
            // A row can be appended between polling the clock and reading this buffer.
            long through = Math.max(now, uptimeMillis());
            int start = 0;
            byte[] bytes = buffer.array();
            for (int i = 0; i < buffer.position(); i++) {
                if (bytes[i] == '\n') {
                    if (!droppingOversize) {
                        ObjectNode sample = stream.accept(Arrays.copyOfRange(bytes, start, i), through);
                        if (sample != null && age(sample, now) <= RETENTION_MS) {
                            String uuid = sample.get("vm_uuid").textValue();
                            latest.put(uuid, sample);
                            if (latest.size() > MAX_PENDING) {
                                latest.remove(latest.keySet().iterator().next());
                                stream.lost();
                            }
                            if (!snapshotRequired) {
                                enqueue(sample, false);
                            }
                            if (pending.size() > MAX_PENDING) {
                                stream.lost();
                                snapshotRequired = true;
                            }
                        }
                    }
                    droppingOversize = false;
                    start = i + 1;
                } else if (!droppingOversize && i - start >= LINE_LIMIT) {
                    stream.lost();
                    droppingOversize = true;
                }
            }
            offset += droppingOversize ? buffer.position() : start;
            anchor = suffix(channel);
        }
    }

    private static long age(ObjectNode row, long now) {
        return Math.max(0, now - row.get("boottime_ms").longValue());
    }

    private GetVmObservationBatchAnswer page(GetVmObservationBatchCommand command, long now) {
        StringBuilder payload = new StringBuilder("[");
        int size = 2;
        int count = 0;
        long last = acknowledged;
        for (ObjectNode row : pending) {
            // Only the approved ASCII vocabulary, counters and identifiers can reach the wire.
            String serialized = row.deepCopy().put("age_ms", age(row, now)).toString();
            int length = serialized.getBytes(StandardCharsets.UTF_8).length + (count == 0 ? 0 : 1);
            if (count == PAGE_LIMIT || size + length > BYTE_LIMIT) {
                break;
            }
            if (count++ > 0) {
                payload.append(',');
            }
            payload.append(serialized);
            size += length;
            last = row.get("seq").longValue();
        }
        offered = Math.max(offered, last);
        return new GetVmObservationBatchAnswer(command, true, count == 0 ? "EMPTY" : "OK",
                epoch, last, gap, payload.append(']').toString(), stream.skipped());
    }

    // hangctl configuration is shell input. Only an inert, unambiguous list
    // of literal assignments can verify policy; never source or evaluate it.
    private boolean observationOnly() {
        try {
            if (attributes(config).size() > LINE_LIMIT || !Files.getOwner(config).getName().equals("root")
                    || ((int)Files.getAttribute(config, "unix:mode") & 0022) != 0) {
                return false;
            }
            Map<String, String> flags = new LinkedHashMap<>();
            String contents;
            try (FileChannel channel = FileChannel.open(config, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
                ByteBuffer buffer = ByteBuffer.allocate(LINE_LIMIT + 1);
                while (buffer.hasRemaining() && channel.read(buffer) > 0) {
                    // Read at most one configuration even if the file changes concurrently.
                }
                if (!buffer.hasRemaining()) {
                    return false;
                }
                contents = StandardCharsets.UTF_8.newDecoder().decode(buffer.flip()).toString();
            }
            for (String line : contents.split("\\R")) {
                String value = line.trim();
                if (value.isEmpty() || value.startsWith("#")) {
                    continue;
                }
                Matcher assignment = SETTING.matcher(value);
                if (!assignment.matches()) {
                    return false;
                }
                String key = assignment.group(1);
                if (key.equals("HANGCTL_AUTO_RECOVERY_ENABLED") || key.equals("HANGCTL_LIBVIRTD_RESTART_ENABLED")) {
                    String literal = assignment.group(2);
                    if (literal == null) {
                        literal = assignment.group(3) == null ? assignment.group(4) : assignment.group(3);
                    }
                    if (flags.put(key, literal) != null) {
                        return false;
                    }
                }
            }
            return "0".equals(flags.getOrDefault("HANGCTL_AUTO_RECOVERY_ENABLED", "0"))
                    && "0".equals(flags.get("HANGCTL_LIBVIRTD_RESTART_ENABLED"));
        } catch (IOException | SecurityException unavailable) {
            return false;
        }
    }
}
