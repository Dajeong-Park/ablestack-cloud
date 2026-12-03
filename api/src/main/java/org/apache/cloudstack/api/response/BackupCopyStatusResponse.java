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
package org.apache.cloudstack.api.response;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import com.cloud.serializer.Param;
import com.google.gson.annotations.SerializedName;
import org.apache.cloudstack.backup.ThirdPartyBackupCopies;

/** A successful primary recovery point does not imply successful secondary duplication. */
public final class BackupCopyStatusResponse {
    @SerializedName("offsiteconfigured") @Param(description = "Whether secondary copies were configured; null when unconfirmed") public Boolean offsiteconfigured;
    @SerializedName("primarystate") @Param(description = "Availability and protection of the original primary copy chain") public String primarystate;
    @SerializedName("offsitestate") @Param(description = "NOT_CONFIGURED, PENDING, RUNNING, RETRYING, PAUSED, FAILED, CANCELED, COMPLETED, VERIFYING, PARTIAL, EXPIRED or UNKNOWN") public String offsitestate;
    @SerializedName("primaryreason") @Param(description = "Why the primary chain is unavailable or unconfirmed") public String primaryreason;
    @SerializedName("offsitereason") @Param(description = "Secondary copy failure, delay or query reason") public String offsitereason;
    @SerializedName("restoreavailable") @Param(description = "A complete copy chain was verified; restore submission rechecks live protection") public boolean restoreavailable;
    @SerializedName("verifieduntil") @Param(description = "Earliest verified expiration of the available copy chain") public String verifieduntil;
    @SerializedName("checkedat") @Param(description = "Last copy inspection time") public Date checkedat;
    @SerializedName("copy") @Param(description = "Owned and inherited image copy outcomes") public List<CopyInfo> copy = new ArrayList<>();

    public BackupCopyStatusResponse(ThirdPartyBackupCopies.State state) {
        offsiteconfigured = state.offsiteConfigured;
        primarystate = state.primaryState;
        offsitestate = state.offsiteState;
        primaryreason = state.primaryReason;
        offsitereason = state.offsiteReason;
        restoreavailable = state.restoreAvailable;
        verifieduntil = state.verifiedUntil;
        checkedat = state.checkedAt > 0 ? new Date(state.checkedAt) : null;
        for (ThirdPartyBackupCopies.Copy item : state.copies) { copy.add(new CopyInfo(item)); }
    }

    public static final class CopyInfo {
        @SerializedName("imageid") @Param(description = "Exact external backup image ID") public String imageid;
        @SerializedName("backupid") @Param(description = "Owning logical backup UUID") public String backupid;
        @SerializedName("owned") @Param(description = "Owned by the selected logical backup") public boolean owned;
        @SerializedName("metadata") @Param(description = "Metadata image") public boolean metadata;
        @SerializedName("number") @Param(description = "Native copy number") public int number;
        @SerializedName("role") @Param(description = "PRIMARY, OFFSITE or ADDITIONAL; independent of NetBackup's promoted default copy") public String role;
        @SerializedName("storage") @Param(description = "Storage Unit or observed destination") public String storage;
        @SerializedName("state") @Param(description = "Normalized copy outcome") public String state;
        @SerializedName("nativestate") @Param(description = "Native SLP copy state") public String nativestate;
        @SerializedName("expiration") @Param(description = "Observed catalog expiration, not a predicted copy") public String expiration;
        @SerializedName("plannedexpiration") @Param(description = "SLP's expected expiration; does not prove a copy exists") public String plannedexpiration;
        @SerializedName("copydate") @Param(description = "Observed copy generation time") public String copydate;
        @SerializedName("jobid") @Param(description = "Latest exact native operation Job ID") public String jobid;
        @SerializedName("jobstate") @Param(description = "Latest native Job state") public String jobstate;
        @SerializedName("jobstatus") @Param(description = "Native Job result code") public Integer jobstatus;
        @SerializedName("retrycount") @Param(description = "SLP retry count") public int retrycount;
        @SerializedName("lastretryat") @Param(description = "Last native retry time") public String lastretryat;
        @SerializedName("error") @Param(description = "Native operation or query failure") public String error;
        @SerializedName("expected") @Param(description = "Expected by the original SLP operation plan") public boolean expected;
        @SerializedName("available") @Param(description = "A usable future catalog copy is present") public boolean available;

        public CopyInfo(ThirdPartyBackupCopies.Copy item) {
            imageid = item.imageId; backupid = item.backupUuid; owned = item.owned; metadata = item.metadata;
            number = item.number; role = item.role; storage = item.storage; state = item.state; nativestate = item.nativeState;
            expiration = item.expiration; plannedexpiration = item.plannedExpiration; copydate = item.copyDate;
            jobid = item.jobId; jobstate = item.jobState; jobstatus = item.jobStatus;
            retrycount = item.retryCount; lastretryat = item.lastRetryAt; error = item.error;
            expected = item.expected; available = item.available;
        }
    }
}
