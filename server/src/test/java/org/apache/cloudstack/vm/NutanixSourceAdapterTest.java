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

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;

public class NutanixSourceAdapterTest {
    private HttpServer prism;

    @Before
    public void startPrism() throws IOException {
        prism = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        prism.createContext("/", exchange -> respond(exchange, 200, "{\"entities\":[]}"));
        prism.start();
    }

    @After
    public void stopPrism() {
        if (prism != null) {
            prism.stop(0);
        }
    }

    @Test
    public void readsOnlyAddressesOnEachStatusNicInV3() {
        prism.createContext("/api/nutanix/v3/vms/list", exchange -> respond(exchange, 200,
                "{\"entities\":[{\"status\":{\"name\":\"vm\",\"resources\":{\"nic_list\":["
                        + "{\"uuid\":\"nic-a\",\"ip_endpoint_list\":[{\"ip\":\" 192.0.2.4 \","
                        + "\"gateway_address_list\":[\"192.0.2.1\"]},{\"ip\":\"2001:DB8::10\"},"
                        + "{\"ip\":\"192.0.2.4\"},{\"ip\":\"example.invalid\"},null]},"
                        + "{\"uuid\":\"nic-b\",\"ip_endpoint_list\":[]},"
                        + "{\"uuid\":\"nic-c\",\"ip_endpoint_list\":[{\"ip\":\"192.0.2.6\"}]}]}}}]}"));
        List<UnmanagedInstanceTO.Nic> nics = listNics("v3");
        assertEquals(3, nics.size());
        assertEquals("nic-a", nics.get(0).getNicId());
        assertEquals(Arrays.asList("192.0.2.4", "2001:db8::10"), nics.get(0).getIpAddress());
        assertEquals(Collections.emptyList(), nics.get(1).getIpAddress());
        assertEquals(Collections.singletonList("192.0.2.6"), nics.get(2).getIpAddress());
    }

    @Test
    public void readsV4LearnedAddressesAndBackingMac() {
        prism.createContext("/api/vmm/v4.0/ahv/config/vms", exchange -> respond(exchange, 200,
                "{\"data\":[{\"name\":\"vm\",\"nics\":[{\"extId\":\"nic-v4\","
                        + "\"backingInfo\":{\"macAddress\":\"02:00:00:00:00:01\"},\"networkInfo\":{"
                        + "\"ipv4Info\":{\"learnedIpAddresses\":[{\"value\":\"192.0.2.4\",\"prefixLength\":32}]},"
                        + "\"ipv6Info\":{\"learnedIpv6Addresses\":[{\"value\":\"2001:db8::10\"}]}}}]}]}"));
        UnmanagedInstanceTO.Nic nic = listNics("v4").get(0);
        assertEquals("nic-v4", nic.getNicId());
        assertEquals("02:00:00:00:00:01", nic.getMacAddress());
        assertEquals(Arrays.asList("192.0.2.4", "2001:db8::10"), nic.getIpAddress());
    }

    @Test
    public void requestsV2NicConfigurationAndReadsTheAddressListAndPrimaryAddress() {
        prism.createContext("/PrismGateway/services/rest/v2.0/vms/", exchange -> {
            if (!"include_vm_nic_config=true".equals(exchange.getRequestURI().getQuery())) {
                respond(exchange, 400, "{}");
                return;
            }
            respond(exchange, 200, "{\"entities\":[{\"name\":\"vm\",\"vm_nics\":["
                    + "{\"nic_uuid\":\"nic-v2\",\"ip_addresses\":[\"192.0.2.4\",\"2001:db8::10\"],"
                    + "\"ip_address\":\"192.0.2.4\"},{\"nic_uuid\":\"other\",\"ip_address\":\"192.0.2.6\"}]}]}");
        });
        List<UnmanagedInstanceTO.Nic> nics = listNics("v2");
        assertEquals("nic-v2", nics.get(0).getNicId());
        assertEquals(Arrays.asList("192.0.2.4", "2001:db8::10"), nics.get(0).getIpAddress());
        assertEquals(Collections.singletonList("192.0.2.6"), nics.get(1).getIpAddress());
    }

    private List<UnmanagedInstanceTO.Nic> listNics(String version) {
        String endpoint = "http://127.0.0.1:" + prism.getAddress().getPort();
        return new NutanixSourceAdapter().listVms(endpoint, null, null, version, false).getInstances().get(0).getNics();
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] payload = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, payload.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(payload);
        }
    }
}
