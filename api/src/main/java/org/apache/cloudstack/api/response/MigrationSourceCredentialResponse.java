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

import java.util.Date;

import com.google.gson.annotations.SerializedName;
import org.apache.cloudstack.api.BaseResponse;

public class MigrationSourceCredentialResponse extends BaseResponse {
    @SerializedName("id")
    private String id;

    @SerializedName("name")
    private String name;

    @SerializedName("provider")
    private String provider;

    @SerializedName("endpoint")
    private String endpoint;

    @SerializedName("username")
    private String username;

    @SerializedName("datacenter")
    private String datacenter;

    @SerializedName("sshport")
    private Integer sshPort;

    @SerializedName("prismtype")
    private String prismType;

    @SerializedName("trustmode")
    private String trustMode;

    @SerializedName("active")
    private Boolean active;

    @SerializedName("revision")
    private Long revision;

    @SerializedName("checkstatus")
    private String checkStatus;

    @SerializedName("checked")
    private Date checked;

    public void setId(String value) { id = value; }
    public void setName(String value) { name = value; }
    public void setProvider(String value) { provider = value; }
    public void setEndpoint(String value) { endpoint = value; }
    public void setUsername(String value) { username = value; }
    public void setDatacenter(String value) { datacenter = value; }
    public void setSshPort(Integer value) { sshPort = value; }
    public void setPrismType(String value) { prismType = value; }
    public void setTrustMode(String value) { trustMode = value; }
    public void setActive(Boolean value) { active = value; }
    public void setRevision(Long value) { revision = value; }
    public void setCheckStatus(String value) { checkStatus = value; }
    public void setChecked(Date value) { checked = value; }
}
