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
package com.cloud.vm.dao;

import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import com.cloud.utils.db.TransactionLegacy;
import com.cloud.utils.exception.CloudRuntimeException;

/** Joined current-placement projection. Writes run in the caller's page transaction. */
public class VmObservationDao {
    public static final int MAX_BYTES = 8192;
    private static final String COLUMNS = "SELECT v.id AS current_id, v.uuid, v.account_id AS owner_id, v.host_id AS current_host, "
            + "v.update_count AS revision, v.update_time, v.state, v.hypervisor_type, o.* ";
    private static final String SOURCE = " FROM vm_instance v LEFT JOIN vm_observation_current o ON o.vm_id=v.id ";
    private static final String USERS = " WHERE v.removed IS NULL AND v.vm_type='User' ";
    private static final String SUMMARY = COLUMNS
            + ",h.status AS host_status, EXISTS (SELECT 1 FROM host_details hd WHERE hd.host_id=v.host_id "
            + "AND hd.name=? AND hd.value=?) AS supported" + SOURCE + "LEFT JOIN host h ON h.id=v.host_id AND h.removed IS NULL ";
    private static final String UPSERT = "INSERT INTO vm_observation_current "
            + "(vm_id, host_id, account_id, placement_revision, boot_id, generation_hash, source_epoch, last_seq, "
            + "last_event_id, incident_ref, decision, availability, observed_at, received_at, age_at_receive_ms, payload_json) "
            + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE "
            + "host_id=VALUES(host_id),account_id=VALUES(account_id),placement_revision=VALUES(placement_revision),"
            + "boot_id=VALUES(boot_id),generation_hash=VALUES(generation_hash),source_epoch=VALUES(source_epoch),"
            + "last_seq=VALUES(last_seq),last_event_id=VALUES(last_event_id),incident_ref=VALUES(incident_ref),"
            + "decision=VALUES(decision),availability=VALUES(availability),observed_at=VALUES(observed_at),"
            + "received_at=VALUES(received_at),age_at_receive_ms=VALUES(age_at_receive_ms),payload_json=VALUES(payload_json)";

    public static final class Current {
        public String bootId;
        public String generationHash;
        public String sourceEpoch;
        public long lastSeq;
        public String lastEventId;
        public String incidentRef;
        public String decision;
        public String availability;
        public long observedAt;
        public long receivedAt;
        public long ageAtReceiveMs;
        public String payloadJson;
    }

    public static final class Target {
        public final long vmId;
        public final String uuid;
        public final long accountId;
        public final long hostId;
        public final long revision;
        public final long changedAt;
        public final String state;
        public final String hypervisor;
        public final boolean supported;
        public final boolean connected;
        public Current current;

        public Target(ResultSet rs, boolean summary) throws SQLException {
            vmId = rs.getLong("current_id");
            uuid = rs.getString("uuid");
            accountId = rs.getLong("owner_id");
            hostId = rs.getLong("current_host");
            revision = rs.getLong("revision");
            Timestamp changed = rs.getTimestamp("update_time");
            changedAt = changed == null ? 0 : changed.getTime();
            state = rs.getString("state");
            hypervisor = rs.getString("hypervisor_type");
            supported = summary && rs.getBoolean("supported");
            connected = summary && "Up".equals(rs.getString("host_status"));
            if (rs.getLong("vm_id") == vmId && rs.getLong("host_id") == hostId
                    && rs.getLong("account_id") == accountId && rs.getLong("placement_revision") == revision) {
                current = new Current();
                current.bootId = rs.getString("boot_id");
                current.generationHash = rs.getString("generation_hash");
                current.sourceEpoch = rs.getString("source_epoch");
                current.lastSeq = rs.getLong("last_seq");
                current.lastEventId = rs.getString("last_event_id");
                current.incidentRef = rs.getString("incident_ref");
                current.decision = rs.getString("decision");
                current.availability = rs.getString("availability");
                current.observedAt = rs.getTimestamp("observed_at").getTime();
                current.receivedAt = rs.getTimestamp("received_at").getTime();
                current.ageAtReceiveMs = rs.getLong("age_at_receive_ms");
                current.payloadJson = rs.getString("payload_json");
            }
        }
    }

    public List<Target> summaries(Map<Long, Long> owners, String capability, String version) {
        if (owners.isEmpty()) {
            return Collections.emptyList();
        }
        String sql = SUMMARY + USERS + "AND v.id IN (" + placeholders(owners.size()) + ")";
        try (PreparedStatement ps = TransactionLegacy.currentTxn().prepareStatement(sql)) {
            ps.setString(1, capability);
            ps.setString(2, version);
            int index = 3;
            for (Long id : owners.keySet()) {
                ps.setLong(index++, id);
            }
            List<Target> result = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Long owner = owners.get(rs.getLong("current_id"));
                    if (owner != null && owner.longValue() == rs.getLong("owner_id")) {
                        result.add(new Target(rs, true));
                    }
                }
            }
            return result;
        } catch (SQLException e) {
            throw new CloudRuntimeException("Unable to read VM observation summaries", e);
        }
    }

    private static String placeholders(int count) {
        return String.join(",", Collections.nCopies(count, "?"));
    }

    public List<Target> lockPage(long hostId, Collection<String> uuids) {
        if (uuids.isEmpty()) {
            return Collections.emptyList();
        }
        String sql = COLUMNS + SOURCE + USERS + "AND v.host_id=? AND v.state='Running' AND v.hypervisor_type='KVM' "
                + "AND v.uuid IN (" + placeholders(uuids.size()) + ") ORDER BY v.id FOR UPDATE";
        try (PreparedStatement ps = TransactionLegacy.currentTxn().prepareStatement(sql)) {
            ps.setLong(1, hostId);
            int index = 2;
            for (String uuid : uuids) {
                ps.setString(index++, uuid);
            }
            return lockedTargets(ps);
        } catch (SQLException e) {
            throw new CloudRuntimeException("Unable to lock VM observation targets", e);
        }
    }

    public List<Target> lockExpired(long hostId, long now, long staleMs) {
        // A locking range scan for every host can contend with concurrent page
        // commits even when there are no expired samples. Find candidates first.
        String sql = "SELECT v.uuid" + SOURCE + USERS + "AND o.host_id=? AND v.host_id=o.host_id AND v.state='Running' "
                + "AND v.hypervisor_type='KVM' AND v.update_count=o.placement_revision AND v.account_id=o.account_id "
                + "AND o.availability IN ('AVAILABLE','UNAVAILABLE') AND (o.received_at>? OR TIMESTAMPDIFF(MICROSECOND,o.received_at,?) "
                + ">= 1000 * (? - CAST(o.age_at_receive_ms AS SIGNED))) ORDER BY v.id LIMIT 100";
        try (PreparedStatement ps = TransactionLegacy.currentTxn().prepareStatement(sql)) {
            ps.setLong(1, hostId);
            ps.setTimestamp(2, new Timestamp(now));
            ps.setTimestamp(3, new Timestamp(now));
            ps.setLong(4, staleMs);
            List<String> candidates = new ArrayList<>();
            try (ResultSet rows = ps.executeQuery()) {
                while (rows.next()) {
                    candidates.add(rows.getString(1));
                }
            }
            // lockPage validates current ownership, host and execution state.
            // The caller rechecks expiry against this locked, current value.
            return lockPage(hostId, candidates);
        } catch (SQLException e) {
            throw new CloudRuntimeException("Unable to check expired VM observations", e);
        }
    }

    private List<Target> lockedTargets(PreparedStatement ps) throws SQLException {
        List<Target> targets = new ArrayList<>();
        try (ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                targets.add(new Target(rs, false));
            }
        }
        return targets;
    }

    // Keep the original receipt clock so repeated failures cannot extend freshness.
    public void markUnavailable(long hostId) {
        String sql = "UPDATE vm_observation_current SET availability='UNAVAILABLE' WHERE host_id=? AND availability='AVAILABLE'";
        try (PreparedStatement ps = TransactionLegacy.currentTxn().prepareStatement(sql)) {
            ps.setLong(1, hostId);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new CloudRuntimeException("Unable to mark unavailable observation source", e);
        }
    }

    public void save(Target target) {
        Current row = target.current;
        if (row.payloadJson.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw new IllegalArgumentException("VM observation payload exceeds 8 KiB");
        }
        try (PreparedStatement ps = TransactionLegacy.currentTxn().prepareStatement(UPSERT)) {
            ps.setLong(1, target.vmId);
            ps.setLong(2, target.hostId);
            ps.setLong(3, target.accountId);
            ps.setLong(4, target.revision);
            ps.setString(5, row.bootId);
            ps.setString(6, row.generationHash);
            ps.setString(7, row.sourceEpoch);
            ps.setLong(8, row.lastSeq);
            ps.setString(9, row.lastEventId);
            ps.setString(10, row.incidentRef);
            ps.setString(11, row.decision);
            ps.setString(12, row.availability);
            ps.setTimestamp(13, new Timestamp(row.observedAt));
            ps.setTimestamp(14, new Timestamp(row.receivedAt));
            ps.setLong(15, row.ageAtReceiveMs);
            ps.setString(16, row.payloadJson);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new CloudRuntimeException("Unable to persist VM observation", e);
        }
    }
}
