// Licensed to the Apache Software Foundation (ASF) under one
// or more contributor license agreements. See the NOTICE file
// distributed with this work for additional information
// regarding copyright ownership. The ASF licenses this file
// to you under the Apache License, Version 2.0 (the
// "License"); you may not use this file except in compliance
// with the License. You may obtain a copy of the License at
//
//   http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing,
// software distributed under the License is distributed on an
// "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
// KIND, either express or implied. See the License for the
// specific language governing permissions and limitations
// under the License.
package org.apache.cloudstack.backup.netbackup;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.apache.cloudstack.backup.ThirdPartyBackupManifest;
import org.apache.http.HttpVersion;
import org.apache.http.client.HttpClient;
import org.apache.http.client.methods.HttpUriRequest;
import org.apache.http.entity.StringEntity;
import org.apache.http.message.BasicHttpResponse;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class NetBackupCopyInventoryTest {
    private final Instant future = Instant.now().plusSeconds(86400);
    private final HttpClient http = mock(HttpClient.class);
    private final List<HttpUriRequest> requests = new ArrayList<>();
    private AblestackNetBackupClient client;
    private JSONObject catalog;
    private JSONObject slp;
    private JSONObject definition;
    private int slpStatus = 200;
    private int definitionStatus = 200;
    private int jobStatus = 84;
    private int jobResponseStatus = 200;

    @Before public void setup() throws Exception {
        client = new AblestackNetBackupClient("https://primary:1556/netbackup", "synthetic", 5);
        ReflectionTestUtils.setField(client, "httpClient", http);
        catalog = new JSONObject().put("data", new JSONObject().put("id", "host_123").put("attributes", new JSONObject()
                .put("policyName", "host-policy").put("clientName", "host").put("backupStatus", 0).put("primaryCopy", 1)
                .put("numCopies", 1).put("expiration", future.toString()).put("fragments", new JSONArray().put(fragment(1)))));
        slp = new JSONObject().put("data", new JSONArray().put(new JSONObject().put("id", "host_123").put("attributes", new JSONObject()
                .put("backupId", "host_123").put("clientName", "host").put("policyName", "host-policy")
                .put("slpName", "primary-offsite").put("slpVersion", 7).put("copies", new JSONArray()
                        .put(copy(1, "BACKUP", "COPYCOMPLETE")).put(copy(2, "DUPLICATE", "NOT_STARTED"))))));
        definition = new JSONObject().put("data", new JSONObject().put("id", "primary-offsite").put("attributes", new JSONObject()
                .put("slpName", "primary-offsite").put("versionNumber", 7).put("active", true).put("operationList", new JSONArray()
                        .put(operation(1, "BACKUP")).put(operation(2, "DUPLICATION")))));
        when(http.execute(any(HttpUriRequest.class))).thenAnswer(call -> {
            HttpUriRequest request = call.getArgument(0);
            requests.add(request);
            assertEquals("GET", request.getMethod());
            String path = request.getURI().getPath();
            int status = 200;
            JSONObject body;
            if (path.contains("/catalog/slp-images")) { status = slpStatus; body = slp; }
            else if (path.contains("/config/slps/")) { assertTrue(path.endsWith("/versions/7")); status = definitionStatus; body = definition; }
            else if (path.contains("/admin/jobs/")) {
                status = jobResponseStatus;
                body = new JSONObject().put("data", new JSONObject().put("attributes", new JSONObject()
                        .put("jobId", 91).put("state", "DONE").put("status", jobStatus)));
            } else { body = catalog; }
            BasicHttpResponse response = new BasicHttpResponse(HttpVersion.HTTP_1_1, status, "fixture");
            response.setEntity(new StringEntity(body.toString(), "UTF-8"));
            return response;
        });
    }

    @Test public void aDirectStorageUnitDoesNotInventOffsiteConfiguration() {
        AblestackNetBackupClient.CopyInspection result = inspect();
        assertEquals(Boolean.FALSE, result.offsiteConfigured);
        assertEquals("PRIMARY", result.copies.get(1).role);
        assertEquals("COMPLETED", result.copies.get(1).state);
        assertEquals(1, requests.size());
    }

    @Test public void aBackupOnlySlpIsNotAnOffsiteConfiguration() {
        enableSlp(false);
        slpAttributes().getJSONArray("copies").remove(1);
        definitionAttributes().getJSONArray("operationList").remove(1);
        assertEquals(Boolean.FALSE, inspect().offsiteConfigured);
    }

    @Test public void netBackup105ReportsConfiguredDuplicationBeforeItsCopyRecordExists() {
        // 10.5 build 0067 returned only this primary record while the original SLP
        // already defined a DUPLICATE operation. Empty residence and epoch dates are native values.
        enableSlp(false);
        catalogAttributes().put("slpCompleted", 1);
        slpAttributes().put("slpImageState", "NOT_STARTED");
        slpAttributes().getJSONArray("copies").remove(1);
        slpAttributes().getJSONArray("copies").getJSONObject(0).put("copyState", "JOBCOMPLETE")
                .put("residence", "").put("expireLCTime", "1970-01-01T00:00:00.000Z")
                .put("jobId", 692).put("retryCount", 0).put("lastRetryTime", "1970-01-01T00:00:00.000Z");
        definitionAttributes().getJSONArray("operationList").getJSONObject(1).put("operationType", "DUPLICATE");

        AblestackNetBackupClient.CopyInspection result = inspect();
        assertNull(result.error);
        assertEquals(Boolean.TRUE, result.offsiteConfigured);
        assertEquals(2, result.copies.size());
        assertEquals("COMPLETED", result.copies.get(1).state);
        assertEquals("stu-1", result.copies.get(1).storage);
        assertEquals("692", result.copies.get(1).jobId);
        assertNull(result.copies.get(1).plannedExpiration);
        assertNull(result.copies.get(1).lastRetryAt);
        assertEquals("OFFSITE", result.copies.get(2).role);
        assertEquals("PENDING", result.copies.get(2).state);
        assertEquals("stu-2", result.copies.get(2).storage);
        assertTrue(result.copies.get(2).expected);
        assertFalse(result.copies.get(2).available);
        assertNull(result.copies.get(2).expiration);
        assertNull(result.copies.get(2).jobId);
    }

    @Test public void missingLaterDuplicationIsIncludedEvenWhenAnotherOffsiteRecordExists() {
        enableSlp(false);
        definitionAttributes().getJSONArray("operationList").put(operation(3, "DUPLICATION"));
        AblestackNetBackupClient.CopyInspection result = inspect();
        assertEquals(Boolean.TRUE, result.offsiteConfigured);
        assertEquals(3, result.copies.size());
        assertEquals("PENDING", result.copies.get(3).state);
        assertFalse(result.copies.get(3).available);
    }

    @Test public void imageSpecificPauseAppliesToDuplicationMissingFromNativeInventory() {
        enableSlp(false);
        slpAttributes().getJSONArray("copies").remove(1);
        slpAttributes().put("isStorageLifecycleInactive", true);
        AblestackNetBackupClient.CopyInspection result = inspect();
        assertEquals(Boolean.TRUE, result.offsiteConfigured);
        assertEquals("PAUSED", result.copies.get(2).state);
        assertEquals("COMPLETED", result.copies.get(1).state);
    }

    @Test public void anUnreadableOriginalDefinitionDoesNotConfirmBackupOnlyConfiguration() {
        enableSlp(false);
        slpAttributes().getJSONArray("copies").remove(1);
        definitionStatus = 403;
        AblestackNetBackupClient.CopyInspection result = inspect();
        assertNull(result.offsiteConfigured);
        assertTrue(result.error.contains("403"));
        assertTrue(result.copies.get(1).available);
    }

    @Test public void aDifferentOrDuplicateOriginalDefinitionIsNotMerged() {
        enableSlp(false);
        definitionAttributes().put("versionNumber", 8);
        assertNull(inspect().offsiteConfigured);
        definitionAttributes().put("versionNumber", 7);
        definitionAttributes().getJSONArray("operationList").put(operation(2, "DUPLICATION"));
        assertNull(inspect().offsiteConfigured);
    }

    @Test public void aPlannedDuplicationIsPendingAndDoesNotProveACatalogCopyExists() {
        enableSlp(false);
        AblestackNetBackupClient.CopyInspection result = inspect();
        assertEquals(Boolean.TRUE, result.offsiteConfigured);
        assertTrue(result.copies.get(1).available);
        assertFalse(result.copies.get(2).available);
        assertNull(result.copies.get(2).expiration);
        assertEquals(future.toString(), result.copies.get(2).plannedExpiration);
        assertEquals("PENDING", result.copies.get(2).state);
    }

    @Test public void aCanceledSlpMarkedCompleteCannotInventASuccessfulOffsiteCopy() {
        enableSlp(true);
        slpAttributes().getJSONArray("copies").getJSONObject(1).put("copyState", "CANCELLED");
        assertEquals("CANCELED", inspect().copies.get(2).state);
        assertFalse(inspect().copies.get(2).available);
    }

    @Test public void anActualRecreatedCatalogCopyIsUsableEvenAfterTheOldSlpWasCanceled() {
        enableSlp(true);
        slpAttributes().getJSONArray("copies").getJSONObject(1).put("copyState", "CANCELLED");
        addOffsite();
        assertEquals("COMPLETED", inspect().copies.get(2).state);
        assertTrue(inspect().copies.get(2).available);
    }

    @Test public void aFailedDuplicationJobWithAnIncompleteSlpRemainsANativeRetry() {
        enableSlp(false);
        slpAttributes().getJSONArray("copies").getJSONObject(1).put("jobId", 91).put("retryCount", 3);
        AblestackNetBackupClient.CopyInspection result = inspect();
        assertEquals("RETRYING", result.copies.get(2).state);
        assertEquals(Integer.valueOf(84), result.copies.get(2).jobStatus);
        assertEquals(3, result.copies.get(2).retryCount);
    }

    @Test public void anInactiveSlpIsPausedWithoutBecomingAFailedPrimaryBackup() {
        enableSlp(false);
        slpAttributes().put("isStorageLifecycleInactive", true);
        AblestackNetBackupClient.CopyInspection result = inspect();
        assertEquals("PAUSED", result.copies.get(2).state);
        assertTrue(result.copies.get(1).available);
    }

    @Test public void disablingTheOriginalSlpPausesAnExistingPendingCopyRecord() {
        enableSlp(false);
        definitionAttributes().put("active", false);
        AblestackNetBackupClient.CopyInspection result = inspect();
        assertEquals("PAUSED", result.copies.get(2).state);
        assertTrue(result.copies.get(1).available);
    }

    @Test public void suspendingOneSlpOperationPausesOnlyThatPendingCopy() {
        enableSlp(false);
        definitionAttributes().getJSONArray("operationList").getJSONObject(1).put("flagValues", new JSONArray().put("inactive"));
        AblestackNetBackupClient.CopyInspection result = inspect();
        assertEquals("PAUSED", result.copies.get(2).state);
        assertEquals("COMPLETED", result.copies.get(1).state);
    }

    @Test public void aFailedJobCompleteCopyCannotBecomeAvailableJustBecauseItIsInTheCatalog() {
        enableSlp(false);
        addOffsite();
        slpAttributes().getJSONArray("copies").getJSONObject(1).put("copyState", "JOBCOMPLETE").put("jobId", 91);
        AblestackNetBackupClient.CopyInspection result = inspect();
        assertEquals("RETRYING", result.copies.get(2).state);
        assertFalse(result.copies.get(2).available);
        assertEquals(Integer.valueOf(84), result.copies.get(2).jobStatus);
        assertTrue(result.copies.get(1).available);
    }

    @Test public void aSuccessfulJobCompleteCopyIsAvailableWhileSlpAccountingIsStillPending() {
        enableSlp(false);
        addOffsite();
        jobStatus = 0;
        slpAttributes().getJSONArray("copies").getJSONObject(1).put("copyState", "JOBCOMPLETE").put("jobId", 91);
        AblestackNetBackupClient.CopyInspection result = inspect();
        assertEquals("COMPLETED", result.copies.get(2).state);
        assertTrue(result.copies.get(2).available);
        assertEquals(Integer.valueOf(0), result.copies.get(2).jobStatus);
    }

    @Test public void aJobCompleteCopyWithAPurgedJobRemainsUnconfirmedUntilSlpCompletion() {
        enableSlp(false);
        addOffsite();
        jobResponseStatus = 404;
        slpAttributes().getJSONArray("copies").getJSONObject(1).put("copyState", "JOBCOMPLETE").put("jobId", 91);
        AblestackNetBackupClient.CopyInspection result = inspect();
        assertEquals("UNKNOWN", result.copies.get(2).state);
        assertFalse(result.copies.get(2).available);
        assertTrue(result.copies.get(1).available);
    }

    @Test public void completedCopiesRemainUsableAfterTheirSlpIsPausedOrCanceled() {
        enableSlp(true);
        addOffsite();
        definitionAttributes().put("active", false);
        slpAttributes().put("isStorageLifecycleInactive", true);
        for (Object value : slpAttributes().getJSONArray("copies")) {
            ((JSONObject) value).put("copyState", "CANCELLED");
        }
        AblestackNetBackupClient.CopyInspection result = inspect();
        assertTrue(result.copies.get(1).available);
        assertTrue(result.copies.get(2).available);
        assertEquals("COMPLETED", result.copies.get(1).state);
        assertEquals("COMPLETED", result.copies.get(2).state);
    }

    @Test public void promotedDefaultCopyTwoIsStillOffsiteRatherThanTheOriginalPrimary() {
        enableSlp(true);
        addOffsite();
        catalogAttributes().put("primaryCopy", 2).put("numCopies", 1).put("fragments", new JSONArray().put(fragment(2)));
        AblestackNetBackupClient.CopyInspection result = inspect();
        assertEquals("PRIMARY", result.copies.get(1).role);
        assertFalse(result.copies.get(1).available);
        assertEquals("UNAVAILABLE", result.copies.get(1).state);
        assertEquals("OFFSITE", result.copies.get(2).role);
        assertTrue(result.copies.get(2).available);
    }

    @Test public void aPurgedPrimaryCopyIsUnavailableWhileItsOffsiteCopyRemainsUsable() {
        enableSlp(true);
        addOffsite();
        catalogAttributes().put("primaryCopy", 2).put("numCopies", 1).put("fragments", new JSONArray().put(fragment(2)));
        slpAttributes().getJSONArray("copies").remove(0);
        AblestackNetBackupClient.CopyInspection result = inspect();
        assertEquals("UNAVAILABLE", result.copies.get(1).state);
        assertNull(result.copies.get(1).nativeState);
        assertFalse(result.copies.get(1).available);
        assertEquals("COMPLETED", result.copies.get(2).state);
        assertTrue(result.copies.get(2).available);
    }

    @Test public void aManualAdditionalCopyDoesNotReplaceTheCanceledSlpOutcome() {
        enableSlp(true);
        catalogAttributes().put("numCopies", 2).getJSONArray("fragments").put(fragment(3));
        slpAttributes().getJSONArray("copies").getJSONObject(1).put("copyState", "CANCELLED");
        // 10.5 reports a manually created copy as BACKUP / NOT_MANAGED.
        slpAttributes().getJSONArray("copies").put(copy(3, "BACKUP", "NOT_MANAGED").put("residence", ""));
        AblestackNetBackupClient.CopyInspection result = inspect();
        assertEquals(Boolean.TRUE, result.offsiteConfigured);
        assertEquals("CANCELED", result.copies.get(2).state);
        assertFalse(result.copies.get(2).available);
        assertEquals("ADDITIONAL", result.copies.get(3).role);
        assertEquals("COMPLETED", result.copies.get(3).state);
        assertTrue(result.copies.get(3).available);
        assertFalse(result.copies.get(3).expected);
    }

    @Test public void anUnmanagedDuplicateDoesNotInventOffsiteForABackupOnlySlp() {
        enableSlp(true);
        definitionAttributes().getJSONArray("operationList").remove(1);
        slpAttributes().getJSONArray("copies").remove(1);
        catalogAttributes().put("numCopies", 2).getJSONArray("fragments").put(fragment(3));
        slpAttributes().getJSONArray("copies").put(copy(3, "DUPLICATE", "NOT_MANAGED"));
        AblestackNetBackupClient.CopyInspection result = inspect();
        assertEquals(Boolean.FALSE, result.offsiteConfigured);
        assertEquals("ADDITIONAL", result.copies.get(3).role);
        assertFalse(result.copies.get(3).expected);
        assertTrue(result.copies.get(3).available);
    }

    @Test public void expiredSlpBookkeepingUsesTheImagesOriginalVersionRatherThanTheLatestDefinition() {
        enableSlp(true);
        addOffsite();
        slp.put("data", new JSONArray());
        assertEquals("COMPLETED", inspect().copies.get(2).state);
        assertTrue(requests.stream().anyMatch(request -> request.getURI().getPath().endsWith("/versions/7")));
    }

    @Test public void aCopyQueryPermissionFailureIsUnconfirmedAndDoesNotHideTheCatalogPrimary() {
        enableSlp(false); slpStatus = 403;
        AblestackNetBackupClient.CopyInspection result = inspect();
        assertNull(result.offsiteConfigured);
        assertTrue(result.error.contains("403"));
        assertTrue(result.copies.get(1).available);
    }

    @Test public void foreignOrPaginatedSlpRecordsCannotBeReportedAsConfirmedOffsiteOutcomes() {
        enableSlp(false);
        slpAttributes().put("clientName", "another-host");
        assertNull(inspect().offsiteConfigured);
        slpAttributes().put("clientName", "host");
        slp.put("links", new JSONObject().put("next", "/more"));
        assertNull(inspect().offsiteConfigured);
    }

    private AblestackNetBackupClient.CopyInspection inspect() {
        ThirdPartyBackupManifest.Artifact artifact = new ThirdPartyBackupManifest.Artifact();
        artifact.externalId = "host_123"; artifact.sourceHost = "host"; artifact.backupUuid = "logical-backup";
        return client.inspectImageCopies(artifact, false, "host-policy");
    }
    private void enableSlp(boolean complete) { catalogAttributes().put("slpName", "primary-offsite").put("slpVersion", 7).put("slpCompleted", complete ? 3 : 2); }
    private JSONObject catalogAttributes() { return catalog.getJSONObject("data").getJSONObject("attributes"); }
    private JSONObject slpAttributes() { return slp.getJSONArray("data").getJSONObject(0).getJSONObject("attributes"); }
    private JSONObject definitionAttributes() { return definition.getJSONObject("data").getJSONObject("attributes"); }
    private void addOffsite() { catalogAttributes().put("numCopies", 2).getJSONArray("fragments").put(fragment(2)); }
    private JSONObject fragment(int number) {
        return new JSONObject().put("copyNumber", number).put("fragmentNumber", 1).put("expiration", future.toString())
                .put("mediaDesc", "1;AdvancedDisk;primary;pool-" + number + ";/data;0").put("copyDate", Instant.now().minusSeconds(60).toString());
    }
    private JSONObject copy(int number, String type, String state) {
        return new JSONObject().put("backupId", "host_123").put("copyNumber", number).put("copyType", type)
                .put("copyState", state).put("residence", "stu-" + number).put("expireLCTime", future.toString());
    }
    private JSONObject operation(int number, String type) {
        return new JSONObject().put("operationIndex", number).put("operationType", type)
                .put("storage", new JSONObject().put("name", "stu-" + number));
    }
}
