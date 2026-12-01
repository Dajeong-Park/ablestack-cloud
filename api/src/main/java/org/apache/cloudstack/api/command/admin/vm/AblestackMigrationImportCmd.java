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
package org.apache.cloudstack.api.command.admin.vm;

import org.apache.cloudstack.api.ApiErrorCode;
import org.apache.cloudstack.api.Parameter;
import org.apache.cloudstack.api.ServerApiException;
import org.apache.commons.lang3.StringUtils;

public abstract class AblestackMigrationImportCmd extends ImportVmCmd {
    public static final String GUEST_PRESERVE = "preserve";
    public static final String GUEST_REGISTER_ONLY = "registeronly";

    @Parameter(name = "sourceguestusername", type = CommandType.STRING, description = "Source guest login for preserving the guest configuration")
    private String sourceGuestUsername;

    @Parameter(name = "sourceguestpassword", type = CommandType.STRING, description = "Source guest password for this migration invocation")
    private String sourceGuestPassword;

    public String getSourceGuestUsername() {
        return sourceGuestUsername;
    }

    public String getSourceGuestPassword() {
        return sourceGuestPassword;
    }

    public void validateSourceGuestCredentials() {
        if (sourceGuestUsername == null && sourceGuestPassword == null) {
            return;
        }
        if (StringUtils.isBlank(sourceGuestUsername) || StringUtils.isBlank(sourceGuestPassword)
                || sourceGuestUsername.indexOf(0) >= 0 || sourceGuestPassword.indexOf(0) >= 0
                || (sourceGuestPassword.startsWith("CSENC(") && sourceGuestPassword.endsWith(")"))) {
            throw new ServerApiException(ApiErrorCode.PARAM_ERROR, "Supply a valid source guest username and password together");
        }
    }
}
