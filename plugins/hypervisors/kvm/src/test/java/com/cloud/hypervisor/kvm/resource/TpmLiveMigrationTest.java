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
package com.cloud.hypervisor.kvm.resource;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;

import org.junit.Test;
import org.libvirt.Domain;

public class TpmLiveMigrationTest {
    private final String caps = "tpm-2.0 cmdarg-migration \"0.8.0\"";
    private final String stack = "Using library: libvirt 11.10.0\nRunning hypervisor: QEMU 11.1.4\nRunning against daemon: 11.10.0";

    @Test
    public void checkVersionsAndMigrationSupport() {
        assertTrue(TpmLiveMigration.compatible(caps, stack));
        assertFalse(TpmLiveMigration.compatible(caps.replace("cmdarg-migration", ""), stack));
        assertFalse(TpmLiveMigration.compatible(caps, stack.replace("11.1.4", "9.0.0")));
        assertFalse(TpmLiveMigration.compatible(caps, stack.replace("11.10.0", "8.0.0")));
    }

    @Test
    public void noClearTextFallbackOrBackendSubstitution() throws Exception {
        Domain domain = mock(Domain.class);
        when(domain.getUUIDString()).thenReturn("source");
        String tls = "qemu+tls://host/system";
        String xml = "<tpm model='tpm-tis'><backend type='passthrough'/></tpm>";
        assertThrows(IOException.class, () -> TpmLiveMigration.worker(domain, null, "qemu+tcp://host/system", xml, "source", 0).call());
        assertThrows(IOException.class, () -> TpmLiveMigration.worker(domain, null, tls, xml, "source", 0).call());
        assertThrows(IOException.class, () -> TpmLiveMigration.worker(domain, null, tls, xml, "another", 0).call());
    }

    @Test
    public void noSensitiveDiagnostics() {
        assertEquals("TLS", TpmLiveMigration.failure("TLS failure: private data"));
        assertEquals("check libvirt migration job", TpmLiveMigration.failure("private data"));
    }
}
