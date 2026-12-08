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
package com.cloud.capacity;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import org.apache.cloudstack.framework.config.ConfigKey;

import com.cloud.capacity.CapacityAdmissionPolicy.Mode;
import com.cloud.capacity.CapacityAdmissionPolicy.Operation;
import com.cloud.exception.InvalidParameterValueException;
import com.cloud.hypervisor.Hypervisor.HypervisorType;
import com.cloud.storage.Storage.StoragePoolType;
import com.cloud.vm.VirtualMachine;

public class CapacityAdmissionPolicyTest {
    @Test
    public void allocatedIsTheDynamicGlobalDefault() {
        assertEquals("allocated", CapacityAdmissionPolicy.MODE.defaultValue());
        assertEquals(Mode.ALLOCATED, Mode.parse(CapacityAdmissionPolicy.MODE.defaultValue()));
        assertEquals(Mode.ACTUAL, Mode.parse("actual"));
        assertEquals("actual", Mode.ACTUAL.configValue());
        assertTrue(CapacityAdmissionPolicy.MODE.isDynamic());
        assertEquals(java.util.List.of(ConfigKey.Scope.Global), CapacityAdmissionPolicy.MODE.getScopes());
    }

    @Test
    public void onlyDocumentedModesAreAllowed() {
        String key = CapacityAdmissionPolicy.MODE.key();
        CapacityAdmissionPolicy.validateSetting(key, "allocated");
        CapacityAdmissionPolicy.validateSetting(key, "actual");
        for (String invalid : new String[]{null, "", "TRUE", " Actual ", "unknown"}) {
            assertThrows(InvalidParameterValueException.class, () -> CapacityAdmissionPolicy.validateSetting(key, invalid));
        }
    }

    @Test
    public void thresholdsMustBePositiveFiniteFractions() {
        String key = CapacityAdmissionPolicy.CLUSTER_CPU_LIMIT.key();
        CapacityAdmissionPolicy.validateSetting(key, "0.85");
        CapacityAdmissionPolicy.validateSetting(key, "1");
        for (String invalid : new String[]{null, "", "0", "-1", "1.00001", "NaN", "Infinity"}) {
            assertThrows(InvalidParameterValueException.class, () -> CapacityAdmissionPolicy.validateSetting(key, invalid));
        }
        assertTrue(CapacityAdmissionPolicy.CLUSTER_CPU_LIMIT.getScopes().contains(ConfigKey.Scope.Cluster));
    }

    @Test
    public void distinguishesVmStartFromMetadataOnlyCreationAndOtherPlatforms() {
        assertTrue(CapacityAdmissionPolicy.supportsCompute(Operation.START_VM, VirtualMachine.Type.User, HypervisorType.KVM));
        assertFalse(CapacityAdmissionPolicy.supportsCompute(Operation.CREATE_STOPPED_VM, VirtualMachine.Type.User, HypervisorType.KVM));
        assertFalse(CapacityAdmissionPolicy.supportsCompute(Operation.START_VM, VirtualMachine.Type.User, HypervisorType.VMware));
        assertFalse(CapacityAdmissionPolicy.supportsCompute(Operation.START_VM, VirtualMachine.Type.DomainRouter, HypervisorType.KVM));
    }

    @Test
    public void limitsMeasuredStorageToSupportedPrimaryPools() {
        for (StoragePoolType type : new StoragePoolType[]{StoragePoolType.SharedMountPoint, StoragePoolType.RBD, StoragePoolType.Filesystem}) {
            assertTrue(CapacityAdmissionPolicy.supportsStorage(Operation.PREPARE_VOLUME, HypervisorType.KVM, type, false));
            assertFalse(CapacityAdmissionPolicy.supportsStorage(Operation.PREPARE_VOLUME, HypervisorType.KVM, type, true));
            assertFalse(CapacityAdmissionPolicy.supportsStorage(Operation.OTHER, HypervisorType.KVM, type, false));
        }
    }
}
