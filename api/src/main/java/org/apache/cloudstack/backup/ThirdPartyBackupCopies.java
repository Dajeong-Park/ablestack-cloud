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
package org.apache.cloudstack.backup;

import java.util.ArrayList;
import java.util.List;

import com.cloud.utils.exception.CloudRuntimeException;
import com.google.gson.Gson;
import org.apache.commons.lang3.StringUtils;

/** Persisted copy outcomes are independent of successful source transfers and local cleanup. */
public final class ThirdPartyBackupCopies {
    public static final String DETAIL_KEY = "thirdparty.volume.copies";

    private ThirdPartyBackupCopies() { }

    public static final class State {
        public int version = 1;
        public String backupUuid;
        public String provider;
        public long checkedAt;
        public long nextCheckAt;
        public Boolean offsiteConfigured;
        public String primaryState = "UNKNOWN";
        public String offsiteState = "UNKNOWN";
        public String primaryReason;
        public String offsiteReason;
        public boolean restoreAvailable;
        public String restoreScope;
        public String verifiedUntil;
        public List<Copy> copies = new ArrayList<>();
    }

    public static final class Copy {
        public String imageId;
        public String backupUuid;
        public boolean owned;
        public boolean metadata;
        public int number;
        public String role;
        public String storage;
        public String scope;
        public String state;
        public String nativeState;
        public String expiration;
        public String plannedExpiration;
        public String copyDate;
        public String jobId;
        public String jobState;
        public Integer jobStatus;
        public int retryCount;
        public String lastRetryAt;
        public String error;
        public boolean expected;
        public boolean available;
    }

    public static State read(Backup backup) {
        String json = backup.getDetail(DETAIL_KEY);
        if (StringUtils.isBlank(json)) { return null; }
        State state = new Gson().fromJson(json, State.class);
        if (state == null || state.version != 1 || !backup.getUuid().equals(state.backupUuid)
                || !"ablestack-netbackup".equals(state.provider) || state.copies == null) {
            throw new CloudRuntimeException("Backup copy outcome ownership or format is unconfirmed");
        }
        return state;
    }
}
