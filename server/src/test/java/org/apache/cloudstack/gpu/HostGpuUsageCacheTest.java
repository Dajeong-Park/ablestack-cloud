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

import com.google.gson.JsonObject;
import org.junit.Test;

import java.time.Clock;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class HostGpuUsageCacheTest {
    private static final String ADDRESS = "mdev-test";
    private final Clock clock = mock(Clock.class);
    private final HostGpuUsageCache cache = new HostGpuUsageCache(clock);

    @Test
    public void retainsZeroPercentAcrossCachedReads() {
        HostGpuUsageCache.Device device = new HostGpuUsageCache.Device("device", ADDRESS, true, 2L, true, true);
        when(clock.millis()).thenReturn(100_000L, 102_000L);
        AtomicInteger calls = new AtomicInteger();
        var collector = (java.util.function.Supplier<JsonObject>) () -> {
            calls.incrementAndGet();
            return snapshot("vgpu");
        };

        JsonObject first = cache.read(1, () -> List.of(device), collector);
        JsonObject record = first.getAsJsonObject("devices").getAsJsonObject("device");
        assertEquals("available", record.get("status").getAsString());
        assertEquals(0, record.getAsJsonObject("metrics").get("utilizationPercent").getAsInt());
        assertEquals(1, record.getAsJsonArray("history").size());
        cache.read(1, () -> List.of(device), collector);
        assertEquals(1, calls.get());
    }

    @Test
    public void assignmentChangeDuringCollectionDropsOldData() {
        HostGpuUsageCache.Device before = new HostGpuUsageCache.Device("device", ADDRESS, true, 2L, true, true);
        HostGpuUsageCache.Device after = new HostGpuUsageCache.Device("device", ADDRESS, true, 3L, true, true);
        when(clock.millis()).thenReturn(100_000L);
        AtomicInteger calls = new AtomicInteger();
        JsonObject result = cache.read(1, () -> List.of(calls.incrementAndGet() == 1 ? before : after),
                () -> snapshot("vgpu"));
        JsonObject record = result.getAsJsonObject("devices").getAsJsonObject("device");
        assertEquals("pending", record.get("status").getAsString());
        assertFalse(record.has("metrics"));
    }

    @Test
    public void physicalSampleCannotBeAttributedToVgpu() {
        HostGpuUsageCache.Device device = new HostGpuUsageCache.Device("device", ADDRESS, true, 2L, true, true);
        when(clock.millis()).thenReturn(100_000L);
        JsonObject result = cache.read(1, () -> List.of(device), () -> snapshot("physical"));
        JsonObject record = result.getAsJsonObject("devices").getAsJsonObject("device");
        assertEquals("unsupported", record.get("status").getAsString());
        assertFalse(record.has("metrics"));
    }

    @Test
    public void vmGenerationChangeClearsPriorAttachmentMetrics() {
        HostGpuUsageCache scoped = new HostGpuUsageCache(clock, true);
        HostGpuUsageCache.Device first = new HostGpuUsageCache.Device("device", ADDRESS, true, 2L, true, true, "host:boot:1");
        HostGpuUsageCache.Device next = new HostGpuUsageCache.Device("device", ADDRESS, true, 2L, true, true, "host:boot:2");
        when(clock.millis()).thenReturn(100_000L, 101_000L);
        scoped.read(2, () -> List.of(first), () -> snapshot("vgpu"));
        JsonObject current = scoped.read(2, () -> List.of(next), () -> snapshot("vgpu"));
        JsonObject device = current.getAsJsonObject("devices").getAsJsonObject("device");
        assertEquals("pending", device.get("status").getAsString());
        assertFalse(device.has("metrics"));
    }

    @Test
    public void vmUsageRetainsMemoryHistoryWithoutAComputeSample() {
        HostGpuUsageCache scoped = new HostGpuUsageCache(clock, true);
        HostGpuUsageCache.Device device = new HostGpuUsageCache.Device("device", ADDRESS, true, 2L, true, true, "run");
        when(clock.millis()).thenReturn(100_000L);
        JsonObject snapshot = snapshot("vgpu");
        JsonObject values = snapshot.getAsJsonObject("devices").getAsJsonObject(ADDRESS).getAsJsonObject("metrics");
        values.remove("utilizationPercent");
        values.addProperty("memoryUsedBytes", 0);
        values.addProperty("memoryTotalBytes", 104857600);
        JsonObject result = scoped.read(2, () -> List.of(device), () -> snapshot);
        JsonObject sample = result.getAsJsonObject("devices").getAsJsonObject("device").getAsJsonArray("history")
                .get(0).getAsJsonObject();
        assertEquals(0, sample.get("memoryUsedBytes").getAsInt());
        assertFalse(sample.has("utilizationPercent"));
    }

    private JsonObject snapshot(String scope) {
        JsonObject result = new JsonObject();
        result.addProperty("observedAt", 100_000L);
        JsonObject records = new JsonObject();
        JsonObject reading = new JsonObject();
        reading.addProperty("status", "available");
        reading.addProperty("scope", scope);
        JsonObject metrics = new JsonObject();
        metrics.addProperty("utilizationPercent", 0);
        reading.add("metrics", metrics);
        records.add(ADDRESS, reading);
        result.add("devices", records);
        return result;
    }
}
