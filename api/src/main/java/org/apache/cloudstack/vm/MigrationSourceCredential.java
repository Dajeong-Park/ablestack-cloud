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

package org.apache.cloudstack.vm;

/** Server-side connection material. This class is never used as a response object. */
public final class MigrationSourceCredential {
    private final String id;
    private final long revision;
    private final String provider;
    private final String endpoint;
    private final String username;
    private final String password;
    private final String datacenter;
    private final int sshPort;
    private final String trustMode;
    private final String trust;
    private final String prismType;

    public MigrationSourceCredential(String id, long revision, String provider, String endpoint, String username,
            String password, String datacenter, int sshPort, String trustMode, String trust, String prismType) {
        this.id = id;
        this.revision = revision;
        this.provider = provider;
        this.endpoint = endpoint;
        this.username = username;
        this.password = password;
        this.datacenter = datacenter;
        this.sshPort = sshPort;
        this.trustMode = trustMode;
        this.trust = trust;
        this.prismType = prismType;
    }

    public String getId() { return id; }
    public long getRevision() { return revision; }
    public String getProvider() { return provider; }
    public String getEndpoint() { return endpoint; }
    public String getUsername() { return username; }
    public String getPassword() { return password; }
    public String getDatacenter() { return datacenter; }
    public int getSshPort() { return sshPort; }
    public String getTrustMode() { return trustMode; }
    public boolean isInsecure() { return "insecure".equals(trustMode); }
    public String getTrust() { return trust; }
    public String getPrismType() { return prismType; }
}
