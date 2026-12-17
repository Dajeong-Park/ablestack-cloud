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
package com.cloud.hypervisor.kvm.resource.wrapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Assert;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.springframework.test.util.ReflectionTestUtils;

public class LibvirtAblestackV2KListVmwareVmsCommandWrapperTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    private String resolve(String override, int expected) throws Exception {
        String script = (String) ReflectionTestUtils.getField(LibvirtAblestackV2KListVmwareVmsCommandWrapper.class, "INVENTORY_SCRIPT");
        String prefix = script.substring(0, script.indexOf("def run(args):"));
        ProcessBuilder builder = new ProcessBuilder("python3", "-c", prefix.replace(
                "/usr/local/lib/ablestack-qemu-exec-tools/v2k/compat.sh", folder.getRoot() + "/compat.sh") + "print(govc)");
        builder.environment().put("V2K_GOVC_BIN", override);
        builder.environment().put("TEST_ROOT", folder.getRoot().toString());
        builder.environment().remove("V2K_COMPAT_SELECTED_PROFILE");
        Process process = builder.redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
        Assert.assertEquals(output, expected, process.waitFor());
        return output;
    }

    @Test
    public void explicitBinaryPrecedesProfiles() throws Exception {
        Assert.assertEquals("/bin/true", resolve("/bin/true", 0));
        Assert.assertTrue(resolve("/missing/govc", 1).contains("V2K_GOVC_BIN"));
        Assert.assertTrue(resolve("", 1).contains("compatibility library"));
    }

    @Test
    public void passesDetectedVersionToEngineAndSeparatesConnectionErrors() throws Exception {
        Path root = folder.getRoot().toPath();
        Files.writeString(root.resolve("compat.sh"), String.join("\n",
                "v2k_compat_requested_profile() { echo auto; }",
                "v2k_compat_list_profiles() { echo probe; }",
                "v2k_compat_profile_tool_path() { echo $TEST_ROOT/probe; }",
                "v2k_compat_extract_version_from_about_json() { echo $1; }",
                "v2k_compat_resolve_profile() { V2K_GOVC_BIN=$TEST_ROOT/$V2K_COMPAT_DETECTED_VCENTER_VERSION; }"));
        Assert.assertTrue(resolve("", 1).contains("Missing compatible"));
        Path probe = root.resolve("probe");
        Files.createSymbolicLink(probe, Path.of("/bin/false"));
        Assert.assertTrue(resolve("", 1).contains("authentication"));
        Files.delete(probe);
        for (String version : new String[]{"6.7", "8.0"}) {
            Files.writeString(probe, "#!/bin/bash\necho " + version + "\n");
            Assert.assertTrue(probe.toFile().setExecutable(true));
            Path selected = Files.createSymbolicLink(root.resolve(version), Path.of("/bin/true"));
            Assert.assertEquals(selected.toString(), resolve("", 0));
        }
    }
}
