// Licensed to the Apache Software Foundation (ASF) under one
// or more contributor license agreements. See the NOTICE file
// distributed with this work for additional information
// regarding copyright ownership. The ASF licenses this file
// to you under the Apache License, Version 2.0 (the
// "License"); you may not use this file except in compliance
// with the License. You may obtain a copy of the License at
//
// http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing,
// software distributed under the License is distributed on an
// "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
// KIND, either express or implied. See the License for the
// specific language governing permissions and limitations
// under the License.

package org.apache.cloudstack.backup;

import java.util.HashMap;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AblestackCommvaultUnsubmittedDeleteTest {
    private final AblestackCommvaultBackupProvider provider = new AblestackCommvaultBackupProvider();

    private BackupVO failedPlan() {
        BackupVO backup = new BackupVO();
        backup.setStatus(Backup.Status.Failed);
        backup.setExternalId("/staging/ablestack-commvault/i-2-625-VM/point");
        backup.setDetails(new HashMap<>());
        backup.getDetails().put("commvault.failure.phase", "backup-plan");
        return backup;
    }

    @Test
    public void failedInitialPlanNeedsNoLegacyJobLookupOrExternalDelete() {
        BackupVO backup = failedPlan();
        assertTrue(ReflectionTestUtils.invokeMethod(provider, "deleteOwnedBackup", backup, false));
    }

    @Test
    public void missingFailureProofDoesNotPermitDeletingAnUnknownLegacySubmission() {
        BackupVO backup = failedPlan();
        backup.getDetails().clear();
        assertFalse(provider.isUnsubmittedVolumePreparationFailure(backup));
    }

    @Test
    public void laterFailurePhasesRemainProtected() {
        BackupVO backup = failedPlan();
        for (String phase : new String[]{"backup-start", "source", "external-transfer", "metadata-finalize"}) {
            backup.getDetails().put("commvault.failure.phase", phase);
            assertFalse(provider.isUnsubmittedVolumePreparationFailure(backup));
        }
    }

    @Test
    public void onlyFailedRecordsCanBeProvenUnsubmitted() {
        BackupVO backup = failedPlan();
        for (Backup.Status status : Backup.Status.values()) {
            if (status == Backup.Status.Failed) { continue; }
            backup.setStatus(status);
            assertFalse(provider.isUnsubmittedVolumePreparationFailure(backup));
        }
    }

    @Test
    public void aPersistedManifestRetainsItsNormalCleanupAndSubmissionChecks() {
        BackupVO backup = failedPlan();
        backup.getDetails().put(ThirdPartyBackupManifest.DETAIL_KEY, "{}");
        assertFalse(provider.isUnsubmittedVolumePreparationFailure(backup));
    }

    @Test
    public void aVolumeModeMarkerRetainsItsNormalCleanupAndSubmissionChecks() {
        BackupVO backup = failedPlan();
        backup.getDetails().put(ThirdPartyBackupManifest.MODE_KEY, ThirdPartyBackupManifest.VOLUME_MODE);
        assertFalse(provider.isUnsubmittedVolumePreparationFailure(backup));
    }

    @Test
    public void anAdmissionIntentCannotBeDiscardedAsAnUnsubmittedRecord() {
        BackupVO backup = failedPlan();
        backup.getDetails().put(ThirdPartyBackupAdmission.BACKUP_KEY, "{}");
        assertFalse(provider.isUnsubmittedVolumePreparationFailure(backup));
    }

    @Test
    public void existingLegacyJobReferencesAndMalformedPathsRemainProtected() {
        BackupVO backup = failedPlan();
        for (String externalId : new String[]{null, "", "123", "relative/path", "/staging/point,123"}) {
            backup.setExternalId(externalId);
            assertFalse(provider.isUnsubmittedVolumePreparationFailure(backup));
        }
    }
}
