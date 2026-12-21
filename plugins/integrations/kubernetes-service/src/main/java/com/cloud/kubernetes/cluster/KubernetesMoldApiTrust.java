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
package com.cloud.kubernetes.cluster;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;

import com.cloud.utils.exception.CloudRuntimeException;
import com.google.gson.Gson;
import org.apache.cloudstack.config.ApiServiceConfiguration;
import org.apache.cloudstack.utils.security.MoldRootCaCertIssuer;
import org.apache.commons.lang3.StringUtils;

public final class KubernetesMoldApiTrust {
    public static final int MAX_ENDPOINT_LENGTH = 1024;
    public static final int MAX_ENCODED_BUNDLE_LENGTH = 8704;
    public static final String OVERRIDE = "mold.api.trust.override";
    public static final String RESULT = "mold.api.trust.result";
    private static final Gson GSON = new Gson();

    private final String endpoint;
    private final String bundle;

    private KubernetesMoldApiTrust(String endpoint, String bundle) {
        this.endpoint = validateEndpoint(endpoint);
        this.bundle = StringUtils.defaultString(bundle);
        try {
            if (this.bundle.length() > MAX_ENCODED_BUNDLE_LENGTH || Base64.getDecoder().decode(this.bundle).length > 6528) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException error) {
            throw new CloudRuntimeException("Mold API CA bundle must be a base64-encoded PEM of at most 6528 bytes");
        }
        if (!isHttps() && !this.bundle.isEmpty()) {
            throw new CloudRuntimeException("A Mold CA bundle requires an HTTPS endpoint");
        }
    }

    public static KubernetesMoldApiTrust requested(String endpoint, String bundle) {
        return new KubernetesMoldApiTrust(StringUtils.defaultIfBlank(endpoint, ApiServiceConfiguration.getApiServletPathValue()), bundle);
    }

    public static KubernetesMoldApiTrust effective(KubernetesClusterDetailsVO saved) throws IOException {
        if (saved != null) {
            KubernetesMoldApiTrust decoded = GSON.fromJson(saved.getValue(), KubernetesMoldApiTrust.class);
            return new KubernetesMoldApiTrust(decoded.endpoint, decoded.bundle);
        }
        String url = validateEndpoint(ApiServiceConfiguration.getApiServletPathValue());
        Path path = MoldRootCaCertIssuer.getRootCaCertificatePath();
        String ca = URI.create(url).getScheme().equalsIgnoreCase("https") && Files.isRegularFile(path)
                ? Base64.getEncoder().encodeToString(Files.readAllBytes(path)) : "";
        return new KubernetesMoldApiTrust(url, ca);
    }

    private static String validateEndpoint(String value) {
        try {
            String url = StringUtils.trimToEmpty(value);
            URI uri = URI.create(url);
            if (url.length() > MAX_ENDPOINT_LENGTH || !url.equals(uri.toASCIIString()) || uri.getHost() == null
                    || uri.getUserInfo() != null || uri.getRawFragment() != null || uri.getRawQuery() != null
                    || !("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))
                    || uri.getRawPath() == null || !uri.getRawPath().matches("/[a-zA-Z0-9_/-]*api")
                    || !(uri.getRawPath().equals("/api") || uri.getRawPath().endsWith("/api"))
                    || uri.getPort() > 65535 || uri.getPort() == 0) {
                throw new IllegalArgumentException();
            }
            return url;
        } catch (IllegalArgumentException ex) {
            throw new CloudRuntimeException("Invalid Mold HTTP/HTTPS API endpoint");
        }
    }

    public boolean isHttps() {
        return "https".equals(URI.create(endpoint).getScheme());
    }

    public String endpoint() {
        return endpoint;
    }

    public String encodedEndpoint() {
        return Base64.getEncoder().encodeToString(endpoint.getBytes(StandardCharsets.US_ASCII));
    }

    public String bundle() {
        return bundle;
    }

    public String toJson() {
        return GSON.toJson(this);
    }
}
