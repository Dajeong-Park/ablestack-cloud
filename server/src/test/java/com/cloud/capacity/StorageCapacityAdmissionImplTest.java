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
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.Test;

import com.cloud.hypervisor.Hypervisor.HypervisorType;
import com.cloud.storage.Storage;
import com.cloud.storage.StoragePool;
import com.cloud.storage.Volume;
import com.cloud.storage.VolumeVO;

public class StorageCapacityAdmissionImplTest {
    @Test
    public void existingVolumesOnlyNeedBootGrowthOnTheirOriginalPool() {
        VolumeVO volume = mock(VolumeVO.class);
        StoragePool pool = mock(StoragePool.class);
        when(volume.getPoolId()).thenReturn(7L);
        when(volume.getState()).thenReturn(Volume.State.Ready);
        when(volume.getSize()).thenReturn(32L << 30);
        when(pool.getId()).thenReturn(7L);
        assertEquals(64L << 20, StorageCapacityAdmissionImpl.volumeDemand(volume, pool, true));
        assertEquals(0L, StorageCapacityAdmissionImpl.volumeDemand(volume, pool, false));
        assertEquals(32L << 30, StorageCapacityAdmissionImpl.volumeDemand(volume, mock(StoragePool.class), true));
    }

    @Test
    public void blankThinVolumeReservesGrowthButTemplateAndFullVolumeUseTheirBounds() {
        VolumeVO volume = mock(VolumeVO.class);
        StoragePool pool = mock(StoragePool.class);
        long capacity = 16L << 30;
        when(volume.getSize()).thenReturn(capacity);
        when(volume.getState()).thenReturn(Volume.State.Allocated);
        when(volume.getProvisioningType()).thenReturn(Storage.ProvisioningType.THIN);
        when(volume.getPoolId()).thenReturn((Long) null);
        when(volume.getTemplateId()).thenReturn((Long) null);
        assertEquals(capacity / 20, StorageCapacityAdmissionImpl.volumeDemand(volume, pool, true));
        when(volume.getTemplateId()).thenReturn(42L);
        assertEquals(capacity, StorageCapacityAdmissionImpl.volumeDemand(volume, pool, true));
    }

    @Test
    public void onlySupportedUnmanagedKvmPoolsUsePhysicalAdmission() {
        StorageCapacityAdmissionImpl service = new StorageCapacityAdmissionImpl();
        StoragePool pool = mock(StoragePool.class);
        when(pool.getHypervisor()).thenReturn(HypervisorType.KVM);
        when(pool.getPoolType()).thenReturn(Storage.StoragePoolType.RBD);
        assertTrue(service.supports(pool));
        when(pool.isManaged()).thenReturn(true);
        assertFalse(service.supports(pool));
        when(pool.isManaged()).thenReturn(false);
        when(pool.getHypervisor()).thenReturn(HypervisorType.VMware);
        assertFalse(service.supports(pool));
    }

    @Test
    public void nestedLegacyOperationPreservesTheOuterMeasuredPolicy() {
        assertFalse(StorageAdmissionScope.isMeasured());
        try (StorageAdmissionScope outer = StorageAdmissionScope.enter(true)) {
            try (StorageAdmissionScope inner = StorageAdmissionScope.enter(false)) {
                StorageAdmissionScope.noteFailure("legacy");
                assertFalse(StorageAdmissionScope.isMeasured());
                assertNull(inner.failure());
            }
            assertTrue(StorageAdmissionScope.isMeasured());
            StorageAdmissionScope.noteFailure("measured");
            assertEquals("measured", outer.failure());
        }
        assertFalse(StorageAdmissionScope.isMeasured());
    }
}
