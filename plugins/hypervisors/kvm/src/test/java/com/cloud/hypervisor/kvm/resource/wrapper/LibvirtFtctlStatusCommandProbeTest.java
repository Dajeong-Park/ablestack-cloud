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

import org.junit.Assert;
import org.junit.Test;

public class LibvirtFtctlStatusCommandProbeTest {
    @Test
    public void probeMatchesOnlyExpectedDiskAndSource() {
        String plan = "sdb|/disk|raw|block|/path/peer";
        String[] args = {"convert", "nbd://10.0.0.1:10902/ftctl-xcolo-seed-i-2-348-VM-sdb", "/path/peer.ftctl-seed.tmp"};
        Assert.assertTrue(LibvirtFtctlStatusCommandWrapper.matchesSeed("i-2-348-VM", plan, args));
        Assert.assertFalse(LibvirtFtctlStatusCommandWrapper.matchesSeed("i-2-347-VM", plan, args));
        args[2] = "/path/other";
        Assert.assertFalse(LibvirtFtctlStatusCommandWrapper.matchesSeed("i-2-348-VM", plan, args));
    }

    @Test
    public void missingWorkerRequiresAnIdentifiedRunningGeneration() {
        com.google.gson.JsonObject data = new com.google.gson.JsonObject();
        data.addProperty("protect_job_id", "job");
        data.addProperty("protect_job_state", "running");
        data.addProperty("protect_job_pid", "99999999");
        Assert.assertFalse(LibvirtFtctlStatusCommandWrapper.missingWorker(data));
        data.addProperty("xcolo_overlay_generation", "job");
        if (java.nio.file.Files.isDirectory(java.nio.file.Path.of("/proc/self"))) {
            Assert.assertTrue(LibvirtFtctlStatusCommandWrapper.missingWorker(data));
        }
        data.addProperty("protect_job_pid", ProcessHandle.current().pid());
        Assert.assertFalse(LibvirtFtctlStatusCommandWrapper.missingWorker(data));
        data.addProperty("protect_job_pid", "99999999");
        data.addProperty("protect_job_state", "done");
        Assert.assertFalse(LibvirtFtctlStatusCommandWrapper.missingWorker(data));
    }
}
