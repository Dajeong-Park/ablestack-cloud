/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

package com.cloud.hypervisor.kvm.resource;

import java.util.Map;
import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class SlesProcessTest {
    @Test
    public void restrictSlesToSupportedX86Releases() {
        for (String version : new String[]{"15.6", "15.7", "16.0", "16.1", "16.2"}) {
            for (String arch : new String[]{"x86_64", "aarch64"}) {
                String data = "{\"return\":{\"id\":\"sles\",\"version-id\":\"" + version + "\",\"machine\":\"" + arch + "\"}}";
                Map<String, String> os = VmProcessCapabilityProbe.parseOs(data);
                assertEquals("linux", os.get("family"));
                assertEquals("x86_64".equals(arch) && Set.of("15.7", "16.0", "16.1").contains(version),
                        VmProcessCapabilityProbe.supportedOs(os));
            }
        }
    }
}
