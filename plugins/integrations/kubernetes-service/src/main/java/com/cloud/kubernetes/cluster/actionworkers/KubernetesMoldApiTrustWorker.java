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

package com.cloud.kubernetes.cluster.actionworkers;

import java.io.File;
import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.cloud.kubernetes.cluster.KubernetesCluster;
import com.cloud.kubernetes.cluster.KubernetesClusterDetailsVO;
import com.cloud.kubernetes.cluster.KubernetesClusterManagerImpl;
import com.cloud.kubernetes.cluster.KubernetesMoldApiTrust;
import com.cloud.utils.Pair;
import com.cloud.utils.exception.CloudRuntimeException;
import com.cloud.utils.ssh.SshHelper;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.apache.cloudstack.api.command.user.kubernetes.cluster.ReconcileKubernetesClusterApiTrustCmd;
import org.apache.cloudstack.api.response.KubernetesClusterApiTrustResponse;

public class KubernetesMoldApiTrustWorker extends KubernetesClusterActionWorker {
    private static final String SCRIPT = "mold-api-trust.py";
    private static final Gson GSON = new Gson();
    private static final Pattern RESULT = Pattern.compile("(?m)^MOLD_API_TRUST_RESULT (\\{[^\\r\\n]+})$");
    private static final Pattern ERROR = Pattern.compile("(?m)^MOLD_API_TRUST_ERROR ([A-Za-z0-9 /.:_-]{1,160})$");

    public KubernetesMoldApiTrustWorker(KubernetesCluster cluster, KubernetesClusterManagerImpl manager) {
        super(cluster, manager);
    }

    public KubernetesClusterApiTrustResponse reconcile(ReconcileKubernetesClusterApiTrustCmd cmd) {
        final long id = kubernetesCluster.getId();
        final boolean override = cmd.getApiUrl() != null || cmd.getCaBundle() != null;
        if ((cmd.isStatusOnly() && (override || cmd.isUseDefaults())) || (cmd.isUseDefaults() && override)) {
            throw new CloudRuntimeException("Use either statusonly, usedefaults, or an API endpoint and CA override");
        }
        if (cmd.isStatusOnly()) {
            KubernetesClusterDetailsVO detail = kubernetesClusterDetailsDao.findDetail(id, KubernetesMoldApiTrust.RESULT);
            if (detail != null) {
                return GSON.fromJson(detail.getValue(), KubernetesClusterApiTrustResponse.class);
            }
            KubernetesClusterApiTrustResponse response = new KubernetesClusterApiTrustResponse();
            response.setStatus("Unknown");
            return response;
        }
        if (kubernetesCluster.getClusterType() != KubernetesCluster.ClusterType.CloudManaged
                || kubernetesCluster.getState() != KubernetesCluster.State.Running) {
            throw new CloudRuntimeException("Mold API trust reconciliation requires a Running CloudManaged Kubernetes cluster");
        }
        Pair<String, Integer> address = getKubernetesClusterServerIpSshPort(null);
        if (address == null || address.first() == null) {
            throw new CloudRuntimeException("Mold API trust reconciliation requires an accessible control node");
        }
        final KubernetesMoldApiTrust trust;
        try {
            trust = override ? KubernetesMoldApiTrust.requested(cmd.getApiUrl(), cmd.getCaBundle())
                    : KubernetesMoldApiTrust.effective(cmd.isUseDefaults() ? null
                            : kubernetesClusterDetailsDao.findDetail(id, KubernetesMoldApiTrust.OVERRIDE));
        } catch (IOException error) {
            throw new CloudRuntimeException("Unable to read the configured Mold Root CA");
        }
        KubernetesClusterApiTrustResponse pending = new KubernetesClusterApiTrustResponse();
        pending.setStatus("Applying");
        record(id, pending);
        try {
            String result = apply(address, trust);
            JsonObject details = JsonParser.parseString(result).getAsJsonObject();
            details.addProperty("status", "Applied");
            KubernetesClusterApiTrustResponse applied = GSON.fromJson(details, KubernetesClusterApiTrustResponse.class);
            if (override) {
                kubernetesClusterDetailsDao.addDetail(id, KubernetesMoldApiTrust.OVERRIDE, trust.toJson(), false);
            } else if (cmd.isUseDefaults()) {
                kubernetesClusterDetailsDao.removeDetail(id, KubernetesMoldApiTrust.OVERRIDE);
            }
            record(id, applied);
            return applied;
        } catch (Exception error) {
            KubernetesClusterApiTrustResponse failed = new KubernetesClusterApiTrustResponse();
            failed.setStatus("Failed");
            String diagnostic = error instanceof CloudRuntimeException ? error.getMessage()
                    : "Mold API trust reconciliation did not complete. Check control-node connectivity and retry.";
            failed.setDiagnostic(diagnostic);
            record(id, failed);
            throw new CloudRuntimeException(diagnostic);
        }
    }

    private String apply(Pair<String, Integer> address, KubernetesMoldApiTrust trust) throws Exception {
        File script = retrieveScriptFile(SCRIPT);
        try {
            copyScriptFile(address.first(), address.second(), script, SCRIPT);
        } finally {
            if (script != null) {
                script.delete();
            }
        }
        String command = String.format("sudo python3 %s%s reconcile '%s' '%s' %b", scriptPath, SCRIPT,
                trust.encodedEndpoint(), trust.bundle(), kubernetesCluster.isCsiEnabled());
        Pair<Boolean, String> response = SshHelper.sshExecute(address.first(), address.second(), getControlNodeLoginUser(),
                getManagementServerSshPublicKeyFile(), null, command, 10000, 10000, 720000);
        String output = response.second() == null ? "" : response.second();
        Matcher result = RESULT.matcher(output);
        if (Boolean.TRUE.equals(response.first()) && result.find()) {
            return result.group(1);
        }
        Matcher error = ERROR.matcher(output);
        throw new CloudRuntimeException(error.find() ? error.group(1)
                : "Mold API trust reconciliation did not complete. Check managed add-on rollouts and retry.");
    }

    private void record(long id, KubernetesClusterApiTrustResponse response) {
        kubernetesClusterDetailsDao.addDetail(id, KubernetesMoldApiTrust.RESULT, GSON.toJson(response), false);
    }
}
