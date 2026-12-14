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
package com.cloud.vm.observation;

import java.io.IOException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.cloud.vm.dao.VmObservationDao.Current;
import com.cloud.vm.dao.VmObservationDao.Target;
import com.cloud.vm.observation.VmObservationPage.Sample;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

final class VmObservationState {
    private final VmObservationEvents events;

    VmObservationState(VmObservationEvents events) {
        this.events = events;
    }

    private ObjectNode payload(Current row) {
        try {
            return (ObjectNode) VmObservationPage.JSON.readTree(row.payloadJson);
        } catch (IOException | ClassCastException e) {
            throw new IllegalStateException("Invalid stored observation");
        }
    }

    private static long age(Current row, long now) {
        return now < row.receivedAt ? Long.MAX_VALUE : now - row.receivedAt + row.ageAtReceiveMs;
    }

    boolean expire(Target target, long now, long ttl) {
        Current row = target.current;
        if (row == null || "STALE".equals(row.availability) || age(row, now) < ttl) {
            return false;
        }
        ObjectNode data = payload(row);
        events.expire(target, data);
        row.payloadJson = data.toString();
        return true;
    }

    boolean accept(Target target, Sample sample, String epoch, boolean gap, long now, long transportMs, long ttl) {
        long ageAtReceive = sample.age + transportMs;
        if (ageAtReceive >= ttl || now - ageAtReceive < target.changedAt) {
            return false;
        }
        Current previous = target.current;
        ObjectNode data = sample.payload.deepCopy();
        boolean resumed = false;
        boolean discontinuity = gap || sample.bootstrap;
        if (previous != null) {
            boolean sameEpoch = epoch.equals(previous.sourceEpoch);
            if ((sameEpoch && sample.sequence <= previous.lastSeq) || previous.lastEventId.equals(sample.eventId)
                    || now < previous.receivedAt) {
                return false;
            }
            ObjectNode old = payload(previous);
            boolean sameBoot = previous.bootId.equals(sample.boot);
            boolean sameExecution = sameBoot && previous.generationHash.equals(sample.generationHash);
            if ((sameEpoch && !sameBoot) || (sameBoot && sample.tick <= old.path("_tick").asLong())
                    || (sameBoot && !sameExecution && sample.startTicks <= old.path("_start").asLong())) {
                return false;
            }
            if (sameExecution) {
                // A missed collection cycle may already have expired the old sample.
                expire(target, now, ttl);
                resumed = "STALE".equals(previous.availability);
                discontinuity |= !sameEpoch || "UNAVAILABLE".equals(previous.availability);
                old = payload(previous);
                for (String field : List.of("_level", "_warning", "_bad", "_good", "_transition", "_healthyAt")) {
                    if (old.has(field)) {
                        data.set(field, old.get(field));
                    }
                }
            } else {
                previous = null;
            }
        }
        Current row = new Current();
        row.sourceEpoch = epoch;
        row.lastSeq = sample.sequence;
        row.bootId = sample.boot;
        row.generationHash = sample.generationHash;
        row.lastEventId = sample.eventId;
        row.availability = "AVAILABLE";
        row.observedAt = sample.observedAt;
        row.receivedAt = now;
        row.ageAtReceiveMs = ageAtReceive;
        row.decision = sample.decision;
        row.incidentRef = previous == null ? null : previous.incidentRef;
        target.current = row;
        data.put("_tick", sample.tick);
        data.put("_start", sample.startTicks);
        data.put("_gap", discontinuity);
        if (discontinuity) {
            data.remove(List.of("sample_count", "lease_renewals"));
        }
        events.advance(target, data, resumed, discontinuity);
        row.payloadJson = data.toString();
        return true;
    }

    Map<String, Object> summary(Target target, Set<Long> allowed, long now, long ttl, boolean detailed, boolean admin) {
        if (!"KVM".equals(target.hypervisor)) {
            return Map.of("availability", "UNSUPPORTED");
        }
        if (!"Running".equals(target.state)) {
            return Map.of("availability", "NOT_APPLICABLE");
        }
        if (!allowed.contains(target.hostId)) {
            return Map.of("availability", "DISABLED");
        }
        if (!target.supported) {
            return Map.of("availability", "UNSUPPORTED");
        }
        Current row = target.current;
        if (row == null) {
            return Map.of("availability", target.connected ? "PENDING" : "UNAVAILABLE");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        long elapsed = age(row, now);
        String availability = target.connected ? row.availability : "UNAVAILABLE";
        result.put("availability", elapsed >= ttl ? "STALE" : availability);
        result.put("decision", row.decision);
        result.put("observedat", Instant.ofEpochMilli(row.observedAt).toString());
        result.put("receivedat", Instant.ofEpochMilli(row.receivedAt).toString());
        if (elapsed != Long.MAX_VALUE) {
            result.put("agesec", elapsed / 1000);
        }
        if (row.incidentRef != null) {
            result.put("incidentref", row.incidentRef);
        }
        ObjectNode data = payload(row);
        if (data.has("_healthyAt")) {
            result.put("lasthealthyat", Instant.ofEpochMilli(data.get("_healthyAt").asLong()).toString());
        }
        result.put("gap", data.path("_gap").asBoolean());
        ObjectNode projection = VmObservationPage.project(data);
        if (!admin) {
            projection.remove(List.of("diag_status", "diag_missing", "shared_reason"));
        }
        if (!detailed) {
            projection.retain("reason", "effectivemode");
        }
        projection.fields().forEachRemaining(field -> {
            JsonNode value = field.getValue();
            result.put(field.getKey(), value.isNumber() ? value.longValue() : value.asText());
        });
        return result;
    }
}
