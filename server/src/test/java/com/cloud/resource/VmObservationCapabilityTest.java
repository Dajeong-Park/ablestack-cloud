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
package com.cloud.resource;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import java.util.Map;

import org.junit.Test;

import com.cloud.agent.api.GetVmObservationBatchCommand;
import com.cloud.hypervisor.Hypervisor.HypervisorType;

public class VmObservationCapabilityTest {
    @Test
    public void currentStartupAloneAdvertisesSupport() {
        String key = GetVmObservationBatchCommand.CAPABILITY;
        Map<String, String> previous = Map.of(key, "1", "existing", "kept");
        assertEquals(Map.of(key, "0", "existing", "kept"),
                ResourceManagerImpl.observationCapability(HypervisorType.KVM, previous, Map.of()));
        assertEquals("0", ResourceManagerImpl.observationCapability(HypervisorType.KVM, previous, null).get(key));
        assertEquals("0", ResourceManagerImpl.observationCapability(HypervisorType.KVM, null, Map.of(key, "2")).get(key));
        assertEquals("1", ResourceManagerImpl.observationCapability(HypervisorType.KVM, null, Map.of(key, "1")).get(key));
        assertSame(previous, ResourceManagerImpl.observationCapability(HypervisorType.VMware, previous, null));
    }
}
