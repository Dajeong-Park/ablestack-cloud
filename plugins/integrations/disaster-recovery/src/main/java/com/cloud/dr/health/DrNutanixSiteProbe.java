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
package com.cloud.dr.health;

import java.util.Date;

import com.cloud.dr.DrConstants;
import com.cloud.dr.DrResolvedSiteCredential;
import com.cloud.dr.DrSiteCredentialVO;
import com.cloud.dr.DrSiteVO;
import com.cloud.dr.inventory.DrNutanixInventoryClient;
import com.cloud.dr.inventory.DrNutanixInventoryClient.PrismHttpException;
import com.google.gson.JsonObject;

final class DrNutanixSiteProbe implements DrSiteProbe {
    private final DrNutanixInventoryClient prism = new DrNutanixInventoryClient();

    @Override
    public boolean supports(DrSiteVO site, DrSiteCredentialVO credential) {
        return DrNutanixInventoryClient.supports(site) && credential != null
                && DrConstants.CREDENTIAL_TYPE_PRISM.equals(credential.getCredentialType());
    }

    @Override
    public DrSiteHealthCheckResult check(DrSiteVO site, DrResolvedSiteCredential credential) {
        long started = System.currentTimeMillis();
        Date checkedAt = new Date();
        try {
            JsonObject details = prism.checkCluster(site, credential);
            return new DrSiteHealthCheckResult(DrConstants.HEALTH_CONNECTED, DrConstants.HEALTH_REASON_PRISM_API_OK,
                    "Prism Central and AHV Prism Element credentials were validated", System.currentTimeMillis() - started,
                    checkedAt, true, details);
        } catch (PrismHttpException e) {
            String reason = e.getStatus() == 401 || e.getStatus() == 403 ? DrConstants.HEALTH_REASON_CREDENTIAL_INVALID
                    : DrConstants.HEALTH_REASON_ENDPOINT_HTTP_ERROR;
            return failed(reason, e.getMessage(), checkedAt, started);
        } catch (IllegalArgumentException | IllegalStateException e) {
            return failed(DrConstants.HEALTH_REASON_PRISM_CLUSTER_INVALID, e.getMessage(), checkedAt, started);
        }
    }

    private DrSiteHealthCheckResult failed(String reason, String message, Date checkedAt, long started) {
        return new DrSiteHealthCheckResult(DrConstants.HEALTH_DISCONNECTED, reason, message,
                System.currentTimeMillis() - started, checkedAt, false);
    }
}
