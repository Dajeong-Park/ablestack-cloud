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

import com.cloud.utils.component.Adapter;

public interface DisasterRecoveryHelper extends Adapter {

    void checkVmCanBeDestroyed(long vmId);
    void checkVmCanBeStarted(long vmId);
    default void checkVmOperation(long vmId, DrVmOperationGuard.Operation operation, DrVmOperationGuard.Grant grant) {
    }

    default Map<String, String> getVmOperationRestrictions(long vmId) {
        return Map.of();
    }

    default Map<String, String> getVmSnapshotRestrictions(long vmId) {
        return Map.of();
    }

    default DrVmOperationGuard.RunnableScope enterVmOperation(long vmId, DrVmOperationGuard.Operation operation, DrVmOperationGuard.Grant grant) {
        checkVmOperation(vmId, operation, grant);
        return () -> { };
    }

    default void checkVolumeOperation(long volumeId, Long vmId, DrVolumeOperationGuard.Operation operation,
            DrVolumeOperationGuard.CleanupGrant grant) {
    }

    default Map<String, String> getVolumeOperationRestrictions(long volumeId) {
        return Map.of();
    }

    default DrVmOperationGuard.RunnableScope enterVolumeOperation(long volumeId, Long vmId,
            DrVolumeOperationGuard.Operation operation, DrVolumeOperationGuard.CleanupGrant grant) {
        checkVolumeOperation(volumeId, vmId, operation, grant);
        return () -> { };
    }

    default DrVmOperationGuard.RunnableScope enterUserVolumeSnapshot(long volumeId,
            DrVolumeOperationGuard.Operation operation, String snapshotName) {
        return enterVolumeOperation(volumeId, null, operation, null);
    }

    default DrVmOperationGuard.RunnableScope enterVmDiskOperation(long vmId, Collection<Long> volumeIds, DrVolumeOperationGuard.Operation operation) {
        return () -> { };
    }

    default void recordRemoteSourceVolumeProtection(String planUuid, String sourceVmUuid, boolean release, boolean required) {
    }

    default DrVmOperationGuard.OfferingChange beginOfferingChange(long vmId, long offeringId, boolean changesStorage,
            DrVmOperationGuard.Grant grant) {
        checkVmOperation(vmId, DrVmOperationGuard.Operation.CHANGE_OFFERING, grant);
        return DrVmOperationGuard.OfferingChange.UNPROTECTED;
    }

    default void checkLiveMigration(long vmId, Long destinationHostId) {
        checkVmOperation(vmId, DrVmOperationGuard.Operation.MIGRATE, DrVmOperationGuard.grantFor(vmId));
    }

    default DrVmOperationGuard.Migration beginLiveMigration(long vmId, long sourceHostId,
            long destinationHostId, boolean changesStorage) {
        checkLiveMigration(vmId, destinationHostId);
        return DrVmOperationGuard.Migration.UNPROTECTED;
    }

    default String coordinateSourceMigration(String request) {
        throw new IllegalStateException("DR source migration coordination is unavailable");
    }

    default void bindSourceController(String planUuid, String vmUuid, String controllerEndpoint) {
    }

    default DrVmOperationGuard.SourceAuthority readSourceAuthority(String planUuid, String vmUuid) {
        throw new IllegalStateException("DR source authority is unavailable");
    }
}
