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

import java.net.URI;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import com.cloud.exception.InvalidParameterValueException;
import com.cloud.exception.PermissionDeniedException;
import com.cloud.user.Account;
import com.cloud.utils.crypt.DBEncryptionUtil;
import com.cloud.utils.db.TransactionLegacy;
import com.cloud.utils.exception.CloudRuntimeException;
import com.cloud.utils.crypt.EncryptionSecretKeyChecker;
import com.google.gson.Gson;
import org.apache.cloudstack.api.MigrationSourceCredentialRequest;
import org.apache.cloudstack.api.command.admin.vm.MigrationSourceCredentialMutationCmd;
import org.apache.cloudstack.api.response.ListResponse;
import org.apache.cloudstack.api.response.MigrationSourceCredentialResponse;
import org.apache.cloudstack.context.CallContext;
import org.apache.cloudstack.framework.jobs.AsyncJobExecutionContext;
import org.apache.commons.lang3.StringUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

public class MigrationSourceProfiles implements MigrationSourceCredentialService {
    private static final Logger LOGGER = LogManager.getLogger(MigrationSourceProfiles.class);
    private static final Set<String> PROVIDERS = Set.of("vmware", "nutanix", "kvm");
    private static final String SELECT = "SELECT p.uuid,p.provider,p.name,p.active,p.checked,p.check_status,p.removed,"
            + "v.revision,v.endpoint,v.username,v.datacenter,v.ssh_port,v.prism_type,v.trust_mode,v.encrypted_payload"
            + " FROM migration_source_profile p JOIN migration_source_version v ON v.profile_uuid=p.uuid";
    private static final String REFERENCES_IN_USE = "SELECT 1 FROM migration_source_reference r "
            + "LEFT JOIN import_vm_task t ON r.reference_type='task' AND t.uuid=r.reference_uuid "
            + "LEFT JOIN async_job j ON r.reference_type='job' AND j.uuid=r.reference_uuid "
            + "WHERE r.profile_uuid=? AND ((r.reference_type='task' AND t.removed IS NULL AND "
            + "t.state IN ('Running','Failed','Cancelled','Cancelling')) OR "
            + "(r.reference_type='job' AND (j.job_status=0 OR "
            + "(j.id IS NULL AND r.created > NOW(6)-INTERVAL 2 MINUTE)))) LIMIT 1";

    private final Gson gson = new Gson();

    @Override
    public ListResponse<MigrationSourceCredentialResponse> list(String kind, String keyword, Boolean active, Long offset, Long limit) {
        requireAdmin();
        StringBuilder where = new StringBuilder(" WHERE p.removed IS NULL AND v.revision=p.revision");
        List<Object> params = new ArrayList<>();
        if (StringUtils.isNotBlank(kind)) {
            where.append(" AND p.provider=?");
            params.add(provider(kind));
        }
        if (active != null) {
            where.append(" AND p.active=?");
            params.add(active);
        }
        if (StringUtils.isNotBlank(keyword)) {
            String term = "%" + keyword.trim().replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
            where.append(" AND (p.name LIKE ? ESCAPE '!' OR v.endpoint LIKE ? ESCAPE '!')");
            params.add(term);
            params.add(term);
        }
        try (TransactionLegacy txn = TransactionLegacy.open("listMigrationSourceProfiles");
                PreparedStatement count = query(txn, "SELECT COUNT(*) FROM (" + SELECT + where + ") matches", params.toArray());
                PreparedStatement list = query(txn, SELECT + where + " ORDER BY p.name,p.uuid LIMIT ? OFFSET ?",
                        concat(params, Math.max(1, Math.min(500, limit == null ? 50 : limit)), offset == null ? 0L : offset));
                ResultSet countResult = count.executeQuery(); ResultSet rows = list.executeQuery()) {
            countResult.next();
            List<MigrationSourceCredentialResponse> result = new ArrayList<>();
            while (rows.next()) {
                result.add(response(rows));
            }
            ListResponse<MigrationSourceCredentialResponse> response = new ListResponse<>();
            response.setResponses(result, countResult.getInt(1));
            return response;
        } catch (SQLException e) {
            throw databaseFailure(e);
        }
    }

    @Override
    public MigrationSourceCredentialResponse register(MigrationSourceCredentialMutationCmd cmd) {
        requireAdmin();
        ensureEncryption();
        String id = UUID.randomUUID().toString();
        String name = required(cmd.getName(), 80, "Display name is required");
        MigrationSourceCredential value = draft(cmd, null, id, 1);
        checkOrThrow(value, cmd);
        return mutate(txn -> {
            update(txn, "INSERT INTO migration_source_profile (uuid,provider,name,revision,active,checked,check_status)"
                    + " VALUES (?,?,?,1,1,NOW(6),'Verified')", id, value.getProvider(), name);
            insertVersion(txn, value);
            audit(txn, value, "Register", "Verified");
            return readResponse(txn, id);
        });
    }

    @Override
    public MigrationSourceCredentialResponse update(MigrationSourceCredentialMutationCmd cmd) {
        requireAdmin();
        ensureEncryption();
        String id = uuid(cmd.getId());
        MigrationSourceCredential old = current(id);
        expectRevision(old, cmd.getRevision());
        boolean replace = cmd.getEndpoint() != null || cmd.getUsername() != null || cmd.getPassword() != null
                || cmd.getDatacenter() != null || cmd.getSshPort() != null || cmd.getTrust() != null || cmd.getTrustMode() != null || cmd.getPrismType() != null;
        MigrationSourceCredential next = replace ? draft(cmd, old, id, old.getRevision() + 1) : old;
        if (cmd.getProvider() != null && !old.getProvider().equals(provider(cmd.getProvider()))) {
            throw invalid("The credential provider cannot change");
        }
        if (replace || Boolean.TRUE.equals(cmd.getActive())) {
            checkOrThrow(next, cmd);
        }
        String name = cmd.getName() == null ? null : required(cmd.getName(), 80, "Display name is required");
        return mutate(txn -> {
            expectRevision(read(txn, id, null, true, false), old.getRevision());
            if (replace) {
                insertVersion(txn, next);
            }
            update(txn, "UPDATE migration_source_profile SET name=COALESCE(?,name),active=COALESCE(?,active),revision=? WHERE uuid=?",
                    name, cmd.getActive(), next.getRevision(), id);
            if (replace) purgeUnusedVersions(txn, id);
            if (replace || Boolean.TRUE.equals(cmd.getActive())) stamp(txn, id, "Verified");
            audit(txn, next, cmd.getActive() == null ? "Update" : Boolean.TRUE.equals(cmd.getActive()) ? "Activate" : "Deactivate", "Success");
            return readResponse(txn, id);
        });
    }

    @Override
    public MigrationSourceCredentialResponse verify(MigrationSourceCredentialMutationCmd cmd) {
        requireAdmin();
        MigrationSourceCredential old = cmd.getId() == null ? null : current(uuid(cmd.getId()));
        if (old != null) expectRevision(old, cmd.getRevision());
        boolean draftCheck = old == null || cmd.getEndpoint() != null || cmd.getUsername() != null || cmd.getPassword() != null
                || cmd.getDatacenter() != null || cmd.getSshPort() != null || cmd.getTrust() != null || cmd.getTrustMode() != null || cmd.getPrismType() != null;
        MigrationSourceCredential value = draftCheck ? draft(cmd, old, old == null ? null : old.getId(), old == null ? 0 : old.getRevision()) : old;
        String result = check(value, cmd);
        if (draftCheck) {
            MigrationSourceCredentialResponse state = new MigrationSourceCredentialResponse();
            state.setObjectName("migrationsourcecredential");
            state.setCheckStatus(result);
            return state;
        }
        return mutate(txn -> {
            expectRevision(read(txn, old.getId(), null, true, false), old.getRevision());
            stamp(txn, old.getId(), result);
            audit(txn, old, "Check", result);
            return readResponse(txn, old.getId());
        });
    }

    @Override
    public void delete(String id, Long revision) {
        requireAdmin();
        String key = uuid(id);
        mutate(txn -> {
            MigrationSourceCredential current = read(txn, key, null, true, false);
            expectRevision(current, revision);
            try (PreparedStatement statement = query(txn, REFERENCES_IN_USE, key); ResultSet references = statement.executeQuery()) {
                if (references.next()) throw invalid("The credential is used by a pending or resumable migration");
            }
            audit(txn, current, "Delete", "Success");
            update(txn, "UPDATE migration_source_profile SET removed=NOW(6),active=0,name=NULL WHERE uuid=?", key);
            // Keep audit linkage, but erase unneeded encrypted connection versions.
            update(txn, "UPDATE migration_source_version SET encrypted_payload='' WHERE profile_uuid=?", key);
            return null;
        });
    }

    public void reserve(MigrationSourceCredentialRequest request, String jobId) {
        if (request.getSourceCredentialId() == null) return;
        requireAdmin();
        String key = uuid(request.getSourceCredentialId());
        if (request.hasInlineSourceConnection()) throw invalid("Choose either a saved credential or direct connection parameters");
        mutate(txn -> {
            MigrationSourceCredential value = read(txn, key, null, true, true);
            checkSelection(request, value);
            attach(txn, "job", jobId, value);
            request.bindSourceCredential(value);
            audit(txn, value, "Submit", "Success");
            return null;
        });
    }

    public void release(String jobId) {
        releaseReference("job", jobId);
    }

    public MigrationSourceCredential bind(MigrationSourceCredentialRequest request, String taskId) {
        if (request.getSourceCredentialId() == null && taskId == null) return null;
        requireAdmin();
        try (TransactionLegacy txn = TransactionLegacy.open("resolveMigrationSourceProfile")) {
            MigrationSourceCredential previous = taskId == null ? null : referenced(txn, "task", taskId);
            String requested = request.getSourceCredentialId();
            if (requested == null) {
                if (previous != null && request.hasInlineSourceConnection()) {
                    throw invalid("Choose a verified credential for the same migration source to change the connection");
                }
                if (previous != null) request.bindSourceCredential(previous);
                return previous;
            }
            if (request.hasInlineSourceConnection()) throw invalid("Choose either a saved credential or direct connection parameters");
            String id = uuid(requested);
            AsyncJobExecutionContext execution = AsyncJobExecutionContext.getCurrent();
            MigrationSourceCredential value = execution == null || execution.getJob() == null
                    ? null : referenced(txn, "job", execution.getJob().getUuid());
            if (value == null) {
                if (request instanceof org.apache.cloudstack.api.BaseAsyncCmd) {
                    throw invalid("The migration job has no pinned source credential");
                }
                value = read(txn, id, null, false, true);
            }
            if (!id.equals(value.getId())) throw invalid("Incorrect credential for this migration job");
            checkSelection(request, value);
            if (previous != null && (!previous.getProvider().equals(value.getProvider())
                    || !previous.getEndpoint().equalsIgnoreCase(value.getEndpoint())
                    || previous.getSshPort() != value.getSshPort())) {
                throw invalid("Replacement credential must use the same migration source");
            }
            request.bindSourceCredential(value);
            return value;
        } catch (SQLException e) {
            throw databaseFailure(e);
        }
    }

    public void attachTask(String taskId, MigrationSourceCredential value) {
        if (value == null) return;
        mutate(txn -> {
            attach(txn, "task", taskId, value);
            audit(txn, value, "BindTask", "Success");
            return null;
        });
    }

    public void describeTask(String taskId, org.apache.cloudstack.api.response.ImportVMTaskResponse response) {
        try (TransactionLegacy txn = TransactionLegacy.open("describeMigrationSourceReference");
                PreparedStatement statement = query(txn, "SELECT v.profile_uuid,v.revision,v.endpoint FROM migration_source_reference r"
                        + " JOIN migration_source_version v ON r.profile_uuid=v.profile_uuid AND r.revision=v.revision"
                        + " WHERE r.reference_type='task' AND r.reference_uuid=?", taskId);
                ResultSet rs = statement.executeQuery()) {
            if (rs.next()) response.setSourceCredentialReference(rs.getString(1), rs.getLong(2), rs.getString(3));
        } catch (SQLException e) {
            throw databaseFailure(e);
        }
    }

    public void clearTask(String taskId) {
        releaseReference("task", taskId);
    }

    private void releaseReference(String type, String reference) {
        mutate(txn -> {
            String profileId;
            try (PreparedStatement stmt = query(txn, "SELECT profile_uuid FROM migration_source_reference"
                    + " WHERE reference_type=? AND reference_uuid=?", type, reference);
                    ResultSet row = stmt.executeQuery()) {
                if (!row.next()) return null;
                profileId = row.getString(1);
            }
            try (PreparedStatement stmt = query(txn, "SELECT uuid FROM migration_source_profile WHERE uuid=? FOR UPDATE", profileId);
                    ResultSet profile = stmt.executeQuery()) {
                if (!profile.next()) return null;
            }
            update(txn, "DELETE FROM migration_source_reference WHERE reference_type=? AND reference_uuid=?", type, reference);
            purgeUnusedVersions(txn, profileId);
            return null;
        });
    }

    private static void purgeUnusedVersions(TransactionLegacy txn, String profileId) throws SQLException {
        update(txn, "UPDATE migration_source_version v JOIN migration_source_profile p ON p.uuid=v.profile_uuid"
                + " LEFT JOIN migration_source_reference r ON r.profile_uuid=v.profile_uuid AND r.revision=v.revision"
                + " SET v.encrypted_payload='' WHERE p.uuid=? AND v.revision<p.revision"
                + " AND r.reference_uuid IS NULL AND v.encrypted_payload<>''", profileId);
    }

    private String check(MigrationSourceCredential value, MigrationSourceCredentialMutationCmd cmd) {
        try {
            cmd.verifySourceConnection(value);
            return "Verified";
        } catch (RuntimeException failure) {
            // Remote diagnostics can include connection data. Log the exception type and origin only.
            StackTraceElement[] trace = failure.getStackTrace();
            LOGGER.debug("Migration source {} check failed with {} at {}", value.getProvider(),
                    failure.getClass().getSimpleName(), trace.length == 0 ? null : trace[0]);
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                String message = StringUtils.defaultString(cause.getMessage()).toLowerCase(Locale.ROOT);
                if (cause instanceof javax.net.ssl.SSLException || message.contains("certificate")
                        || message.contains("https hostname wrong") || message.contains("hostname verification")
                        || message.contains("host key") || message.contains("pkix")) return "TrustFailed";
                if (message.contains("authentication") || message.contains("401") || message.contains("403")) return "AuthenticationFailed";
                if (message.contains("unsupported") || message.contains("not support")) return "Unsupported";
            }
            return "ConnectionFailed";
        }
    }

    private void checkOrThrow(MigrationSourceCredential value, MigrationSourceCredentialMutationCmd cmd) {
        String status = check(value, cmd);
        if (!"Verified".equals(status)) throw invalid("Migration source connection check failed: " + status);
    }

    private void checkSelection(MigrationSourceCredentialRequest request, MigrationSourceCredential value) {
        if (!value.getProvider().equals(request.getCredentialProvider())) throw invalid("The selected credential is for a different source provider");
        expectRevision(value, request.getSourceCredentialRevision());
    }

    private static void expectRevision(MigrationSourceCredential value, Long revision) {
        if (revision != null && value.getRevision() != revision) {
            throw invalid("The selected credential changed. Refresh the credential and source inventory.");
        }
    }

    private MigrationSourceCredential current(String id) {
        try (TransactionLegacy txn = TransactionLegacy.open("readMigrationSourceProfile")) {
            return read(txn, id, null, false, false);
        } catch (SQLException e) {
            throw databaseFailure(e);
        }
    }

    private MigrationSourceCredential read(TransactionLegacy txn, String id, Long revision, boolean lock, boolean requireActive) throws SQLException {
        String where = revision == null ? " AND v.revision=p.revision" : " AND v.revision=?";
        try (PreparedStatement statement = query(txn, SELECT + " WHERE p.uuid=? AND p.removed IS NULL" + where + (lock ? " FOR UPDATE" : ""),
                revision == null ? new Object[]{id} : new Object[]{id, revision}); ResultSet rs = statement.executeQuery()) {
            if (!rs.next() || (requireActive && !rs.getBoolean("active"))) throw invalid("The selected credential is unavailable or inactive");
            return fromRow(rs);
        }
    }

    private MigrationSourceCredential referenced(TransactionLegacy txn, String type, String ref) throws SQLException {
        if (ref == null) return null;
        try (PreparedStatement statement = query(txn, SELECT + " JOIN migration_source_reference r ON r.profile_uuid=p.uuid AND r.revision=v.revision"
                + " WHERE p.removed IS NULL AND r.reference_type=? AND r.reference_uuid=?", type, ref); ResultSet rs = statement.executeQuery()) {
            return rs.next() ? fromRow(rs) : null;
        }
    }

    private MigrationSourceCredential fromRow(ResultSet rs) throws SQLException {
        ensureEncryption();
        SecretPayload payload = gson.fromJson(DBEncryptionUtil.decrypt(rs.getString("encrypted_payload")), SecretPayload.class);
        if (payload == null) throw invalid("Credential connection information is unavailable");
        return new MigrationSourceCredential(rs.getString("uuid"), rs.getLong("revision"), rs.getString("provider"),
                rs.getString("endpoint"), rs.getString("username"), payload.password, rs.getString("datacenter"),
                rs.getInt("ssh_port"), rs.getString("trust_mode"), payload.trust, rs.getString("prism_type"));
    }

    private MigrationSourceCredentialResponse readResponse(TransactionLegacy txn, String id) throws SQLException {
        try (PreparedStatement statement = query(txn, SELECT + " WHERE p.uuid=? AND v.revision=p.revision", id); ResultSet rs = statement.executeQuery()) {
            if (!rs.next()) throw invalid("Credential not found");
            return response(rs);
        }
    }

    private MigrationSourceCredentialResponse response(ResultSet rs) throws SQLException {
        MigrationSourceCredentialResponse response = new MigrationSourceCredentialResponse();
        response.setObjectName("migrationsourcecredential");
        response.setId(rs.getString("uuid"));
        response.setName(rs.getString("name"));
        response.setProvider(rs.getString("provider"));
        response.setEndpoint(rs.getString("endpoint"));
        response.setUsername(rs.getString("username"));
        response.setDatacenter(rs.getString("datacenter"));
        response.setSshPort(rs.getInt("ssh_port"));
        response.setPrismType(rs.getString("prism_type"));
        response.setTrustMode(rs.getString("trust_mode"));
        response.setActive(rs.getBoolean("active"));
        response.setRevision(rs.getLong("revision"));
        response.setCheckStatus(rs.getString("check_status"));
        Timestamp checked = rs.getTimestamp("checked");
        if (checked != null) response.setChecked(checked);
        return response;
    }

    private void insertVersion(TransactionLegacy txn, MigrationSourceCredential value) throws SQLException {
        String cipher = DBEncryptionUtil.encrypt(gson.toJson(new SecretPayload(value.getPassword(), value.getTrust())));
        update(txn, "INSERT INTO migration_source_version (profile_uuid,revision,endpoint,username,datacenter,ssh_port,prism_type,trust_mode,encrypted_payload)"
                + " VALUES (?,?,?,?,?,?,?,?,?)", value.getId(), value.getRevision(), value.getEndpoint(), value.getUsername(),
                value.getDatacenter(), value.getSshPort(), value.getPrismType(), value.getTrustMode(), cipher);
    }

    private void attach(TransactionLegacy txn, String type, String id, MigrationSourceCredential value) throws SQLException {
        if (id == null) throw invalid("Missing migration job identity");
        String sql = "INSERT INTO migration_source_reference (reference_type,reference_uuid,profile_uuid,revision) VALUES (?,?,?,?)";
        if ("task".equals(type)) sql += " ON DUPLICATE KEY UPDATE profile_uuid=VALUES(profile_uuid),revision=VALUES(revision)";
        update(txn, sql, type, id, value.getId(), value.getRevision());
    }

    private void stamp(TransactionLegacy txn, String id, String status) throws SQLException {
        update(txn, "UPDATE migration_source_profile SET checked=NOW(6),check_status=? WHERE uuid=?", status, id);
    }

    private void audit(TransactionLegacy txn, MigrationSourceCredential value, String action, String outcome) throws SQLException {
        update(txn, "INSERT INTO migration_source_audit (profile_uuid,actor_id,revision,action,outcome) VALUES (?,?,?,?,?)",
                value.getId(), CallContext.current().getCallingUserId(), value.getRevision(), action, outcome);
    }

    private MigrationSourceCredential draft(MigrationSourceCredentialMutationCmd cmd, MigrationSourceCredential old, String id, long rev) {
        String kind = provider(first(cmd.getProvider(), old == null ? null : old.getProvider()));
        String endpoint = endpoint(kind, first(cmd.getEndpoint(), old == null ? null : old.getEndpoint()));
        String username = required(first(cmd.getUsername(), old == null ? null : old.getUsername()), 128, "Username is required");
        String secret = first(cmd.getPassword(), old == null ? null : old.getPassword());
        if (StringUtils.isBlank(secret) || secret.length() > 4096 || secret.indexOf(0) >= 0 || secret.contains("\r") || secret.contains("\n")) {
            throw invalid("Provide a valid source password");
        }
        String datacenter = StringUtils.trimToNull(first(cmd.getDatacenter(), old == null ? null : old.getDatacenter()));
        if (datacenter != null) datacenter = required(datacenter, 255, "Invalid VMware datacenter");
        int port = cmd.getSshPort() == null ? old == null ? 22 : old.getSshPort() : cmd.getSshPort();
        if (port < 1 || port > 65535) throw invalid("Invalid SSH port");
        String trust = StringUtils.trimToNull(first(cmd.getTrust(), old == null ? null : old.getTrust()));
        String trustMode = cmd.getTrustMode();
        if ("kvm".equals(kind)) {
            if (trustMode != null) throw invalid("TLS verification mode applies only to HTTPS sources");
            if (trust != null && !trust.matches("(?:[0-9a-fA-F]{64}|SHA256:[A-Za-z0-9+/]{43})")) {
                throw invalid("Enter an SSH host key SHA-256 fingerprint");
            }
            trustMode = trust == null ? "ssh-unverified" : "ssh-fingerprint";
        } else {
            if (trustMode == null) {
                trustMode = cmd.getTrust() == null && old != null ? old.getTrustMode() : trust == null ? "system" : "approved-ca";
            }
            if (!Set.of("system", "approved-ca", "insecure").contains(trustMode)) throw invalid("Invalid TLS certificate verification mode");
            if ("approved-ca".equals(trustMode)) {
                if (trust == null || trust.length() > 16384 || !trust.startsWith("-----BEGIN CERTIFICATE-----")) {
                    throw invalid("Provide an approved CA certificate in PEM format");
                }
            } else {
                trust = null;
            }
        }
        String prismType = first(cmd.getPrismType(), old == null ? null : old.getPrismType());
        if ("nutanix".equals(kind)) {
            prismType = StringUtils.defaultIfBlank(prismType, "central").toLowerCase(Locale.ROOT);
            if (!Set.of("central", "element").contains(prismType)) throw invalid("Unknown Prism type");
        }
        return new MigrationSourceCredential(id, rev, kind, endpoint, username, secret, datacenter, port, trustMode, trust, prismType);
    }

    private static String endpoint(String provider, String value) {
        String raw = required(value, 255, "Source endpoint is required");
        if ("kvm".equals(provider)) {
            if (!raw.matches("(?i)[a-z0-9](?:[a-z0-9.-]*[a-z0-9])?") || raw.contains("..")) throw invalid("Enter a KVM hostname or IPv4 address");
            return raw.toLowerCase(Locale.ROOT);
        }
        try {
            URI uri = URI.create(raw);
            String path = uri.getPath();
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                    || uri.getQuery() != null || uri.getFragment() != null || (!path.isEmpty() && !"/".equals(path))
                    || uri.getPort() == 0 || uri.getPort() > 65535) {
                throw invalid("Enter a source HTTPS address without credentials or path");
            }
            int port = uri.getPort() == -1 ? ("nutanix".equals(provider) ? 9440 : 443) : uri.getPort();
            return "https://" + uri.getHost().toLowerCase(Locale.ROOT) + (port == 443 ? "" : ":" + port);
        } catch (IllegalArgumentException e) {
            throw invalid("Enter a valid source HTTPS address");
        }
    }

    private static String required(String value, int length, String message) {
        String text = StringUtils.trimToNull(value);
        if (text == null || text.length() > length || text.chars().anyMatch(Character::isISOControl)) throw invalid(message);
        return text;
    }

    private static String first(String value, String fallback) { return value == null ? fallback : value; }

    private static String provider(String value) {
        String kind = StringUtils.trimToEmpty(value).toLowerCase(Locale.ROOT);
        if (!PROVIDERS.contains(kind)) throw invalid("Unknown migration source provider");
        return kind;
    }

    private static String uuid(String value) {
        if (value == null) throw invalid("Credential ID is required");
        try {
            String id = UUID.fromString(value).toString();
            if (id.equalsIgnoreCase(value)) return id;
        } catch (IllegalArgumentException ignored) {
            // A malformed ID is a client error.
        }
        throw invalid("Invalid credential ID");
    }

    private static void requireAdmin() {
        Account account = CallContext.current().getCallingAccount();
        if (account == null || account.getType() != Account.Type.ADMIN) throw new PermissionDeniedException("Migration source credentials require a root administrator");
    }

    private static void ensureEncryption() {
        if (!EncryptionSecretKeyChecker.useEncryption()) throw new CloudRuntimeException("Migration source credentials require database encryption");
    }

    private static InvalidParameterValueException invalid(String message) { return new InvalidParameterValueException(message); }

    private static CloudRuntimeException databaseFailure(SQLException e) {
        if ("23000".equals(e.getSQLState())) throw invalid("A credential name or migration reference is already in use");
        return new CloudRuntimeException("Unable to access migration source credentials", e);
    }

    private static Object[] concat(List<Object> values, Object first, Object second) {
        List<Object> result = new ArrayList<>(values);
        result.add(first);
        result.add(second);
        return result.toArray();
    }

    private static PreparedStatement query(TransactionLegacy txn, String sql, Object... arguments) throws SQLException {
        PreparedStatement statement = txn.prepareStatement(sql);
        for (int i = 0; i < arguments.length; i++) statement.setObject(i + 1, arguments[i]);
        return statement;
    }

    private static int update(TransactionLegacy txn, String sql, Object... arguments) throws SQLException {
        try (PreparedStatement statement = query(txn, sql, arguments)) {
            return statement.executeUpdate();
        }
    }

    private interface Mutation<T> { T run(TransactionLegacy txn) throws SQLException; }

    private static <T> T mutate(Mutation<T> mutation) {
        try (TransactionLegacy txn = TransactionLegacy.open("mutateMigrationSourceProfile")) {
            txn.start();
            try {
                T result = mutation.run(txn);
                txn.commit();
                return result;
            } catch (SQLException | RuntimeException e) {
                txn.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw databaseFailure(e);
        }
    }

    private static final class SecretPayload {
        private final String password;
        private final String trust;

        SecretPayload(String password, String trust) {
            this.password = password;
            this.trust = trust;
        }
    }
}
