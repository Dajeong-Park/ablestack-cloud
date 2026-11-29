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

package org.apache.cloudstack.vm;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.cloudstack.api.response.ImportVMTaskResponse;
import org.apache.cloudstack.framework.jobs.AsyncJob;
import org.apache.cloudstack.jobs.JobInfo;
import org.apache.commons.lang3.StringUtils;

import com.cloud.api.ApiSerializerHelper;
import com.cloud.exception.InvalidParameterValueException;
import com.cloud.utils.Pair;
import com.cloud.utils.db.TransactionLegacy;
import com.cloud.utils.exception.CloudRuntimeException;

public class ImportWorkspaceHistory {
    private static final Set<String> OPERATIONS = Set.of("vmware", "nutanix", "kvm", "image", "volume",
            "manage-vm", "unmanage-vm", "unmanage-volume");
    private static final Set<String> STATUSES = Set.of("Queued", "Running", "Waiting", "Completed", "Failed", "Cancelled");
    private static final String UNIFIED = "SELECT uuid, operation, zone_id, account_id, source_name, target_name, source_host, target_host, "
                + "result_uuid, status, created, updated, 0 AS native_task "
                + "FROM import_workspace_job WHERE removed IS NULL "
                + "UNION ALL "
                + "SELECT uuid, "
                + "CASE WHEN source_provider = 'nutanix' OR migration_tool = 'ablestack_n2k' THEN 'nutanix' ELSE 'vmware' END, "
                + "zone_id, account_id, source_vm_name, COALESCE(target_vm_name, display_name), NULL, NULL, NULL, "
                + "CASE WHEN state = 'Running' AND COALESCE(v2k_step, '') NOT LIKE 'Phase2!_%' ESCAPE '!' AND "
                + "(v2k_step = 'Phase1_Completed' OR (current_phase = 'phase1' AND migration_state IN ('completed','done')) "
                + "OR migration_step LIKE '%Phase1!_Completed%' ESCAPE '!') THEN 'Waiting' "
                + "WHEN state = 'Cancelling' THEN 'Running' "
                + "ELSE state END, "
                + "created, updated, 1 "
                + "FROM import_vm_task WHERE removed IS NULL AND target_provider = 'cloud'";

    static final class Request {
        private final long callerId;
        private final long userId;
        private final String fingerprint;
        private final String status;

        Request(long callerId, long userId, String fingerprint, String status) {
            this.callerId = callerId;
            this.userId = userId;
            this.fingerprint = fingerprint;
            this.status = status;
        }

        long callerId() { return callerId; }
        long userId() { return userId; }
        String fingerprint() { return fingerprint; }
        String status() { return status; }
    }
    static final class Row {
        private final String id;
        private final String operation;
        private final String source;
        private final String target;
        private final String sourceHost;
        private final String targetHost;
        private final String reference;
        private final String status;
        private final Date created;
        private final Date updated;
        private final boolean nativeTask;

        Row(String id, String operation, String source, String target, String sourceHost, String targetHost, String reference, String status, Date created, Date updated, boolean nativeTask) {
            this.id = id;
            this.operation = operation;
            this.source = source;
            this.target = target;
            this.sourceHost = sourceHost;
            this.targetHost = targetHost;
            this.reference = reference;
            this.status = status;
            this.created = created;
            this.updated = updated;
            this.nativeTask = nativeTask;
        }

        String id() { return id; }
        String operation() { return operation; }
        String status() { return status; }
        boolean nativeTask() { return nativeTask; }
        ImportVMTaskResponse response() {
            ImportVMTaskResponse response = new ImportVMTaskResponse();
            response.setId(id);
            response.setObjectName("importvmtask");
            response.setOperation(operation);
            response.setSourceVMName(source);
            response.setTargetVMName(target);
            response.setWorkspaceSourceHost(sourceHost);
            response.setWorkspaceTargetHost(targetHost);
            response.setResultResourceId(reference);
            response.setState(status);
            response.setWorkspaceStatus(status);
            response.setCreated(created);
            response.setLastUpdated(updated);
            response.setAvailableActions(Set.of("Queued", "Running").contains(status) ? List.of() : List.of("delete"));
            return response;
        }
    }
    private static final class Finished {
        private final String id;
        private final JobInfo.Status status;
        private final int code;
        private final String result;

        Finished(String id, JobInfo.Status status, int code, String result) {
            this.id = id;
            this.status = status;
            this.code = code;
            this.result = result;
        }

        String id() { return id; }
        JobInfo.Status status() { return status; }
        int code() { return code; }
        String result() { return result; }
    }

    Request findRequest(String id) {
        try (TransactionLegacy txn = TransactionLegacy.open("findImportRequest");
             PreparedStatement statement = txn.prepareAutoCloseStatement(
                     "SELECT caller_id,user_id,request_hash,status FROM import_workspace_job WHERE uuid=?")) {
            statement.setString(1, id);
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next() ? new Request(rows.getLong(1), rows.getLong(2), rows.getString(3), rows.getString(4)) : null;
            }
        } catch (SQLException e) {
            throw new CloudRuntimeException("Unable to check import request", e);
        }
    }

    void reserve(String id, String operation, long user, long caller, long owner, Long zone,
                 String source, String target, String sourceHost, String targetHost, String resultId, String hash) {
        if (zone == null) {
            throw new InvalidParameterValueException("The import request has no destination zone");
        }
        update("INSERT INTO import_workspace_job (uuid,operation,user_id,caller_id,account_id,zone_id,source_name,target_name,source_host,target_host,result_uuid,request_hash) "
                + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE uuid=uuid", id, operation, user, caller, owner, zone, StringUtils.abbreviate(StringUtils.defaultString(source), 255),
                StringUtils.abbreviate(StringUtils.defaultString(target), 255), sourceHost, targetHost, resultId, hash);
    }

    void accepted(String id) {
        update("UPDATE import_workspace_job SET status='Running', updated=NOW(6) WHERE uuid=? AND status='Queued'", id);
    }

    void rejected(String id) {
        update("UPDATE import_workspace_job SET status='Failed', updated=NOW(6) WHERE uuid=? AND status='Queued'", id);
    }

    void complete(AsyncJob job) {
        finish(new Finished(job.getUuid(), job.getStatus(), job.getResultCode(), job.getResult()));
    }

    private void finish(Finished job) {
        String state;
        String resultId = null;
        switch (job.status()) {
            case SUCCEEDED:
                state = "Completed";
                Map<String, Object> fields = ApiSerializerHelper.fromSerializedStringToMap(job.result());
                if (fields != null && fields.get("id") instanceof String && ImportWorkspaceOperations.validUuid((String) fields.get("id"))) {
                    resultId = (String) fields.get("id");
                }
                break;
            case CANCELLED:
                state = "Cancelled";
                break;
            default:
                state = "Failed";
                break;
        }
        update("UPDATE import_workspace_job SET status=?, result_uuid=COALESCE(?,result_uuid), updated=NOW(6) "
                + "WHERE uuid=? AND removed IS NULL AND status IN ('Queued','Running')", state, resultId, job.id());
    }

    void reconcile() {
        List<Finished> finished = new ArrayList<>();
        update("UPDATE import_workspace_job w JOIN async_job j ON j.uuid=w.uuid "
                + "SET w.status='Running', w.updated=NOW(6) "
                + "WHERE w.removed IS NULL AND w.status='Queued' AND j.job_status=0");
        try (TransactionLegacy txn = TransactionLegacy.open("findFinishedImportJobs");
             PreparedStatement query = txn.prepareAutoCloseStatement("SELECT j.uuid,j.job_status,j.job_result_code,j.job_result "
                + "FROM import_workspace_job w JOIN async_job j ON j.uuid=w.uuid "
                + "WHERE w.removed IS NULL AND w.status IN ('Queued','Running') AND j.job_status IN (1,2,3)");
             ResultSet rows = query.executeQuery()) {
            while (rows.next()) {
                finished.add(new Finished(rows.getString(1), JobInfo.Status.values()[rows.getInt(2)], rows.getInt(3), rows.getString(4)));
            }
        } catch (SQLException e) {
            throw new CloudRuntimeException("Unable to reconcile import workspace jobs", e);
        }
        finished.forEach(this::finish);
    }

    public Pair<List<Row>, Integer> list(Long zone, Long account, String operation, String status,
            String keyword, long offset, long limit) {
        if (StringUtils.isNotBlank(operation) && !OPERATIONS.contains(operation)) {
            throw new InvalidParameterValueException("Unknown import workspace operation");
        }
        if (StringUtils.isNotBlank(status) && !STATUSES.contains(status)) {
            throw new InvalidParameterValueException("Unknown import workspace status");
        }
        reconcile();
        List<Object> args = new ArrayList<>();
        StringBuilder from = new StringBuilder(" FROM (").append(UNIFIED).append(") work WHERE 1=1");
        if (zone != null) {
            from.append(" AND zone_id=?");
            args.add(zone);
        }
        if (account != null) {
            from.append(" AND account_id=?");
            args.add(account);
        }
        if (StringUtils.isNotBlank(operation)) {
            from.append(" AND operation=?");
            args.add(operation);
        }
        if (StringUtils.isNotBlank(status)) {
            from.append(" AND status=?");
            args.add(status);
        }
        if (StringUtils.isNotBlank(keyword)) {
            from.append(" AND (source_name LIKE ? ESCAPE '!' OR target_name LIKE ? ESCAPE '!' OR uuid LIKE ? ESCAPE '!')");
            String term = "%" + keyword.trim().replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
            args.addAll(List.of(term, term, term));
        }
        try (TransactionLegacy txn = TransactionLegacy.open("listImportWorkspace");
             PreparedStatement count = txn.prepareAutoCloseStatement("SELECT COUNT(*)" + from);
             PreparedStatement list = txn.prepareAutoCloseStatement("SELECT *" + from + " ORDER BY created DESC, uuid DESC LIMIT ? OFFSET ?")) {
            bind(count, args.toArray());
            bind(list, args.toArray());
            list.setLong(args.size() + 1, limit);
            list.setLong(args.size() + 2, offset);
            try (ResultSet countResult = count.executeQuery(); ResultSet records = list.executeQuery()) {
                countResult.next();
                List<Row> result = new ArrayList<>();
                while (records.next()) {
                    result.add(new Row(records.getString("uuid"), records.getString("operation"), records.getString("source_name"),
                            records.getString("target_name"), records.getString("source_host"), records.getString("target_host"),
                            records.getString("result_uuid"), records.getString("status"), records.getTimestamp("created"),
                            records.getTimestamp("updated"), records.getBoolean("native_task")));
                }
                return new Pair<>(result, countResult.getInt(1));
            }
        } catch (SQLException e) {
            throw new CloudRuntimeException("Unable to list import workspace jobs", e);
        }
    }

    boolean remove(String id) {
        return update("UPDATE import_workspace_job SET removed=NOW(6) WHERE uuid=? AND removed IS NULL "
                + "AND status IN ('Completed','Failed','Cancelled')", id) > 0;
    }

    private static void bind(PreparedStatement statement, Object... values) throws SQLException {
        for (int i = 0; i < values.length; i++) {
            statement.setObject(i + 1, values[i]);
        }
    }

    private int update(String sql, Object... values) {
        try (TransactionLegacy txn = TransactionLegacy.open("updateImportWorkspace");
             PreparedStatement statement = txn.prepareAutoCloseStatement(sql)) {
            bind(statement, values);
            return statement.executeUpdate();
        } catch (SQLException e) {
            throw new CloudRuntimeException("Unable to update import workspace job", e);
        }
    }
}
