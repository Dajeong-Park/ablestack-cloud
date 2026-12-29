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
package com.cloud.vm;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

import org.junit.Test;

import com.cloud.exception.InvalidParameterValueException;

public class ConsoleBootstrapTest {
    private static final String SUM = "a".repeat(64);
    private static final String BINDING = "debian:" + SUM;

    private String render(String script) {
        String encoded = Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_8));
        ConsoleBootstrap bootstrap = ConsoleBootstrap.prepare(BINDING, "{SHA-256}" + SUM, "ConfigDrive", "synthetic!123", encoded, true);
        return new String(Base64.getDecoder().decode(bootstrap.render(encoded)), StandardCharsets.UTF_8);
    }

    @Test
    public void keepsScriptAndHashesPassword() {
        String data = "#cloud-config\nssh_pwauth: false\nruncmd:\n  - echo ok\n";
        String merged = render(data);
        assertTrue(merged.startsWith(data));
        assertTrue(merged.contains("name: debian"));
        assertTrue(merged.contains("$6$"));
        assertFalse(merged.contains("synthetic!123"));
    }

    @Test
    public void shellPreservesInterpreterAndBody() {
        String result = render("#!/bin/sh\necho ok\n");
        assertTrue(result.startsWith("#!/bin/sh\nchpasswd -e"));
        assertTrue(result.endsWith("\necho ok\n"));
    }

    @Test
    public void rejectsUnsupportedNetworkAndStaleChecksum() {
        assertThrows(InvalidParameterValueException.class, () -> ConsoleBootstrap.prepare(BINDING, SUM, null, "synthetic", null, true));
        assertThrows(InvalidParameterValueException.class, () -> ConsoleBootstrap.prepare(BINDING, "b".repeat(64), "VirtualRouter", "synthetic", null, true));
    }

    @Test
    public void rejectsUnboundOrMalformedProfiles() {
        for (String binding : List.of("", "off", "debian:stale:" + SUM, "custom:" + SUM, ":" + SUM)) {
            assertThrows(InvalidParameterValueException.class, () -> ConsoleBootstrap.prepare(binding, SUM, "ConfigDrive", "synthetic", null, true));
        }
        assertThrows(InvalidParameterValueException.class, () -> ConsoleBootstrap.prepare(null, SUM, "VirtualRouter", "synthetic", null, true));
    }

    @Test
    public void rejectsConflictAndUnknownInput() {
        for (String value : new String[]{"#cloud-config\npassword: ignored", "#cloud-config\nchpasswd: {}", "#cloud-config\nssh_pwauth: true",
                "Content-Type: multipart/mixed", "#cloud-config\nx: 1\nx: 2", "#cloud-config\n---\nfoo: bar"}) {
            assertThrows(InvalidParameterValueException.class, () -> render(value));
        }
    }

    @Test
    public void requiresExplicitConfirmationForAdditionalScript() {
        assertThrows(InvalidParameterValueException.class, () -> ConsoleBootstrap.prepare(BINDING, SUM, "VirtualRouter", "synthetic", "Zg==", false));
    }

    @Test
    public void solarisUsesAnAtomicUpdateWithoutCommandLineSecrets() {
        for (String os : List.of("solaris10", "solaris11")) {
            String script = new String(Base64.getDecoder().decode(new ConsoleBootstrap(os, "fixture").render(null)), StandardCharsets.UTF_8);
            assertTrue(script.contains("os.replace(f.name,p)"));
            assertFalse(script.contains("passwd -p"));
        }
    }

    @Test
    public void preservesAdditionalAccounts() {
        String data = "#cloud-config\nusers:\n  - default\n  - name: extra\n";
        assertTrue(render(data).startsWith(data));
        assertThrows(InvalidParameterValueException.class, () -> render(data.replace("extra", "debian")));
    }
}
