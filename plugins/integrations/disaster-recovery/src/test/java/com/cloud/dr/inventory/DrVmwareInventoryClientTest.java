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

import java.util.List;

import org.junit.Assert;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;

public class DrVmwareInventoryClientTest {
    @Test
    public void usesTheAddressOfEachSupportedVmwareDiskController() {
        JsonArray disks = JsonParser.parseString("["
                + "{\"disk\":\"3000\",\"type\":\"IDE\",\"ide\":{\"primary\":true,\"master\":true}},"
                + "{\"disk\":\"3001\",\"type\":\"IDE\",\"ide\":{\"primary\":true,\"master\":false}},"
                + "{\"disk\":\"16001\",\"type\":\"SATA\",\"sata\":{\"bus\":0,\"unit\":1}},"
                + "{\"disk\":\"2000\",\"type\":\"SCSI\",\"scsi\":{\"bus\":2,\"unit\":0}},"
                + "{\"disk\":\"17000\",\"type\":\"NVME\",\"nvme\":{\"bus\":0,\"unit\":0}}"
                + "]").getAsJsonArray();

        List<DrInventoryOption> options = ReflectionTestUtils.invokeMethod(
                new DrVmwareInventoryClient(), "toDiskOptions", disks, null, null, true, null);

        Assert.assertNotNull(options);
        Assert.assertEquals("ide0:0", options.get(0).getDetails().get("cbtDiskId"));
        Assert.assertEquals("ide0:1", options.get(1).getDetails().get("cbtDiskId"));
        Assert.assertEquals("sata0:1", options.get(2).getDetails().get("cbtDiskId"));
        Assert.assertEquals("scsi2:0", options.get(3).getDetails().get("cbtDiskId"));
        Assert.assertNull(options.get(4).getDetails().get("cbtDiskId"));
    }
}
