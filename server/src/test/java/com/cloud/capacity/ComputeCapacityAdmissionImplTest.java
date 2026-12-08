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
import static org.junit.Assert.assertNull;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.MockitoJUnitRunner;

import com.cloud.agent.api.PhysicalHostCapacity;
import com.cloud.capacity.CapacityReservationCoordinator.Decision;
import com.cloud.capacity.dao.CapacityDao;
import com.cloud.host.Host;
import com.cloud.host.HostVO;
import com.cloud.host.Status;
import com.cloud.host.dao.HostDao;
import com.cloud.offering.ServiceOffering;
import com.cloud.resource.ResourceState;
import com.cloud.server.CapacitySample;
import com.cloud.server.StatsCollector;
import com.cloud.vm.VirtualMachine;
import com.cloud.vm.VirtualMachineProfile;

@RunWith(MockitoJUnitRunner.Silent.class)
public class ComputeCapacityAdmissionImplTest {
    @InjectMocks private ComputeCapacityAdmissionImpl admission;
    @Mock private HostDao hosts;
    @Mock private CapacityDao capacities;
    @Mock private CapacityManager legacy;
    @Mock private CapacityReservationCoordinator reservations;
    @Mock private VirtualMachineProfile profile;
    @Mock private HostVO host;

    @Before
    public void configureCandidate() {
        when(host.getId()).thenReturn(3L);
    }

    @Test
    public void allocatedFlowsDoNotConsultTheMeasuredReservationService() {
        assertNull(admission.check(profile, host, "legacy"));
        verifyNoInteractions(hosts, capacities, legacy, reservations);
    }

    @Test
    public void staleKvmSampleRequestsRefreshAndIsNeverTreatedAsZero() {
        enableSampleCollection();
        StatsCollector collector = mock(StatsCollector.class);
        when(collector.getHostCapacitySampleMaxAge()).thenReturn(100L);
        when(collector.getHostCapacitySample(3L)).thenReturn(new CapacitySample<>(true,
                new PhysicalHostCapacity(0, 8, 1_000, 10_000_000_000L, 5_000_000_000L, 1), 1));
        try (MockedStatic<StatsCollector> current = mockStatic(StatsCollector.class)) {
            current.when(StatsCollector::getInstance).thenReturn(collector);
            assertEquals("CAPACITY_ADMISSION_SAMPLE_STALE", admission.check(profile, host, "test"));
            verify(collector).refreshHostCapacity(3L);
            verifyNoInteractions(reservations);
        }
    }

    @Test
    public void actualCapacityReportsTheBlockingPhysicalDimension() {
        enableSampleCollection();
        when(profile.getVirtualMachine()).thenReturn(mock(VirtualMachine.class));
        when(host.getSpeed()).thenReturn(2_000L);
        when(hosts.findByClusterId(4L, Host.Type.Routing)).thenReturn(List.of(host));
        StatsCollector collector = mock(StatsCollector.class);
        when(collector.getHostCapacitySampleMaxAge()).thenReturn(60_000L);
        when(collector.getHostCapacitySample(3L)).thenReturn(new CapacitySample<>(true,
                new PhysicalHostCapacity(0.05, 8, 12_000, 10_000_000_000L, 5_000_000_000L, 1),
                System.currentTimeMillis()));
        Decision denied = mock(Decision.class);
        when(denied.getRejectedScope()).thenReturn("cluster/4/cpu");
        when(denied.getRequested()).thenReturn(4000L);
        when(denied.getAvailable()).thenReturn(2000L);
        when(reservations.check(anyString(), anyCollection())).thenReturn(denied);
        try (MockedStatic<StatsCollector> current = mockStatic(StatsCollector.class)) {
            current.when(StatsCollector::getInstance).thenReturn(collector);
            assertEquals("CAPACITY_ADMISSION_CLUSTER_CPU_MHZ: required 4000, available 2000",
                    admission.check(profile, host, "test"));
        }
    }

    @Test
    public void physicalLimitsRoundDownWithNoOverprovisioning() {
        assertEquals(85L, ComputeCapacityAdmissionImpl.limit(101, 0.85));
        assertEquals(20L, ComputeCapacityAdmissionImpl.limit(100, 0.20));
    }

    private void enableSampleCollection() {
        when(profile.getParameter(VirtualMachineProfile.Param.MeasuredComputeAdmission)).thenReturn(true);
        when(host.getClusterId()).thenReturn(4L);
        when(host.getResourceState()).thenReturn(ResourceState.Enabled);
        when(host.getStatus()).thenReturn(Status.Up);
        when(hosts.findById(3L)).thenReturn(host);
        ServiceOffering offering = mock(ServiceOffering.class);
        when(offering.getCpu()).thenReturn(2);
        when(offering.getSpeed()).thenReturn(2000);
        when(offering.getRamSize()).thenReturn(1024);
        when(profile.getServiceOffering()).thenReturn(offering);
        when(legacy.checkIfHostHasCpuCapability(host, 2, 2000)).thenReturn(true);
    }
}
