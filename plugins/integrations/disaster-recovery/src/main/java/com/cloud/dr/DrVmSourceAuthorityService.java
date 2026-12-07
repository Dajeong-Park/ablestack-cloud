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

package com.cloud.dr;

import java.net.URI;
import java.util.HashMap;
import java.util.Locale;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

import javax.inject.Inject;

import com.cloud.dr.adapter.ftctl.DrFailoverExecutionPolicy;
import com.cloud.dr.cluster.DrVmOperationGuard;
import com.cloud.exception.InvalidParameterValueException;
import com.cloud.dr.cluster.DrVmOperationGuard.Operation;
import com.cloud.dr.cluster.DrVmOperationGuard.SourceAuthority;
import com.cloud.dr.cluster.DrVolumeOperationGuard;
import com.cloud.dr.dao.DrCutoverSessionDao;
import com.cloud.dr.dao.DrFailbackSessionDao;
import com.cloud.dr.dao.DrPlanDao;
import com.cloud.dr.dao.DrReplicaDao;
import com.cloud.dr.dao.DrRestorePointDao;
import com.cloud.dr.dao.DrRunDao;
import com.cloud.dr.dao.DrSiteDao;
import com.cloud.dr.inventory.DrMoldInventoryClient;
import com.cloud.utils.exception.CloudRuntimeException;
import com.cloud.vm.UserVmManager;
import com.cloud.vm.UserVmVO;
import com.cloud.vm.VMInstanceDetailVO;
import com.cloud.vm.VirtualMachine.State;
import com.cloud.vm.dao.UserVmDao;
import com.cloud.vm.dao.VMInstanceDetailsDao;
import com.google.gson.Gson;
import com.google.gson.JsonObject;

public class DrVmSourceAuthorityService {
    private static final Gson GSON = new Gson();
    private static final Set<String> STABLE_SOURCE_STATES = Set.of(DrConstants.PLAN_STATE_READY, DrConstants.PLAN_STATE_PAUSED);

    @Inject private DrPlanDao planDao;
    @Inject private DrSiteDao siteDao;
    @Inject private DrRunDao runDao;
    @Inject private DrReplicaDao replicaDao;
    @Inject private DrRestorePointDao restorePointDao;
    @Inject private DrCutoverSessionDao cutoverDao;
    @Inject private DrFailbackSessionDao failbackDao;
    @Inject private DrCurrentAuthorityResolver authorityResolver;
    @Inject private DrSiteCredentialService credentialService;
    @Inject private DrMoldInventoryClient moldClient;
    @Inject private UserVmDao userVmDao;
    @Inject private VMInstanceDetailsDao detailsDao;
    @Inject private UserVmManager userVmManager;

    public void bindController(String planUuid, String vmUuid, String endpoint) {
        String plan = normalizeUuid(planUuid);
        UserVmVO vm = userVmDao.findByUuid(normalizeUuid(vmUuid));
        String controller = canonicalEndpoint(endpoint);
        if (vm == null || controller == null || findController(controller) == null) {
            return;
        }
        VMInstanceDetailVO binding = detailsDao.findDetail(vm.getId(), controllerKey(plan));
        if (binding != null && controller.equals(binding.getValue())) {
            return;
        }
        try (var lock = DrVmOperationLocks.lockResource(vm.getId())) {
            if (!hasRemoteProtection(vm.getId(), plan)) {
                return;
            }
            VMInstanceDetailVO existing = detailsDao.findDetail(vm.getId(), controllerKey(plan));
            if (existing == null) {
                detailsDao.addDetail(vm.getId(), controllerKey(plan), controller, false);
            } else if (!controller.equals(existing.getValue())) {
                throw new CloudRuntimeException("DR_SOURCE_CONTROLLER_MISMATCH: another controller owns this source binding");
            }
        }
    }

    private String controllerKey(String planUuid) {
        return DrVmOperationGuard.CONTROLLER_DETAIL_PREFIX + planUuid;
    }

    private DrSiteVO findController(String endpoint) {
        return siteDao.listActive().stream()
                .filter(site -> "MOLD_KVM".equals(site.getSiteType()) && site.getCredentialId() != null)
                .filter(site -> endpoint.equals(canonicalEndpoint(site.getEndpoint())))
                .findFirst().orElse(null);
    }

    private static String canonicalEndpoint(String endpoint) {
        if (endpoint == null || endpoint.isBlank()) {
            return null;
        }
        try {
            URI uri = URI.create(endpoint.trim());
            if (!Set.of("http", "https").contains(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                    || uri.getQuery() != null || uri.getFragment() != null) {
                return null;
            }
            String path = uri.getPath() == null ? "" : uri.getPath().replaceAll("/+$", "");
            return uri.getScheme() + "://" + uri.getHost().toLowerCase(Locale.ROOT)
                    + (uri.getPort() == -1 ? "" : ":" + uri.getPort()) + path;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String normalizeUuid(String uuid) {
        try {
            return UUID.fromString(uuid).toString();
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new CloudRuntimeException("DR_SOURCE_VM_IDENTITY_INVALID: Plan and VM UUIDs are required");
        }
    }

    private boolean hasRemoteProtection(long vmId, String planUuid) {
        VMInstanceDetailVO detail = detailsDao.findDetail(vmId, DrVolumeOperationGuard.SOURCE_PROTECTION_DETAIL_PREFIX + planUuid);
        return detail != null && DrVolumeOperationGuard.SOURCE_PROTECTION_HELD.equals(detail.getValue());
    }

    static boolean isAblestackDr(DrPlanVO plan) {
        return plan != null && DrConstants.DIRECTION_KVM_TO_KVM.equals(plan.getDirection())
                && DrConstants.ENGINE_TYPE_FTCTL_DR.equals(plan.getEngineType());
    }

    public SourceAuthority read(String planUuid, String vmUuid) {
        String normalizedVmUuid = normalizeUuid(vmUuid);
        DrPlanVO plan = planDao.findByUuid(normalizeUuid(planUuid));
        if (!isAblestackDr(plan) || plan.getRemoved() != null
                || !normalizedVmUuid.equals(plan.getSourceExternalRef())) {
            throw new CloudRuntimeException("DR_SOURCE_VM_IDENTITY_INVALID: source relationship is unavailable");
        }
        return withSnapshotCheckpoint(plan, normalizedVmUuid);
    }

    SourceAuthority withSnapshotCheckpoint(DrPlanVO plan, String vmUuid) {
        SourceAuthority authority = local(plan, vmUuid);
        if (!authority.isConfirmed()) {
            return authority;
        }
        DrRestorePointVO point = restorePointDao.findLatestTargetReadyByPlanId(plan.getId());
        return new SourceAuthority(authority.getPlanUuid(), authority.getVmUuid(), authority.getSide(),
                authority.getGeneration(), true, null, Set.of(), point == null ? null : point.getSourceSnapshotRef());
    }

    public SourceAuthority local(DrPlanVO plan, String vmUuid) {
        DrRunVO run = runDao.findActiveByPlanId(plan.getId());
        DrCurrentAuthorityProjection authority = authorityResolver.resolve(plan);
        boolean confirmed = DrConstants.AUTHORITY_SIDE_SOURCE.equals(plan.getActiveSide()) && authority.isConsistent() && authority.getAuthoritySequence() != null
                && authority.getTransitionRunUuid() == null && run == null && DrConstants.AUTHORITY_SIDE_SOURCE.equals(authority.getAuthoritySide())
                && STABLE_SOURCE_STATES.contains(plan.getState());
        return new SourceAuthority(plan.getUuid(), vmUuid, authority.getAuthoritySide(), authority.getAuthoritySequence(), confirmed,
                run == null ? null : run.getUuid(), sourceRunOperations(plan, run));
    }

    private Set<Operation> sourceRunOperations(DrPlanVO plan, DrRunVO run) {
        if (run == null) {
            return Set.of();
        }
        if (DrConstants.RUN_TYPE_FAILOVER.equals(run.getRunType()) && !DrFailoverExecutionPolicy.isDisaster(run)
                && DrConstants.AUTHORITY_SIDE_SOURCE.equals(plan.getActiveSide())) {
            DrCutoverSessionVO session = cutoverDao.findActiveByRunId(run.getId());
            if ((session == null || "ABORTING".equals(session.getState())) && allTargetVmsStopped(plan.getId())) {
                return EnumSet.of(Operation.START, Operation.STOP);
            }
            return Set.of(Operation.STOP);
        }
        if (DrConstants.RUN_TYPE_FAILBACK.equals(run.getRunType())) {
            DrFailbackSessionVO session = failbackDao.findActiveByRunId(run.getId());
            if (session != null && "SOURCE_STARTING".equals(session.getState()) && session.getTargetStoppedAt() != null
                    && "POWERED_OFF".equals(session.getTargetPowerState())) {
                return EnumSet.of(Operation.START, Operation.STOP);
            }
            return Set.of(Operation.STOP);
        }
        return Set.of();
    }

    private boolean allTargetVmsStopped(long planId) {
        return replicaDao.listActiveByPlanId(planId).stream()
                .filter(replica -> replica.getTargetVmId() != null)
                .allMatch(replica -> {
                    UserVmVO vm = userVmDao.findById(replica.getTargetVmId());
                    return vm != null && vm.getState() == State.Stopped && vm.getHostId() == null;
                });
    }

    public SourceAuthority remote(long vmId, String planUuid) {
        VMInstanceDetailVO binding = detailsDao.findDetail(vmId, controllerKey(planUuid));
        UserVmVO vm = userVmDao.findById(vmId);
        if (binding == null || vm == null) {
            return null;
        }
        DrSiteVO controller = findController(binding.getValue());
        if (controller == null) {
            return null;
        }
        try (DrResolvedSiteCredential credential = credentialService.resolveCredential(controller)) {
            if (credential == null || !credential.hasSecrets()
                    || !DrConstants.CREDENTIAL_TYPE_MOLD_API.equals(credential.getCredential().getCredentialType())) {
                return null;
            }
            JsonObject request = new JsonObject();
            request.addProperty("planUuid", planUuid);
            request.addProperty("sourceVmUuid", vm.getUuid());
            JsonObject response = moldClient.executeSiteAgentCommand(credential, DrVmOperationGuard.READ_SOURCE_AUTHORITY, GSON.toJson(request), null);
            if (response == null || !response.has("answerjson")) {
                return null;
            }
            SourceAuthority authority = GSON.fromJson(response.get("answerjson").getAsString(), SourceAuthority.class);
            if (authority == null || !planUuid.equals(authority.getPlanUuid()) || !vm.getUuid().equals(authority.getVmUuid())) {
                return null;
            }
            return authority;
        } catch (RuntimeException e) {
            return null;
        }
    }

    JsonObject coordinateMigration(long vmId, String planUuid, JsonObject payload) {
        VMInstanceDetailVO binding = detailsDao.findDetail(vmId, controllerKey(planUuid));
        DrSiteVO controller = binding == null ? null : findController(binding.getValue());
        if (controller == null || !hasRemoteProtection(vmId, planUuid)) {
            throw new CloudRuntimeException("DR_MIGRATION_AUTHORITY_CHANGED: source controller is not registered");
        }
        try (DrResolvedSiteCredential credential = credentialService.resolveCredential(controller)) {
            if (credential == null || !credential.hasSecrets()
                    || !DrConstants.CREDENTIAL_TYPE_MOLD_API.equals(credential.getCredential().getCredentialType())) {
                throw new CloudRuntimeException("DR_MIGRATION_AUTHORITY_CHANGED: source controller credentials are unavailable");
            }
            JsonObject result = moldClient.executeSiteAgentCommand(credential,
                    DrVmOperationGuard.COORDINATE_SOURCE_MIGRATION, GSON.toJson(payload), null);
            if (result != null && result.has("result") && !result.get("result").getAsBoolean()
                    && result.has("details") && result.get("details").isJsonPrimitive()) {
                throw new InvalidParameterValueException(result.get("details").getAsString());
            }
            if (result == null || !result.has("answerjson")) {
                throw new CloudRuntimeException("DR_MIGRATION_AUTHORITY_CHANGED: source controller did not acknowledge the migration");
            }
            return GSON.fromJson(result.get("answerjson").getAsString(), JsonObject.class);
        }
    }

    public String changePower(String planUuid, String vmUuid, String runUuid, Operation operation) {
        String plan = normalizeUuid(planUuid);
        String run = normalizeUuid(runUuid);
        UserVmVO vm = userVmDao.findByUuid(normalizeUuid(vmUuid));
        if ((operation != Operation.START && operation != Operation.STOP) || vm == null || !hasRemoteProtection(vm.getId(), plan)) {
            throw new CloudRuntimeException("DR_SOURCE_VM_OPERATION_DENIED: source power requires a protected Plan and Run");
        }
        SourceAuthority authority = remote(vm.getId(), plan);
        if (authority == null || !authority.permits(plan, vm.getUuid(), run, authority.getGeneration(), operation)) {
            throw new CloudRuntimeException("DR_SOURCE_VM_OPERATION_DENIED: source power authority is unavailable");
        }
        try (var grant = DrVmOperationGuard.sourceInternal(vm.getId(), authority, operation)) {
            if (operation == Operation.START && vm.getState() != State.Running) {
                userVmManager.startVirtualMachine(vm.getId(), null, new HashMap<>(), null);
            } else if (operation == Operation.STOP && vm.getState() != State.Stopped) {
                userVmManager.stopVirtualMachine(vm.getId(), true);
            }
        } catch (Exception e) {
            throw new CloudRuntimeException("DR_SOURCE_VM_OPERATION_FAILED: source VM did not reach the required power state", e);
        }
        UserVmVO current = userVmDao.findById(vm.getId());
        State expected = operation == Operation.START ? State.Running : State.Stopped;
        if (current == null || current.getState() != expected
                || (expected == State.Stopped && current.getHostId() != null)) {
            throw new CloudRuntimeException("DR_SOURCE_VM_OPERATION_FAILED: source VM did not reach " + expected);
        }
        return expected == State.Running ? "POWERED_ON" : "POWERED_OFF";
    }
}
