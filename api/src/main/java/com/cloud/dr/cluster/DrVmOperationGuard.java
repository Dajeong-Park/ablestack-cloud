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

package com.cloud.dr.cluster;

import java.io.Serializable;
import java.util.EnumSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.cloud.utils.component.ComponentContext;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;

/** Uses the DR plugin to validate a local mutation and carry scoped authorization to VM jobs. */
public final class DrVmOperationGuard {
    public static final String SOURCE_MIGRATION_TRIGGER = "SOURCE_LIVE_MIGRATION";
    public static final String COORDINATE_SOURCE_MIGRATION = "COORDINATE_SOURCE_MIGRATION";
    public static final String READ_SOURCE_AUTHORITY = "READ_SOURCE_VM_AUTHORITY";
    public static final String CONTROLLER_ENDPOINT = "sourceVmAuthorityController";
    public static final String CONTROLLER_DETAIL_PREFIX = "dr.source.authority.";

    public static final class SourceAuthority {
        private final String planUuid;
        private final String vmUuid;
        private final String side;
        private final Long generation;
        private final boolean confirmed;
        private final String runUuid;
        private final Set<Operation> runOperations;
        private final String checkpointRef;

        public SourceAuthority(String planUuid, String vmUuid, String side, Long generation, boolean confirmed,
                String runUuid, Set<Operation> runOperations) {
            this(planUuid, vmUuid, side, generation, confirmed, runUuid, runOperations, null);
        }

        public SourceAuthority(String planUuid, String vmUuid, String side, Long generation, boolean confirmed,
                String runUuid, Set<Operation> runOperations, String checkpointRef) {
            this.planUuid = planUuid;
            this.vmUuid = vmUuid;
            this.side = side;
            this.generation = generation;
            this.confirmed = confirmed;
            this.runUuid = runUuid;
            this.runOperations = Set.copyOf(runOperations);
            this.checkpointRef = checkpointRef;
        }

        public String getPlanUuid() { return planUuid; }
        public String getVmUuid() { return vmUuid; }
        public String getSide() { return side; }
        public Long getGeneration() { return generation; }
        public boolean isConfirmed() { return confirmed; }
        public String getRunUuid() { return runUuid; }
        public String getCheckpointRef() { return checkpointRef; }

        public boolean permits(String plan, String vm, String run, Long epoch, Operation operation) {
            return generation != null && Objects.equals(generation, epoch)
                    && Objects.equals(planUuid, plan) && Objects.equals(vmUuid, vm)
                    && run != null && run.equals(runUuid) && runOperations != null && runOperations.contains(operation);
        }
    }

    public static boolean isControllerDetail(String key) {
        return key != null && key.regionMatches(true, 0, CONTROLLER_DETAIL_PREFIX, 0, CONTROLLER_DETAIL_PREFIX.length());
    }

    public enum Operation {
        START, STOP, REBOOT, DESTROY, EXPUNGE, RESTORE, CHANGE_OFFERING, MIGRATE, CHANGE_NIC,
        SNAPSHOT_DISK, SNAPSHOT_MEMORY, SNAPSHOT_DELETE, SNAPSHOT_REVERT
    }

    // Only Cloud service code constructs a grant. The worker revalidates its recorded Run and VM.
    public static final class Grant implements Serializable {
        private static final long serialVersionUID = 1L;

        private final long planId;
        private final long runId;
        private final long vmId;
        private final EnumSet<Operation> operations;
        private final String sourcePlanUuid;
        private final String sourceRunUuid;
        private final Long authorityGeneration;
        private final boolean generationScoped;

        private Grant(long planId, long runId, long vmId, String sourcePlanUuid, String sourceRunUuid,
                Long authorityGeneration, boolean generationScoped, Operation operation, Operation... additionalOperations) {
            this.planId = planId;
            this.runId = runId;
            this.vmId = vmId;
            this.sourcePlanUuid = sourcePlanUuid;
            this.sourceRunUuid = sourceRunUuid;
            this.authorityGeneration = authorityGeneration;
            this.generationScoped = generationScoped;
            this.operations = EnumSet.of(operation, additionalOperations);
        }

        public long getPlanId() { return planId; }

        public long getRunId() { return runId; }
        public String getSourcePlanUuid() { return sourcePlanUuid; }
        public String getSourceRunUuid() { return sourceRunUuid; }
        public Long getAuthorityGeneration() { return authorityGeneration; }
        public boolean isGenerationScoped() { return generationScoped; }

        public boolean permits(long vmId, Operation operation) {
            return this.vmId == vmId && operations.contains(operation);
        }
    }

    private static final ThreadLocal<Grant> currentGrant = new ThreadLocal<>();

    private DrVmOperationGuard() {
    }

    public static RunnableScope internal(long planId, long runId, long vmId, Operation operation, Operation... additionalOperations) {
        return bind(new Grant(planId, runId, vmId, null, null, null, false, operation, additionalOperations));
    }

    public static RunnableScope internalAtGeneration(long planId, long runId, long vmId, Long generation,
            Operation operation, Operation... additionalOperations) {
        return bind(new Grant(planId, runId, vmId, null, null, generation, true, operation, additionalOperations));
    }

    public static RunnableScope sourceInternal(long vmId, SourceAuthority authority, Operation operation) {
        return bind(new Grant(0, 0, vmId, authority.getPlanUuid(), authority.getRunUuid(), authority.getGeneration(), true, operation));
    }

    public static void bindSourceController(String planUuid, String vmUuid, String controllerEndpoint) {
        DisasterRecoveryHelper helper = policy();
        if (helper != null) {
            helper.bindSourceController(planUuid, vmUuid, controllerEndpoint);
        }
    }

    public static SourceAuthority readSourceAuthority(String planUuid, String vmUuid) {
        DisasterRecoveryHelper helper = policy();
        if (helper == null) {
            throw new IllegalStateException("DR source authority is unavailable");
        }
        return helper.readSourceAuthority(planUuid, vmUuid);
    }

    public static RunnableScope bind(Grant grant) {
        Grant previous = currentGrant.get();
        if (grant == null) {
            currentGrant.remove();
        } else {
            currentGrant.set(grant);
        }
        return () -> {
            if (previous == null) {
                currentGrant.remove();
            } else {
                currentGrant.set(previous);
            }
        };
    }

    public static Grant grantFor(long vmId) {
        Grant grant = currentGrant.get();
        return grant != null && grant.vmId == vmId ? grant : null;
    }

    public static void check(long vmId, Operation operation) {
        DisasterRecoveryHelper helper = policy();
        if (helper != null) {
            helper.checkVmOperation(vmId, operation, grantFor(vmId));
        }
    }

    public static RunnableScope enter(long vmId, Operation operation) {
        DisasterRecoveryHelper helper = policy();
        return helper == null ? () -> { } : helper.enterVmOperation(vmId, operation, grantFor(vmId));
    }

    public static void checkLiveMigration(long vmId, Long destinationHostId) {
        DisasterRecoveryHelper helper = policy();
        if (helper != null) {
            helper.checkLiveMigration(vmId, destinationHostId);
        }
    }

    public static Migration beginLiveMigration(long vmId, long sourceHostId, long destinationHostId,
            boolean changesStorage) {
        DisasterRecoveryHelper helper = policy();
        return helper == null ? Migration.UNPROTECTED
                : helper.beginLiveMigration(vmId, sourceHostId, destinationHostId, changesStorage);
    }

    public static String coordinateSourceMigration(String request) {
        DisasterRecoveryHelper helper = policy();
        if (helper == null) {
            throw new IllegalStateException("DR source migration coordination is unavailable");
        }
        return helper.coordinateSourceMigration(request);
    }

    public static OfferingChange beginOfferingChange(long vmId, long offeringId, boolean changesStorage) {
        DisasterRecoveryHelper helper = policy();
        return helper == null ? OfferingChange.UNPROTECTED
                : helper.beginOfferingChange(vmId, offeringId, changesStorage, grantFor(vmId));
    }

    public interface OfferingChange extends RunnableScope {
        OfferingChange UNPROTECTED = () -> false;
        OfferingChange COMPUTE_ONLY = () -> true;

        boolean isComputeOnly();

        default void complete() { }
        @Override
        default void close() { }
    }

    public interface Migration extends RunnableScope {
        Migration UNPROTECTED = new Migration() {
            @Override
            public void complete() { }

            @Override
            public void close() { }
        };

        void complete();
    }

    public static Map<String, String> restrictions(long vmId) {
        DisasterRecoveryHelper helper = policy();
        return helper != null ? helper.getVmOperationRestrictions(vmId) : Map.of();
    }

    public static Map<String, String> snapshotRestrictions(long vmId) {
        DisasterRecoveryHelper helper = policy();
        return helper != null ? helper.getVmSnapshotRestrictions(vmId) : Map.of();
    }

    private static DisasterRecoveryHelper policy() {
        try {
            return ComponentContext.getDelegateComponentOfType(DisasterRecoveryHelper.class);
        } catch (NoSuchBeanDefinitionException absent) {
            return null;
        }
    }

    @FunctionalInterface
    public interface RunnableScope extends AutoCloseable {
        @Override
        void close();
    }
}
