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
package org.apache.cloudstack.gpu;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.time.Clock;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

final class HostGpuUsageCache {
    private static final Logger LOGGER = LogManager.getLogger(HostGpuUsageCache.class);
    static final long POLL_SECONDS = 30;
    private static final long POLL_MILLIS = TimeUnit.SECONDS.toMillis(POLL_SECONDS);
    private static final long HISTORY_MILLIS = TimeUnit.MINUTES.toMillis(15);
    private static final int MAX_SAMPLES = 31;

    static final class Device {
        private final String id;
        private final String address;
        private final boolean virtual;
        private final Long vmId;
        private final boolean active;
        private final boolean available;
        private final String owner;

        Device(String id, String address, boolean virtual, Long vmId, boolean active, boolean available) {
            this(id, address, virtual, vmId, active, available, null);
        }

        Device(String id, String address, boolean virtual, Long vmId, boolean active, boolean available, String owner) {
            this.id = id;
            this.address = address;
            this.virtual = virtual;
            this.vmId = vmId;
            this.active = active;
            this.available = available;
            this.owner = owner;
        }

        String address() {
            return address;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof Device)) {
                return false;
            }
            Device device = (Device) other;
            return id.equals(device.id) && address.equals(device.address) && virtual == device.virtual &&
                    Objects.equals(vmId, device.vmId) && active == device.active && available == device.available &&
                    Objects.equals(owner, device.owner);
        }

        @Override
        public int hashCode() {
            return Objects.hash(id, address, virtual, vmId, active, available, owner);
        }
    }

    private final Clock clock;
    private final boolean includeMemoryHistory;
    private final Cache<Long, HostHistory> hosts = CacheBuilder.newBuilder()
            .maximumSize(1024).expireAfterAccess(15, TimeUnit.MINUTES).build();

    HostGpuUsageCache(Clock clock) {
        this(clock, false);
    }

    HostGpuUsageCache(Clock clock, boolean includeMemoryHistory) {
        this.clock = clock;
        this.includeMemoryHistory = includeMemoryHistory;
    }

    void invalidate(long scope) {
        hosts.invalidate(scope);
    }

    JsonObject read(long hostId, Supplier<List<Device>> inventory, Supplier<JsonObject> collector) {
        HostHistory host = hosts.asMap().computeIfAbsent(hostId, unused -> new HostHistory());
        synchronized (host) {
            long now = clock.millis();
            List<Device> devices = inventory.get();
            if (!devices.isEmpty() && now >= host.nextPoll) {
                host.nextPoll = now + POLL_MILLIS;
                try {
                    JsonObject snapshot = collector.get();
                    List<Device> current = inventory.get();
                    host.measure(devices, current, snapshot, now, includeMemoryHistory);
                    devices = current;
                    host.failed = false;
                } catch (RuntimeException error) {
                    host.failed = true;
                    LOGGER.debug("GPU usage collection failed for host {}", hostId, error);
                }
            }
            host.readings.keySet().retainAll(devices);
            JsonObject response = new JsonObject();
            response.addProperty("intervalSeconds", TimeUnit.MILLISECONDS.toSeconds(POLL_MILLIS));
            JsonObject records = new JsonObject();
            for (Device device : devices) {
                Reading reading = host.readings.get(device);
                JsonObject record = new JsonObject();
                record.addProperty("status", status(device, reading, host.failed));
                if (reading != null && reading.latest != null && reading.observedAt >= now - HISTORY_MILLIS) {
                    record.addProperty("observedAt", reading.observedAt);
                    record.add("metrics", reading.latest);
                    JsonArray samples = new JsonArray();
                    reading.samples.stream().filter(p -> p.get("observedAt").getAsLong() >= now - HISTORY_MILLIS)
                            .forEach(samples::add);
                    record.add("history", samples);
                }
                records.add(device.id, record);
            }
            response.add("devices", records);
            return response;
        }
    }

    private static String status(Device device, Reading reading, boolean failed) {
        if (!device.available) {
            return "unavailable";
        }
        if (device.virtual && !device.active) {
            return "inactive";
        }
        if (failed) {
            return reading != null && reading.latest != null ? "stale" : "failed";
        }
        return reading == null ? "pending" : reading.status;
    }

    private static final class HostHistory {
        private final Map<Device, Reading> readings = new HashMap<>();
        private long nextPoll = Long.MIN_VALUE;
        private boolean failed;

        private void measure(List<Device> before, List<Device> current, JsonObject snapshot, long now, boolean includeMemoryHistory) {
            JsonObject reported = snapshot.getAsJsonObject("devices");
            long observedAt = numeric(snapshot, "observedAt", now);
            if (observedAt > now + POLL_MILLIS || observedAt < now - HISTORY_MILLIS) {
                observedAt = now;
            }
            for (Device device : current) {
                if (!before.contains(device) || !device.available || (device.virtual && !device.active)) {
                    readings.remove(device);
                    continue;
                }
                JsonElement element = reported.get(device.address);
                JsonObject value = element == null ? null : element.getAsJsonObject();
                String expectedScope = device.virtual ? "vgpu" : "physical";
                if (value == null || !expectedScope.equals(value.get("scope").getAsString())) {
                    readings.remove(device);
                    readings.put(device, new Reading(device.virtual ? "unsupported" : "unavailable"));
                    continue;
                }
                JsonObject metrics = value.getAsJsonObject("metrics");
                Reading reading = readings.computeIfAbsent(device, unused -> new Reading("pending"));
                reading.record(value.get("status").getAsString(), metrics, observedAt, includeMemoryHistory);
            }
        }
    }

    private static long numeric(JsonObject object, String key, long fallback) {
        JsonElement value = object.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()
                ? value.getAsLong() : fallback;
    }

    private static final class Reading {
        private final ArrayDeque<JsonObject> samples = new ArrayDeque<>();
        private String status;
        private JsonObject latest;
        private long observedAt;

        private Reading(String status) {
            this.status = status;
        }

        private void record(String state, JsonObject metrics, long time, boolean includeMemoryHistory) {
            status = state;
            latest = metrics.entrySet().isEmpty() ? null : metrics;
            observedAt = time;
            long utilization = numeric(metrics, "utilizationPercent", -1);
            long utilizationAt = numeric(metrics, "utilizationObservedAt", time);
            boolean hasUtilization = utilization >= 0 && utilization <= 100 && utilizationAt <= time + POLL_MILLIS &&
                    utilizationAt >= time - HISTORY_MILLIS;
            long used = numeric(metrics, "memoryUsedBytes", -1);
            long total = numeric(metrics, "memoryTotalBytes", -1);
            boolean hasMemory = includeMemoryHistory && used >= 0;
            if (!hasUtilization && !hasMemory) {
                return;
            }
            long sampleAt = hasMemory ? time : utilizationAt;
            if (!samples.isEmpty() && sampleAt <= samples.getLast().get("observedAt").getAsLong()) {
                return;
            }
            JsonObject sample = new JsonObject();
            sample.addProperty("observedAt", sampleAt);
            if (hasUtilization) {
                sample.addProperty("utilizationPercent", utilization);
            }
            if (hasMemory) {
                sample.addProperty("memoryUsedBytes", used);
                if (total > 0) {
                    sample.addProperty("memoryTotalBytes", total);
                }
            }
            samples.add(sample);
            while (samples.size() > MAX_SAMPLES || samples.getFirst().get("observedAt").getAsLong() < time - HISTORY_MILLIS) {
                samples.removeFirst();
            }
        }
    }
}
