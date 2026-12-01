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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import javax.inject.Inject;

import org.apache.cloudstack.context.CallContext;

import com.cloud.dr.cluster.DrVmOperationGuard.Grant;
import com.cloud.dr.cluster.DrVmOperationGuard.Operation;
import com.cloud.dr.dao.DrCutoverSessionDao;
import com.cloud.dr.dao.DrPlanDao;
import com.cloud.dr.dao.DrReplicaDao;
import com.cloud.dr.dao.DrRunDao;
import com.cloud.dr.dao.DrTargetResourceClaimDao;
import com.cloud.dr.dao.DrTestSessionDao;
import com.cloud.exception.InvalidParameterValueException;
import com.cloud.user.Account;
import com.cloud.vm.VMInstanceDetailVO;
import com.cloud.vm.dao.VMInstanceDetailsDao;

/** Uses local durable ownership and authority for ordinary VM operations. */
public class DrVmOperationPolicy {
    @Inject private DrPlanDao planDao;
    @Inject private DrReplicaDao replicaDao;
    @Inject private DrTestSessionDao testSessionDao;
    @Inject private DrTargetResourceClaimDao claimDao;
    @Inject private DrRunDao runDao;
    @Inject private DrCutoverSessionDao cutoverSessionDao;
    @Inject private VMInstanceDetailsDao detailsDao;

    public void check(long vmId, Operation operation, Grant grant) {
        Decision decision = evaluate(vmId);
        String reason = decision.reasonFor(operation);
        if (reason == null) {
            return;
        }
        if (grant != null && (decision.test != null
                ? allowsTestOperation(decision.plan, decision.test, vmId, operation, grant)
                : decision.replicaOwned && allowsReplicaOperation(decision.plan, vmId, operation, grant))) {
            return;
        }
        throw blocked(vmId, operation, decision.plan, reason);
    }

    public Map<String, String> ordinaryRestrictions(long vmId) {
        Decision decision = evaluate(vmId);
        Map<String, String> restrictions = new LinkedHashMap<>();
        for (Operation operation : Operation.values()) {
            String reason = decision.reasonFor(operation);
            if (reason != null) {
                restrictions.put(operation.name().toLowerCase(Locale.ROOT), reason);
            }
        }
        return restrictions;
    }

    private Decision evaluate(long vmId) {
        DrTargetResourceClaimVO claim = claimDao.findActiveByResourceKey("VM:" + vmId);
        List<DrReplicaVO> replicas = replicaDao.listActiveByTargetVmId(vmId);
        List<DrTestSessionVO> tests = testSessionDao.listActiveByTargetVmId(vmId);
        if (replicas.size() > 1 || tests.size() > 1
                || !tests.isEmpty() && (claim != null || !replicas.isEmpty())) {
            return Decision.restricted(null, "INCONSISTENT_OWNERSHIP");
        }
        DrReplicaVO replica = replicas.isEmpty() ? null : replicas.get(0);
        if (claim != null && replica != null && (claim.getPlanId() != replica.getPlanId() || claim.getReplicaId() != replica.getId())) {
            return Decision.restricted(null, "INCONSISTENT_OWNERSHIP");
        }
        if (!tests.isEmpty()) {
            DrTestSessionVO test = tests.get(0);
            return new Decision(planDao.findById(test.getPlanId()), test, false, false, "ISOLATED_TEST_VM");
        }
        if (claim == null && replica == null) {
            return evaluateMaterializingVm(vmId);
        }
        DrPlanVO plan = planDao.findById(claim != null ? claim.getPlanId() : replica.getPlanId());
        if (plan == null || plan.getRemoved() != null) {
            return Decision.restricted(plan, "OWNERSHIP_NEEDS_RECONCILIATION");
        }
        DrRunVO currentRun = runDao.findActiveByPlanId(plan.getId());
        if (currentRun == null && protectionReleased(plan, claim, replica)) {
            return Decision.UNRESTRICTED;
        }
        if (currentRun != null) {
            return new Decision(plan, null, true, false, "OPERATION_IN_PROGRESS");
        }
        if (replica != null && DrConstants.AUTHORITY_SIDE_TARGET.equals(plan.getActiveSide())) {
            return new Decision(plan, null, true, true, "FAILBACK_RESOURCES_PROTECTED");
        }
        return new Decision(plan, null, true, false, "PROTECTED_STANDBY");
    }

    private boolean protectionReleased(DrPlanVO plan, DrTargetResourceClaimVO claim, DrReplicaVO replica) {
        if (!DrConstants.PLAN_STATE_UNPROTECTED.equals(plan.getState())
                || !DrConstants.ADMIN_STATE_DISABLED.equals(plan.getAdminState())) {
            return false;
        }
        if (claim == null) {
            return true;
        }
        if (replica != null) {
            return false;
        }
        // Older releases could remove the replica but leave the claim unchanged.
        DrRunVO latest = runDao.findLatestByPlanId(plan.getId());
        return latest != null && DrConstants.RUN_TYPE_RELEASE.equals(latest.getRunType())
                && DrConstants.RUN_STATE_SUCCEEDED.equals(latest.getState()) && latest.getCompleted() != null;
    }

    private Decision evaluateMaterializingVm(long vmId) {
        VMInstanceDetailVO detail = detailsDao.findDetail(vmId, "dr.plan.id");
        if (detail == null) {
            return Decision.UNRESTRICTED;
        }
        // Reserved deployment details exist before the replica or test-session row is linked.
        DrPlanVO plan;
        try {
            plan = planDao.findById(Long.parseLong(detail.getValue()));
        } catch (NumberFormatException invalid) {
            return Decision.restricted(null, "OWNERSHIP_NEEDS_RECONCILIATION");
        }
        if (plan == null || plan.getRemoved() != null || DrConstants.PLAN_STATE_UNPROTECTED.equals(plan.getState())) {
            return Decision.UNRESTRICTED;
        }
        return Decision.restricted(plan, "MATERIALIZING_TARGET");
    }

    private static final class Decision {
        private static final Decision UNRESTRICTED = restricted(null, null);
        private final DrPlanVO plan;
        private final DrTestSessionVO test;
        private final boolean replicaOwned;
        private final boolean allowsOperatingPower;
        private final String reason;

        private Decision(DrPlanVO plan, DrTestSessionVO test, boolean replicaOwned, boolean allowsOperatingPower, String reason) {
            this.plan = plan;
            this.test = test;
            this.replicaOwned = replicaOwned;
            this.allowsOperatingPower = allowsOperatingPower;
            this.reason = reason;
        }

        private static Decision restricted(DrPlanVO plan, String reason) {
            return new Decision(plan, null, false, false, reason);
        }

        private String reasonFor(Operation operation) {
            if (allowsOperatingPower && (operation == Operation.START || operation == Operation.STOP || operation == Operation.REBOOT)) {
                return null;
            }
            return reason;
        }
    }

    private boolean allowsTestOperation(DrPlanVO plan, DrTestSessionVO test, long vmId,
            Operation operation, Grant grant) {
        DrRunVO run = authorizedRun(plan, vmId, operation, grant);
        if (run == null || run.getCompleted() != null) {
            return false;
        }
        if (DrConstants.RUN_TYPE_TEST_FAILOVER.equals(run.getRunType()) && run.getId() == test.getRunId()) {
            return operation == Operation.START || operation == Operation.CHANGE_NIC
                    || (operation == Operation.CHANGE_OFFERING && DrTestSessionState.CLOUD_VM_CREATING.equals(test.getState())
                    && DrRunTargetCompute.fromRun(run) != null);
        }
        return DrConstants.RUN_TYPE_TEST_CLEANUP.equals(run.getRunType())
                && Objects.equals(run.getId(), test.getCleanupRunId()) && isCleanupOperation(operation);
    }

    private boolean allowsReplicaOperation(DrPlanVO plan, long vmId, Operation operation, Grant grant) {
        DrRunVO run = authorizedRun(plan, vmId, operation, grant);
        if (run == null) {
            return false;
        }
        if (DrConstants.RUN_TYPE_RELEASE.equals(run.getRunType())) {
            return run.getCompleted() == null && !DrConstants.AUTHORITY_SIDE_TARGET.equals(plan.getActiveSide())
                    && isCleanupOperation(operation);
        }
        if (DrConstants.RUN_TYPE_FAILOVER.equals(run.getRunType())) {
            if (run.getCompleted() == null) {
                if (operation == Operation.START) {
                    return true;
                }
                if (operation == Operation.CHANGE_OFFERING && DrConstants.AUTHORITY_SIDE_SOURCE.equals(plan.getActiveSide())
                        && DrRunTargetCompute.fromRun(run) != null) {
                    return true;
                }
            }
            DrCutoverSessionVO cutover = cutoverSessionDao.findActiveByRunId(run.getId());
            return cutover != null && cutover.getPlanId() == plan.getId()
                    && (operation == Operation.STOP && "ABORTING".equals(cutover.getState())
                            || operation == Operation.START && "COMMITTED".equals(cutover.getCommitState())
                            && cutover.getAuthorityEndedAt() == null
                            && DrConstants.AUTHORITY_SIDE_TARGET.equals(plan.getActiveSide()));
        }
        return DrConstants.RUN_TYPE_FAILBACK.equals(run.getRunType()) && run.getCompleted() == null
                && (operation == Operation.START || operation == Operation.STOP);
    }

    private DrRunVO authorizedRun(DrPlanVO plan, long vmId, Operation operation, Grant grant) {
        if (plan == null || plan.getRemoved() != null || grant == null
                || grant.getPlanId() != plan.getId() || !grant.permits(vmId, operation)) {
            return null;
        }
        DrRunVO run = runDao.findById(grant.getRunId());
        return run != null && run.getRemoved() == null && run.getPlanId() == plan.getId() ? run : null;
    }

    private boolean isCleanupOperation(Operation operation) {
        return operation == Operation.STOP || operation == Operation.DESTROY || operation == Operation.EXPUNGE;
    }

    private InvalidParameterValueException blocked(long vmId, Operation operation, DrPlanVO plan, String reason) {
        CallContext context = CallContext.current();
        Account account = context != null ? context.getCallingAccount() : null;
        String planRef = plan != null && account != null && account.getType() == Account.Type.ADMIN
                ? " plan=" + plan.getUuid() : "";
        return new InvalidParameterValueException("DR_VM_OPERATION_BLOCKED: operation="
                + operation.name().toLowerCase(Locale.ROOT) + " vm=" + vmId + planRef + " reason=" + reason
                + ". Use the disaster recovery plan to manage this VM or release protection.");
    }
}
