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
package com.cloud.deploy;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.cloudstack.affinity.dao.AffinityGroupVMMapDao;
import org.apache.cloudstack.engine.subsystem.api.storage.StoragePoolAllocator;
import org.apache.cloudstack.storage.datastore.db.PrimaryDataStoreDao;
import org.apache.cloudstack.storage.datastore.db.StoragePoolVO;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import com.cloud.cpu.CPU;
import com.cloud.dc.DataCenterVO;
import com.cloud.dc.dao.ClusterDao;
import com.cloud.dc.dao.DataCenterDao;
import com.cloud.dc.dao.HostPodDao;
import com.cloud.deploy.DeploymentPlanner.ExcludeList;
import com.cloud.deploy.DeploymentPlanner.PlannerResourceUsage;
import com.cloud.exception.InsufficientServerCapacityException;
import com.cloud.host.Host;
import com.cloud.host.HostVO;
import com.cloud.host.Status;
import com.cloud.host.dao.HostDao;
import com.cloud.hypervisor.Hypervisor.HypervisorType;
import com.cloud.offering.ServiceOffering;
import com.cloud.resource.ResourceState;
import com.cloud.storage.DiskOfferingVO;
import com.cloud.storage.ScopeType;
import com.cloud.storage.StoragePool;
import com.cloud.storage.StoragePoolHostVO;
import com.cloud.storage.VmStorageSelectionService;
import com.cloud.storage.VolumeVO;
import com.cloud.storage.Volume;
import com.cloud.storage.dao.DiskOfferingDao;
import com.cloud.storage.dao.StoragePoolHostDao;
import com.cloud.storage.dao.VolumeDao;
import com.cloud.template.VirtualMachineTemplate;
import com.cloud.vm.ReservationContext;
import com.cloud.vm.DiskProfile;
import com.cloud.vm.VirtualMachine;
import com.cloud.vm.VirtualMachineProfile;

public class SelectedStorageDeploymentTest {
    private DeploymentPlanningManagerImpl manager;
    private HostDao hosts;
    private StoragePoolHostDao poolHosts;
    private VolumeDao volumes;
    private PrimaryDataStoreDao pools;
    private VmStorageSelectionService selection;
    private DiskOfferingDao diskOfferings;
    private StoragePoolAllocator allocator;
    private AffinityGroupVMMapDao affinityGroups;
    private VirtualMachine vm;
    private VirtualMachineProfile profile;
    private HostVO host31;
    private HostVO host32;
    private StoragePoolVO rbd32;
    private final Map<Long, Set<Long>> access = new HashMap<>();

    @Before
    public void setUp() {
        manager = spy(new DeploymentPlanningManagerImpl());
        hosts = mock(HostDao.class);
        poolHosts = mock(StoragePoolHostDao.class);
        volumes = mock(VolumeDao.class);
        pools = mock(PrimaryDataStoreDao.class);
        selection = mock(VmStorageSelectionService.class);
        when(selection.requiredPool(any(), any())).thenReturn(null);
        diskOfferings = mock(DiskOfferingDao.class);
        allocator = mock(StoragePoolAllocator.class);
        affinityGroups = mock(AffinityGroupVMMapDao.class);
        ReflectionTestUtils.setField(manager, "_hostDao", hosts);
        ReflectionTestUtils.setField(manager, "_poolHostDao", poolHosts);
        ReflectionTestUtils.setField(manager, "_volsDao", volumes);
        ReflectionTestUtils.setField(manager, "_storagePoolDao", pools);
        ReflectionTestUtils.setField(manager, "storageSelectionService", selection);
        ReflectionTestUtils.setField(manager, "_diskOfferingDao", diskOfferings);
        manager.setStoragePoolAllocators(List.of(allocator));
        ReflectionTestUtils.setField(manager, "_affinityGroupVMMapDao", affinityGroups);
        profile = mock(VirtualMachineProfile.class);
        vm = mock(VirtualMachine.class);
        when(profile.getVirtualMachine()).thenReturn(vm);
        when(profile.getHypervisorType()).thenReturn(HypervisorType.KVM);
        when(profile.getId()).thenReturn(146L);
        when(vm.getId()).thenReturn(146L);
        when(vm.getDataCenterId()).thenReturn(1L);
        when(vm.getLastHostId()).thenReturn(null);
        host31 = host(311L, 31L);
        host32 = host(321L, 32L);
        when(hosts.listAllRoutingHostsByZoneAndHypervisorType(1L, HypervisorType.KVM)).thenReturn(List.of(host31, host32));
        rbd32 = pool(2L, "32-RBD", ScopeType.CLUSTER, 32L);
        doAnswer(invocation -> {
            Host host = invocation.getArgument(0);
            StoragePool pool = invocation.getArgument(1);
            return access.getOrDefault(pool.getId(), Set.of(311L, 321L)).contains(host.getId());
        }).when(manager).hostCanAccessSPool(any(), any());
    }

    @Test
    public void rootAndDataOfferingTagsSelectTheirClusterWithoutAnExplicitPool() throws Exception {
        when(profile.getType()).thenReturn(VirtualMachine.Type.User);
        VolumeVO root = allocatedVolume(368L, Volume.Type.ROOT, 16L);
        VolumeVO data = allocatedVolume(369L, Volume.Type.DATADISK, 16L);
        when(volumes.findUsableVolumesForInstance(146L)).thenReturn(List.of(root, data));
        offering(16L, "[32 Cluster] rbd");
        when(allocator.allocateToPool(any(), any(), any(), any(), anyInt())).thenAnswer(invocation -> {
            DeploymentPlan hostPlan = invocation.getArgument(2);
            // A pool excluded in one host's scan must not leak into another scan.
            ExcludeList localAvoids = invocation.getArgument(3);
            assertFalse(localAvoids.shouldAvoid(rbd32));
            localAvoids.addPool(2L);
            return Long.valueOf(32L).equals(hostPlan.getClusterId()) ? List.of(rbd32) : List.of();
        });
        DeploymentPlanner planner = readyPlanner();
        DeployDestination destination = destination(host32);
        when(planner.plan(any(), any(), any())).thenReturn(destination);
        ExcludeList avoids = new ExcludeList();

        manager.planDeployment(profile, new DataCenterDeployment(1L), avoids, planner);

        ArgumentCaptor<DeploymentPlan> placement = ArgumentCaptor.forClass(DeploymentPlan.class);
        verify(planner).plan(any(), placement.capture(), any());
        assertEquals(Long.valueOf(32L), placement.getValue().getClusterId());
        assertNull(placement.getValue().getPoolId());
        assertTrue(avoids.shouldAvoid(host31));
        assertFalse(avoids.shouldAvoid(rbd32));
        ArgumentCaptor<DiskProfile> disks = ArgumentCaptor.forClass(DiskProfile.class);
        verify(allocator, org.mockito.Mockito.atLeastOnce()).allocateToPool(disks.capture(), any(), any(), any(), anyInt());
        assertTrue(disks.getAllValues().stream().anyMatch(disk -> disk.getVolumeId() == 368L));
        assertTrue(disks.getAllValues().stream().anyMatch(disk -> disk.getVolumeId() == 369L));
        assertTrue(disks.getAllValues().stream().allMatch(disk -> disk.getDiskOfferingId() == 16L
                && java.util.Arrays.equals(disk.getTags(), new String[] {"[32 Cluster] rbd"})));
    }

    @Test
    public void matchingOfferingPoolsRemainAlternativesAcrossClusters() throws Exception {
        when(profile.getType()).thenReturn(VirtualMachine.Type.User);
        VolumeVO root = allocatedVolume(368L, Volume.Type.ROOT, 16L);
        when(volumes.findUsableVolumesForInstance(146L)).thenReturn(List.of(root));
        offering(16L, "rbd");
        StoragePoolVO rbd31 = pool(1L, "31-RBD", ScopeType.CLUSTER, 31L);
        when(allocator.allocateToPool(any(), any(), any(), any(), anyInt())).thenReturn(List.of(rbd31, rbd32));
        ExcludeList avoids = new ExcludeList();

        DeploymentPlan placement = constrain(new DataCenterDeployment(1L), avoids);

        assertNull(placement.getClusterId());
        assertFalse(avoids.shouldAvoid(host31));
        assertFalse(avoids.shouldAvoid(host32));
    }

    @Test
    public void explicitStorageSelectionKeepsPriorityOverOfferingTags() throws Exception {
        when(profile.getType()).thenReturn(VirtualMachine.Type.User);
        VolumeVO root = allocatedVolume(368L, Volume.Type.ROOT, 16L);
        when(volumes.findUsableVolumesForInstance(146L)).thenReturn(List.of(root));
        when(selection.requiredPool(root, vm)).thenReturn(2L);
        offering(16L, "[31 Cluster] rbd");

        DeploymentPlan placement = constrain(new DataCenterDeployment(1L), new ExcludeList(), rbd32);

        assertEquals(Long.valueOf(32L), placement.getClusterId());
        verifyNoInteractions(allocator);
    }

    @Test
    public void untaggedOfferingKeepsAutomaticPlacementUnchanged() throws Exception {
        when(profile.getType()).thenReturn(VirtualMachine.Type.User);
        VolumeVO root = allocatedVolume(368L, Volume.Type.ROOT, 16L);
        when(volumes.findUsableVolumesForInstance(146L)).thenReturn(List.of(root));
        offering(16L);
        DataCenterDeployment plan = new DataCenterDeployment(1L);

        assertSame(plan, constrain(plan, new ExcludeList()));

        verifyNoInteractions(hosts, allocator);
    }

    private VolumeVO allocatedVolume(long id, Volume.Type type, long offeringId) {
        VolumeVO volume = mock(VolumeVO.class);
        when(volume.getId()).thenReturn(id);
        when(volume.getName()).thenReturn(type + "-" + id);
        when(volume.getState()).thenReturn(Volume.State.Allocated);
        when(volume.getVolumeType()).thenReturn(type);
        when(volume.getDiskOfferingId()).thenReturn(offeringId);
        when(volume.getSize()).thenReturn(100L * 1024 * 1024 * 1024);
        return volume;
    }

    private DiskOfferingVO offering(long id, String... tags) {
        DiskOfferingVO offering = mock(DiskOfferingVO.class);
        when(offering.getId()).thenReturn(id);
        when(offering.getTagsArray()).thenReturn(tags);
        when(diskOfferings.findById(id)).thenReturn(offering);
        return offering;
    }

    @Test
    public void unallocatedRootStorageSelectsItsClusterBeforePlannerRuns() throws Exception {
        VolumeVO root = mock(VolumeVO.class);
        when(volumes.findUsableVolumesForInstance(146L)).thenReturn(List.of(root));
        when(selection.requiredPool(root, vm)).thenReturn(2L);
        when(pools.findById(2L)).thenReturn(rbd32);
        DeploymentPlanner planner = readyPlanner();
        DeployDestination destination = destination(host32);
        when(planner.plan(any(), any(), any())).thenReturn(destination);
        ExcludeList avoids = new ExcludeList();

        assertSame(destination, manager.planDeployment(profile, new DataCenterDeployment(1L), avoids, planner));

        ArgumentCaptor<DeploymentPlan> placement = ArgumentCaptor.forClass(DeploymentPlan.class);
        verify(planner).plan(any(), placement.capture(), any());
        assertEquals(Long.valueOf(32L), placement.getValue().getClusterId());
        assertNull(placement.getValue().getHostId());
        assertNull("An Allocated ROOT must not be treated as Ready", placement.getValue().getPoolId());
        assertTrue(avoids.shouldAvoid(host31));
    }

    @Test
    public void preservesExistingComputeAndPlacementRejection() throws Exception {
        VolumeVO root = mock(VolumeVO.class);
        when(volumes.findUsableVolumesForInstance(146L)).thenReturn(List.of(root));
        when(selection.requiredPool(root, vm)).thenReturn(2L);
        when(pools.findById(2L)).thenReturn(rbd32);
        DeploymentPlanner planner = readyPlanner();
        DeployDestination rejected = destination(host32);
        when(planner.plan(any(), any(), any())).thenReturn(rejected).thenReturn(null);
        doReturn(false).when(manager).checkIfHostFitsPlannerUsage(any(), any());

        InsufficientServerCapacityException error = assertThrows(InsufficientServerCapacityException.class,
                () -> manager.planDeployment(profile, new DataCenterDeployment(1L), new ExcludeList(), planner));

        assertTrue(error.getMessage().contains("32-RBD"));
        verify(manager).checkIfHostFitsPlannerUsage(host32, PlannerResourceUsage.Shared);
    }

    @Test
    public void zoneStorageKeepsMultipleAccessibleClustersAvailable() throws Exception {
        StoragePoolVO shared = pool(3L, "zone-shared", ScopeType.ZONE, null);
        ExcludeList avoids = new ExcludeList();

        DeploymentPlan placement = constrain(new DataCenterDeployment(1L), avoids, shared);

        assertNull(placement.getClusterId());
        assertNull(placement.getHostId());
        assertFalse(avoids.shouldAvoid(host31));
        assertFalse(avoids.shouldAvoid(host32));
    }

    @Test
    public void rootAndDataStorageRequireACommonHost() throws Exception {
        HostVO second32 = host(322L, 32L);
        when(hosts.listAllRoutingHostsByZoneAndHypervisorType(1L, HypervisorType.KVM)).thenReturn(List.of(host31, host32, second32));
        StoragePoolVO data = pool(3L, "data-shared", ScopeType.ZONE, null);
        access.put(2L, Set.of(321L, 322L));
        access.put(3L, Set.of(311L, 322L));
        ExcludeList avoids = new ExcludeList();

        DeploymentPlan placement = constrain(new DataCenterDeployment(1L), avoids, rbd32, data);

        assertEquals(Long.valueOf(32L), placement.getClusterId());
        assertTrue(avoids.shouldAvoid(host31));
        assertTrue(avoids.shouldAvoid(host32));
        assertFalse(avoids.shouldAvoid(second32));
    }

    @Test
    public void incompatibleRootAndDataClustersFailWithStorageNames() {
        StoragePoolVO data31 = pool(3L, "31-data", ScopeType.CLUSTER, 31L);

        InsufficientServerCapacityException error = assertThrows(InsufficientServerCapacityException.class,
                () -> constrain(new DataCenterDeployment(1L), new ExcludeList(), rbd32, data31));

        assertTrue(error.getMessage().contains("32-RBD"));
        assertTrue(error.getMessage().contains("31-data"));
    }

    @Test
    public void explicitClusterIsNeverOverriddenByStorageSelection() {
        InsufficientServerCapacityException error = assertThrows(InsufficientServerCapacityException.class,
                () -> constrain(new DataCenterDeployment(1L, null, 31L, null, null, null), new ExcludeList(), rbd32));

        assertTrue(error.getMessage().contains("cluster=31"));
        assertTrue(error.getMessage().contains("32-RBD"));
    }

    @Test
    public void explicitHostIsNeverOverriddenByStorageSelection() {
        assertThrows(InsufficientServerCapacityException.class,
                () -> constrain(new DataCenterDeployment(1L, null, null, 311L, null, null), new ExcludeList(), rbd32));
    }

    @Test
    public void placementFailureKeepsTheAffinityGroupHint() {
        when(affinityGroups.countAffinityGroupsForVm(146L)).thenReturn(1L);

        InsufficientServerCapacityException error = assertThrows(InsufficientServerCapacityException.class,
                () -> constrain(new DataCenterDeployment(1L, null, 31L, null, null, null), new ExcludeList(), rbd32));

        assertTrue(error.isAffinityApplied());
    }

    @Test
    public void localStorageIsRestrictedToItsAttachedHost() throws Exception {
        StoragePoolVO local = pool(4L, "local-32", ScopeType.HOST, 32L);
        HostVO second32 = host(322L, 32L);
        when(hosts.listAllRoutingHostsByZoneAndHypervisorType(1L, HypervisorType.KVM)).thenReturn(List.of(host31, host32, second32));
        when(poolHosts.findByPoolHost(4L, 321L)).thenReturn(mock(StoragePoolHostVO.class));
        access.put(4L, Set.of(311L, 321L, 322L));
        ExcludeList avoids = new ExcludeList();

        DeploymentPlan placement = constrain(new DataCenterDeployment(1L), avoids, local);

        assertEquals(Long.valueOf(32L), placement.getClusterId());
        assertTrue(avoids.shouldAvoid(second32));
        assertFalse(avoids.shouldAvoid(host32));
    }

    @Test
    public void unavailableOrExcludedHostDoesNotTriggerCrossClusterFallback() {
        when(host32.getResourceState()).thenReturn(ResourceState.Disabled);
        assertThrows(InsufficientServerCapacityException.class,
                () -> constrain(new DataCenterDeployment(1L), new ExcludeList(), rbd32));

        when(host32.getResourceState()).thenReturn(ResourceState.Enabled);
        ExcludeList avoids = new ExcludeList();
        avoids.addHost(321L);
        assertThrows(InsufficientServerCapacityException.class,
                () -> constrain(new DataCenterDeployment(1L), avoids, rbd32));
    }

    @Test
    public void storageSelectionPreservesOtherPlanConstraints() throws Exception {
        ReservationContext context = mock(ReservationContext.class);
        DataCenterDeployment plan = new DataCenterDeployment(1L, null, null, 321L, 2L, 99L, context);
        plan.setPreferredHosts(List.of(321L));
        plan.adjustHostPriority(321L, DeploymentPlan.HostPriorityAdjustment.HIGHER);
        ExcludeList originalAvoids = new ExcludeList();
        plan.setAvoids(originalAvoids);

        DeploymentPlan placement = constrain(plan, new ExcludeList(), rbd32);

        assertEquals(Long.valueOf(321L), placement.getHostId());
        assertEquals(Long.valueOf(2L), placement.getPoolId());
        assertEquals(Long.valueOf(99L), placement.getPhysicalNetworkId());
        assertSame(context, placement.getReservationContext());
        assertSame(originalAvoids, placement.getAvoids());
        assertEquals(plan.getPreferredHosts(), placement.getPreferredHosts());
        assertEquals(plan.getHostPriorities(), placement.getHostPriorities());
        assertNotSame(plan.getHostPriorities(), placement.getHostPriorities());
    }

    @Test
    public void automaticStorageSelectionLeavesThePlanUnchanged() throws Exception {
        DataCenterDeployment plan = new DataCenterDeployment(1L);
        assertSame(plan, constrain(plan, new ExcludeList()));
        verifyNoInteractions(hosts);
    }

    @Test
    public void migrationDoesNotReapplyFirstDeploymentStorage() throws Exception {
        DeploymentPlanner planner = readyPlanner();
        DeployDestination destination = destination(host32);
        when(planner.plan(any(), any(), any())).thenReturn(destination);
        DataCenterDeployment plan = new DataCenterDeployment(1L);
        plan.setMigrationPlan(true);

        assertSame(destination, manager.planDeployment(profile, plan, new ExcludeList(), planner));

        verify(planner).plan(any(), org.mockito.ArgumentMatchers.same(plan), any());
        verifyNoInteractions(selection);
    }

    @Test
    public void previouslyStartedVmKeepsItsExistingPlacementBehavior() throws Exception {
        DeploymentPlanner planner = readyPlanner();
        when(vm.getLastHostId()).thenReturn(321L);
        when(profile.getParameter(VirtualMachineProfile.Param.ConsiderLastHost)).thenReturn(Boolean.FALSE.toString());
        DeployDestination destination = destination(host32);
        when(planner.plan(any(), any(), any())).thenReturn(destination);
        DataCenterDeployment plan = new DataCenterDeployment(1L);

        assertSame(destination, manager.planDeployment(profile, plan, new ExcludeList(), planner));

        verify(planner).plan(any(), org.mockito.ArgumentMatchers.same(plan), any());
        verifyNoInteractions(selection);
    }

    private DeploymentPlan constrain(DeploymentPlan plan, ExcludeList avoids, StoragePoolVO... selected) throws Exception {
        return manager.constrainDeploymentToSelectedStorage(profile, plan, avoids, List.of(selected));
    }

    private HostVO host(long id, long cluster) {
        HostVO host = mock(HostVO.class);
        when(host.getId()).thenReturn(id);
        when(host.getName()).thenReturn("host-" + id);
        when(host.getDataCenterId()).thenReturn(1L);
        when(host.getPodId()).thenReturn(1L);
        when(host.getClusterId()).thenReturn(cluster);
        when(host.getType()).thenReturn(Host.Type.Routing);
        when(host.getStatus()).thenReturn(Status.Up);
        when(host.getResourceState()).thenReturn(ResourceState.Enabled);
        return host;
    }

    private StoragePoolVO pool(long id, String name, ScopeType scope, Long cluster) {
        StoragePoolVO pool = mock(StoragePoolVO.class);
        when(pool.getId()).thenReturn(id);
        when(pool.getName()).thenReturn(name);
        when(pool.getUuid()).thenReturn("pool-" + id);
        when(pool.getDataCenterId()).thenReturn(1L);
        when(pool.getScope()).thenReturn(scope);
        when(pool.getClusterId()).thenReturn(cluster);
        return pool;
    }

    private DeployDestination destination(Host host) {
        DeployDestination destination = mock(DeployDestination.class);
        when(destination.getHost()).thenReturn(host);
        return destination;
    }

    private DeploymentPlanner readyPlanner() {
        ServiceOffering offering = mock(ServiceOffering.class);
        when(offering.getCpu()).thenReturn(1);
        when(offering.getSpeed()).thenReturn(1000);
        when(offering.getRamSize()).thenReturn(1024);
        when(profile.getServiceOffering()).thenReturn(offering);
        VirtualMachineTemplate template = mock(VirtualMachineTemplate.class);
        when(template.getArch()).thenReturn(CPU.CPUArch.amd64);
        when(profile.getTemplate()).thenReturn(template);
        DataCenterDao zones = mock(DataCenterDao.class);
        DataCenterVO zone = mock(DataCenterVO.class);
        when(zone.getId()).thenReturn(1L);
        when(zones.findById(anyLong())).thenReturn(zone);
        ReflectionTestUtils.setField(manager, "_dcDao", zones);
        ReflectionTestUtils.setField(manager, "_podDao", mock(HostPodDao.class));
        ReflectionTestUtils.setField(manager, "_clusterDao", mock(ClusterDao.class));
        doNothing().when(manager).avoidDisabledResources(any(), any(), any());
        doReturn(true).when(manager).checkIfHostFitsPlannerUsage(any(), any());
        DeploymentPlanner planner = mock(DeploymentPlanner.class);
        when(planner.canHandle(any(), any(), any())).thenReturn(true);
        return planner;
    }
}
