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

import java.util.Collection;
import java.util.Map;

import org.springframework.beans.factory.NoSuchBeanDefinitionException;

import com.cloud.dr.cluster.DrVmOperationGuard.RunnableScope;
import com.cloud.utils.component.ComponentContext;

/** Validates DR disk topology changes in Cloud service and worker paths. */
public final class DrVolumeOperationGuard {
    public static final String SOURCE_PROTECTION_DETAIL_PREFIX = "dr.source.volume.";
    public static final String RELEASE_REMOTE_SOURCE = "RELEASE_SOURCE_VOLUMES";
    public static final String SOURCE_PROTECTION_HELD = "held";
    public static final String SOURCE_PROTECTION_RELEASED = "released";

    public enum Operation {
        ATTACH, DETACH, DESTROY, EXPUNGE, RESIZE, MIGRATE, SNAPSHOT, SNAPSHOT_DELETE, SNAPSHOT_FORCE_DELETE, SNAPSHOT_POLICY, VM_SNAPSHOT_EXPORT, REVERT, REPLACE_ROOT
    }

    public static final class CleanupGrant {
        private final long planId;
        private final long runId;
        private final long volumeId;

        private CleanupGrant(long planId, long runId, long volumeId) {
            this.planId = planId;
            this.runId = runId;
            this.volumeId = volumeId;
        }

        public long getPlanId() { return planId; }

        public long getRunId() { return runId; }
    }

    private static final ThreadLocal<CleanupGrant> cleanupGrant = new ThreadLocal<>();

    private DrVolumeOperationGuard() {
    }

    public static RunnableScope cleanup(long planId, long runId, long volumeId) {
        CleanupGrant previous = cleanupGrant.get();
        cleanupGrant.set(new CleanupGrant(planId, runId, volumeId));
        return () -> {
            if (previous == null) {
                cleanupGrant.remove();
            } else {
                cleanupGrant.set(previous);
            }
        };
    }

    public static void check(long volumeId, Long vmId, Operation operation) {
        DisasterRecoveryHelper helper = helper();
        if (helper != null) {
            helper.checkVolumeOperation(volumeId, vmId, operation, grantFor(volumeId));
        }
    }

    public static RunnableScope enter(long volumeId, Long vmId, Operation operation) {
        DisasterRecoveryHelper helper = helper();
        return helper == null ? () -> { } : helper.enterVolumeOperation(volumeId, vmId, operation, grantFor(volumeId));
    }

    public static RunnableScope enterUserSnapshot(long volumeId, Operation operation, String snapshotName) {
        DisasterRecoveryHelper helper = helper();
        return helper == null ? () -> { } : helper.enterUserVolumeSnapshot(volumeId, operation, snapshotName);
    }

    public static RunnableScope enterVm(long vmId, Collection<Long> volumeIds, Operation operation) {
        DisasterRecoveryHelper helper = helper();
        return helper == null ? () -> { } : helper.enterVmDiskOperation(vmId, volumeIds, operation);
    }

    public static String snapshotRejection(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            String message = cause.getMessage();
            if (message != null && (message.startsWith("DR_USER_SNAPSHOT_") || message.startsWith("DR_VOLUME_OPERATION_BLOCKED:"))) {
                return message;
            }
            if (cause == cause.getCause()) {
                break;
            }
        }
        return null;
    }

    public static Map<String, String> restrictions(long volumeId) {
        DisasterRecoveryHelper helper = helper();
        return helper != null ? helper.getVolumeOperationRestrictions(volumeId) : Map.of();
    }

    public static void recordRemoteSource(String planUuid, String sourceVmUuid, boolean release, boolean required) {
        DisasterRecoveryHelper helper = helper();
        if (helper != null) {
            helper.recordRemoteSourceVolumeProtection(planUuid, sourceVmUuid, release, required);
        }
    }

    public static boolean isSourceProtectionDetail(String key) {
        return key != null && key.regionMatches(true, 0, SOURCE_PROTECTION_DETAIL_PREFIX, 0, SOURCE_PROTECTION_DETAIL_PREFIX.length());
    }

    private static CleanupGrant grantFor(long volumeId) {
        CleanupGrant grant = cleanupGrant.get();
        return grant != null && grant.volumeId == volumeId ? grant : null;
    }

    private static DisasterRecoveryHelper helper() {
        try {
            return ComponentContext.getDelegateComponentOfType(DisasterRecoveryHelper.class);
        } catch (NoSuchBeanDefinitionException unavailable) {
            return null;
        }
    }
}
