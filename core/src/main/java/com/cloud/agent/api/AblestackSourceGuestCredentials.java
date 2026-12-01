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
package com.cloud.agent.api;

import java.util.HashMap;
import java.util.Map;

public final class AblestackSourceGuestCredentials {
    private final String username;
    private final String password;
    private final String os;
    private final String host;
    private final String hostKeySha256;

    public AblestackSourceGuestCredentials(String username, String password, String os, String host, String hostKeySha256) {
        this.username = username;
        this.password = password;
        this.os = os;
        this.host = host;
        this.hostKeySha256 = hostKeySha256;
    }

    public Map<String, String> toEnvironment(String prefix) {
        Map<String, String> environment = new HashMap<>();
        environment.put(prefix + "_SOURCE_GUEST_USER", username);
        environment.put(prefix + "_SOURCE_GUEST_PASSWORD", password);
        if (os != null && host != null) {
            environment.put(prefix + "_SOURCE_GUEST_OS", os);
            environment.put(prefix + "_SOURCE_GUEST_HOST", host);
        }
        if (hostKeySha256 != null) {
            environment.put(prefix + "_SOURCE_GUEST_HOSTKEY_SHA256", hostKeySha256);
        }
        return environment;
    }
}
