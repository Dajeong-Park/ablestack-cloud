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

import java.lang.reflect.Method;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class SlesDeviceTest {
    @Test
    public void slesUsesScsiWithBothFirmwareTypes() throws Exception {
        LibvirtComputingResource resource = new LibvirtComputingResource();
        Method model = LibvirtComputingResource.class.getDeclaredMethod("getGuestDiskModel", String.class, boolean.class);
        model.setAccessible(true);
        for (boolean uefi : new boolean[]{true, false}) {
            for (String version : new String[]{"15", "16"}) {
                String os = "SUSE Linux Enterprise Server " + version + " (64-bit)";
                assertEquals(LibvirtVMDef.DiskDef.DiskBus.SCSI, model.invoke(resource, os, uefi));
            }
            assertEquals(LibvirtVMDef.DiskDef.DiskBus.IDE, model.invoke(resource, "Unknown", uefi));
        }
    }
}
