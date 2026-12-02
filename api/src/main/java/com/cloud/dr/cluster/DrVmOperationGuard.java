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

import com.cloud.utils.component.ComponentContext;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;

/** Uses the DR plugin to validate a local mutation and carry scoped authorization to VM jobs. */
public final class DrVmOperationGuard {
    public enum Operation {
        START, STOP, REBOOT, DESTROY, EXPUNGE, RESTORE, CHANGE_OFFERING, MIGRATE, CHANGE_NIC
    }

    // Only Cloud service code constructs a grant. The worker revalidates its recorded Run and VM.
    public static final class Grant implements Serializable {
        private static final long serialVersionUID = 1L;

        private final long planId;
        private final long runId;
        private final long vmId;
        private final EnumSet<Operation> operations;

        private Grant(long planId, long runId, long vmId, Operation operation, Operation... additionalOperations) {
            this.planId = planId;
            this.runId = runId;
            this.vmId = vmId;
            this.operations = EnumSet.of(operation, additionalOperations);
        }

        public long getPlanId() { return planId; }

        public long getRunId() { return runId; }

        public boolean permits(long vmId, Operation operation) {
            return this.vmId == vmId && operations.contains(operation);
        }
    }

    private static final ThreadLocal<Grant> currentGrant = new ThreadLocal<>();

    private DrVmOperationGuard() {
    }

    public static RunnableScope internal(long planId, long runId, long vmId, Operation operation, Operation... additionalOperations) {
        return bind(new Grant(planId, runId, vmId, operation, additionalOperations));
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

    public static Map<String, String> restrictions(long vmId) {
        DisasterRecoveryHelper helper = policy();
        return helper != null ? helper.getVmOperationRestrictions(vmId) : Map.of();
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
