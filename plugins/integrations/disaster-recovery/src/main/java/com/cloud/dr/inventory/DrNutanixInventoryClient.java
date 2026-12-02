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
package com.cloud.dr.inventory;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.cloud.dr.DrConstants;
import com.cloud.dr.DrResolvedSiteCredential;
import com.cloud.dr.DrSiteVO;
import com.cloud.dr.health.DrSiteProbeSupport;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.apache.commons.lang3.StringUtils;

public final class DrNutanixInventoryClient {
    private static final String PE = "/PrismGateway/services/rest/v2.0";
    private static final String VM_DETAILS = "?include_vm_disk_config=true&include_vm_nic_config=true";
    private static final int MAX_RESPONSE_BYTES = 16 * 1024 * 1024;

    public static boolean supports(DrSiteVO site) {
        return site != null && DrConstants.SITE_TYPE_NUTANIX_DIRECT.equalsIgnoreCase(site.getSiteType())
                && DrConstants.HYPERVISOR_TYPE_AHV.equalsIgnoreCase(site.getHypervisorType());
    }

    public static String endpoint(String value) {
        String address = StringUtils.trimToEmpty(value);
        URI uri = URI.create(address.contains("://") ? address : "https://" + address);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                || uri.getQuery() != null || uri.getFragment() != null
                || !StringUtils.equalsAny(StringUtils.defaultString(uri.getPath()), "", "/")
                || uri.getPort() == 0 || uri.getPort() > 65535) {
            throw new IllegalArgumentException("Prism requires an HTTPS host and optional port");
        }
        return "https://" + uri.getHost() + ":" + (uri.getPort() < 0 ? 9440 : uri.getPort());
    }

    public JsonObject checkCluster(DrSiteVO site, DrResolvedSiteCredential credential) {
        String element = endpoint(site.getEndpoint());
        String central = endpoint(credential.getCredential().getEndpoint());
        JsonObject cluster = request(element, PE + "/cluster", credential);
        String clusterId = uuid(value(cluster, "uuid"));
        boolean ahv = rows(cluster, "hypervisor_types").asList().stream()
                .allMatch(type -> "kKvm".equalsIgnoreCase(type.getAsString()) || "AHV".equalsIgnoreCase(type.getAsString()));
        if (!ahv || rows(cluster, "hypervisor_types").isEmpty()) {
            throw new IllegalStateException("Prism Element cluster is not AHV");
        }
        // The exact cluster lookup binds the configured PE to this PC without choosing a cluster by name or IP.
        JsonObject managed = request(central, "/api/nutanix/v3/clusters/" + clusterId, credential);
        if (!clusterId.equals(value(object(managed, "metadata"), "uuid"))) {
            throw new IllegalStateException("Prism Central and Element cluster identities differ");
        }
        JsonObject details = new JsonObject();
        details.addProperty("provider", DrConstants.PROVIDER_NUTANIX);
        details.addProperty("clusterUuid", clusterId);
        details.addProperty("aosVersion", value(cluster, "version"));
        details.addProperty("sourceApi", "pe-v3-snapshot-nfs");
        return details;
    }

    List<DrInventoryOption> workloads(DrSiteVO site, DrResolvedSiteCredential credential, String keyword) {
        JsonObject result = request(endpoint(site.getEndpoint()), PE + "/vms/", credential);
        JsonArray entries = rows(result, "entities");
        String total = value(object(result, "metadata"), "grand_total_entities");
        if (total != null && Long.parseLong(total) != entries.size()) {
            throw new IllegalStateException("Prism Element returned an incomplete VM inventory");
        }
        List<DrInventoryOption> workloads = new ArrayList<>();
        String filter = StringUtils.trimToEmpty(keyword).toLowerCase(Locale.ROOT);
        for (JsonElement entry : entries) {
            JsonObject vm = entry.getAsJsonObject();
            String id = uuid(value(vm, "uuid"));
            String name = StringUtils.defaultIfBlank(value(vm, "name"), id);
            if (!name.toLowerCase(Locale.ROOT).contains(filter) && !id.contains(filter)) {
                continue;
            }
            DrInventoryOption workload = option("SOURCE_WORKLOAD", id, name, "EXTERNAL_REF");
            workload.setExternalRef(id);
            workload.setHypervisorType(DrConstants.HYPERVISOR_TYPE_AHV);
            workload.setState(value(vm, "power_state"));
            hardware(vm).forEach(workload::putDetail);
            workloads.add(workload);
        }
        workloads.sort(Comparator.comparing(DrInventoryOption::getName, String.CASE_INSENSITIVE_ORDER));
        return workloads;
    }

    JsonObject workload(DrSiteVO site, DrResolvedSiteCredential credential, String reference) {
        String id = uuid(reference);
        JsonObject vm = request(endpoint(site.getEndpoint()), PE + "/vms/" + id + VM_DETAILS, credential);
        if (!id.equals(value(vm, "uuid"))) {
            throw new IllegalStateException("Prism Element returned a different VM identity");
        }
        return vm;
    }

    List<DrInventoryOption> disks(JsonObject vm) {
        List<DrInventoryOption> disks = new ArrayList<>();
        Set<String> positions = new HashSet<>();
        Set<String> identities = new HashSet<>();
        for (JsonElement entry : rows(vm, "vm_disk_info")) {
            JsonObject disk = entry.getAsJsonObject();
            if (Boolean.parseBoolean(value(disk, "is_cdrom"))) {
                continue;
            }
            JsonObject address = object(disk, "disk_address");
            String id = uuid(value(address, "vmdisk_uuid"));
            String bus = StringUtils.upperCase(value(address, "device_bus"), Locale.ROOT);
            int index = Integer.parseInt(value(address, "device_index"));
            long bytes = Long.parseLong(value(disk, "size"));
            if (!StringUtils.equalsAny(bus, "IDE", "SATA", "SCSI", "PCI") || index < 0 || bytes <= 0
                    || !positions.add(bus + ":" + index) || !identities.add(id)) {
                throw new IllegalStateException("Unsupported or ambiguous Prism Element disk inventory");
            }
            String label = StringUtils.defaultIfBlank(value(address, "disk_label"), bus + ":" + index);
            DrInventoryOption option = option("SOURCE_DISK", id, label, "NUTANIX_VDISK_UUID");
            option.putDetail("vmRef", value(vm, "uuid"));
            option.putDetail("diskRef", id);
            option.putDetail("deviceKey", uuid(value(address, "device_uuid")));
            option.putDetail("controllerType", bus);
            option.putDetail("unitNumber", Integer.toString(index));
            option.putDetail("sizeBytes", Long.toString(bytes));
            option.putDetail("storageContainerUuid", uuid(value(disk, "storage_container_uuid")));
            disks.add(option);
        }
        return disks;
    }

    List<DrInventoryOption> nics(JsonObject vm) {
        List<DrInventoryOption> nics = new ArrayList<>();
        for (JsonElement entry : rows(vm, "vm_nics")) {
            JsonObject nic = entry.getAsJsonObject();
            String id = uuid(value(nic, "nic_uuid"));
            String mac = value(nic, "mac_address");
            DrInventoryOption option = option("SOURCE_NIC", id, StringUtils.defaultIfBlank(mac, id), "NUTANIX_NIC_UUID");
            option.putDetail("nicRef", id);
            option.putDetail("vmRef", value(vm, "uuid"));
            option.putDetail("network", value(nic, "network_uuid"));
            option.putDetail("macAddress", mac);
            nics.add(option);
        }
        return nics;
    }

    public Map<String, String> hardware(DrSiteVO site, DrResolvedSiteCredential credential, String reference) {
        Map<String, String> values = hardware(workload(site, credential, reference));
        if (!values.containsKey("firmware") || !values.containsKey("secureBoot")) {
            throw new IllegalStateException("Prism Element did not report VM boot configuration");
        }
        return values;
    }

    Map<String, String> hardware(JsonObject vm) {
        String sockets = value(vm, "num_vcpus");
        String cores = value(vm, "num_cores_per_vcpu");
        String memory = value(vm, "memory_mb");
        if (StringUtils.isAnyBlank(sockets, cores, memory)) {
            return Map.of();
        }
        Map<String, String> values = new java.util.LinkedHashMap<>();
        values.put("cpuCount", Integer.toString(Math.multiplyExact(Integer.parseInt(sockets), Integer.parseInt(cores))));
        values.put("memoryMiB", memory);
        JsonObject boot = object(vm, "boot");
        JsonElement uefi = boot.get("uefi_boot");
        JsonElement secure = boot.get("secure_boot");
        if (uefi != null && uefi.isJsonPrimitive() && uefi.getAsJsonPrimitive().isBoolean()
                && secure != null && secure.isJsonPrimitive() && secure.getAsJsonPrimitive().isBoolean()) {
            values.put("firmware", uefi.getAsBoolean() ? "UEFI" : "BIOS");
            values.put("secureBoot", Boolean.toString(secure.getAsBoolean()));
        }
        return values;
    }

    private DrInventoryOption option(String type, String id, String name, String referenceType) {
        DrInventoryOption option = new DrInventoryOption();
        option.setType(type);
        option.setId(id);
        option.setValue(id);
        option.setExternalId(id);
        option.setName(name);
        option.setReferenceType(referenceType);
        option.setSelectable(true);
        return option;
    }

    private static JsonObject request(String endpoint, String path, DrResolvedSiteCredential credential) {
        HttpURLConnection connection = null;
        try {
            JsonElement secret = credential.getSecretPayload().get("password");
            String username = credential.getCredential().getPrincipal();
            if (StringUtils.isBlank(username) || secret == null || !secret.isJsonPrimitive()
                    || StringUtils.isBlank(secret.getAsString())) {
                throw new IllegalStateException("Prism username and password are required");
            }
            connection = DrSiteProbeSupport.openConnection(endpoint + path, "GET",
                    credential.getCredential().getTlsVerify(), 8000, 15000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("Authorization", DrSiteProbeSupport.basicAuth(username, secret.getAsString()));
            int response = connection.getResponseCode();
            if (response != HttpURLConnection.HTTP_OK) {
                throw new PrismHttpException(response);
            }
            try (InputStream stream = connection.getInputStream()) {
                byte[] bytes = stream.readNBytes(MAX_RESPONSE_BYTES + 1);
                if (bytes.length > MAX_RESPONSE_BYTES) {
                    throw new IOException("Prism inventory response exceeds maximum size");
                }
                return JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
            }
        } catch (PrismHttpException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Prism API request failed (" + e.getClass().getSimpleName() + ")");
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static JsonObject object(JsonObject parent, String key) {
        JsonElement child = parent.get(key);
        return child != null && child.isJsonObject() ? child.getAsJsonObject() : new JsonObject();
    }

    private static JsonArray rows(JsonObject parent, String key) {
        JsonElement child = parent.get(key);
        return child != null && child.isJsonArray() ? child.getAsJsonArray() : new JsonArray();
    }

    private static String value(JsonObject parent, String key) {
        JsonElement child = parent.get(key);
        return child != null && child.isJsonPrimitive() ? child.getAsString() : null;
    }

    private static String uuid(String value) {
        UUID id = UUID.fromString(StringUtils.defaultString(value));
        if (!id.toString().equalsIgnoreCase(value)) {
            throw new IllegalArgumentException("Invalid Prism UUID");
        }
        return id.toString();
    }

    public static final class PrismHttpException extends RuntimeException {
        private final int status;

        PrismHttpException(int status) {
            super("Prism API returned HTTP " + status);
            this.status = status;
        }

        public int getStatus() {
            return status;
        }
    }
}
