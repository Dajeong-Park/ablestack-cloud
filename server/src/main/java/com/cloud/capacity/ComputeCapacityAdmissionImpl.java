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

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;

import javax.inject.Inject;

import com.cloud.agent.api.PhysicalHostCapacity;
import com.cloud.capacity.CapacityReservationCoordinator.Budget;
import com.cloud.capacity.CapacityReservationCoordinator.Decision;
import com.cloud.capacity.CapacityReservationCoordinator.Outcome;
import com.cloud.capacity.dao.CapacityDao;
import com.cloud.host.Host;
import com.cloud.host.HostVO;
import com.cloud.host.Status;
import com.cloud.host.dao.HostDao;
import com.cloud.resource.ResourceState;
import com.cloud.server.CapacitySample;
import com.cloud.server.CapacitySample.State;
import com.cloud.server.StatsCollector;
import com.cloud.vm.VirtualMachine;
import com.cloud.vm.VirtualMachineProfile;

public class ComputeCapacityAdmissionImpl implements ComputeCapacityAdmission {
    private static final long MEBIBYTE = 1_048_576;
    private static final long MIN_VM_OVERHEAD = 256 * MEBIBYTE;

    @Inject private HostDao hosts;
    @Inject private CapacityDao capacities;
    @Inject private CapacityManager capacityManager;
    @Inject private CapacityReservationCoordinator reservations;

    @Override
    public String check(VirtualMachineProfile profile, Host host, String requestId) {
        return evaluate(profile, host, requestId, false);
    }

    @Override
    public String reserve(VirtualMachineProfile profile, Host host, String requestId) {
        return evaluate(profile, host, requestId, true);
    }

    @Override
    public void complete(String requestId) {
        reservations.settle(requestId, Outcome.SUCCEEDED);
    }

    @Override
    public void cancel(String requestId) {
        reservations.settle(requestId, Outcome.NO_RESOURCE_CONSUMED);
    }

    private String evaluate(VirtualMachineProfile profile, Host target, String requestId, boolean reserve) {
        if (!isMeasured(profile)) {
            return null;
        }
        HostVO host = hosts.findById(target.getId());
        if (!eligible(host) || host.getClusterId() == null) {
            return "CAPACITY_ADMISSION_HOST_UNAVAILABLE";
        }
        var offering = profile.getServiceOffering();
        if (!capacityManager.checkIfHostHasCpuCapability(host, offering.getCpu(), offering.getSpeed())) {
            return "CAPACITY_ADMISSION_CPU_INCOMPATIBLE";
        }

        StatsCollector collector = StatsCollector.getInstance();
        if (collector == null) {
            return "CAPACITY_ADMISSION_SAMPLE_MISSING";
        }
        long now = System.currentTimeMillis();
        long requestedCpu = (long) offering.getCpu() * offering.getSpeed();
        long guestMemory = (long) offering.getRamSize() * MEBIBYTE;
        long requestedMemory = guestMemory + Math.max(MIN_VM_OVERHEAD, guestMemory / 50);
        CapacitySample<PhysicalHostCapacity> sample = collector.getHostCapacitySample(host.getId());
        State state = sampleState(sample, host, collector, now);
        if (state != State.READY) {
            collector.refreshHostCapacity(host.getId());
            return "CAPACITY_ADMISSION_SAMPLE_" + state;
        }
        Usage hostUsage = getUsage(profile.getVirtualMachine(), host, sample, guestMemory);
        if (hostUsage == null) {
            return "CAPACITY_ADMISSION_SAMPLE_MISSING";
        }

        long clusterId = host.getClusterId();
        Usage cluster = new Usage();
        cluster.add(hostUsage);
        for (HostVO member : hosts.findByClusterId(clusterId, Host.Type.Routing)) {
            if (!eligible(member) || member.getId() == host.getId() || member.getHypervisorType() != host.getHypervisorType()) {
                continue;
            }
            CapacitySample<PhysicalHostCapacity> memberSample = collector.getHostCapacitySample(member.getId());
            if (sampleState(memberSample, member, collector, now) == State.READY) {
                Usage usage = getUsage(profile.getVirtualMachine(), member, memberSample, guestMemory);
                if (usage != null) {
                    cluster.add(usage);
                }
            } else {
                collector.refreshHostCapacity(member.getId());
            }
        }

        double hostCpuLimit = CapacityAdmissionPolicy.HOST_CPU_LIMIT.value();
        double hostMemoryLimit = CapacityAdmissionPolicy.HOST_MEMORY_LIMIT.value();
        double clusterCpuLimit = CapacityAdmissionPolicy.CLUSTER_CPU_LIMIT.valueIn(clusterId);
        double clusterMemoryLimit = CapacityAdmissionPolicy.CLUSTER_MEMORY_LIMIT.valueIn(clusterId);
        List<Budget> budgets = List.of(
                new Budget("host/" + host.getId() + "/cpu", limit(hostUsage.totalCpu, hostCpuLimit), hostUsage.usedCpu,
                        requestedCpu, hostUsage.cpuObservedAt),
                new Budget("host/" + host.getId() + "/memory", limit(hostUsage.totalMemory, hostMemoryLimit), hostUsage.usedMemory,
                        requestedMemory, hostUsage.memoryObservedAt),
                new Budget("cluster/" + clusterId + "/cpu", limit(cluster.totalCpu, clusterCpuLimit), cluster.usedCpu,
                        requestedCpu, cluster.cpuObservedAt),
                new Budget("cluster/" + clusterId + "/memory", limit(cluster.totalMemory, clusterMemoryLimit), cluster.usedMemory,
                        requestedMemory, cluster.memoryObservedAt));
        String policyVersion = "actual:" + hostCpuLimit + ":" + hostMemoryLimit + ":" + clusterCpuLimit + ":" + clusterMemoryLimit;
        Decision decision = reserve ? reservations.reserve(requestId, policyVersion, budgets) : reservations.check(requestId, budgets);
        if (decision.isAllowed()) {
            return null;
        }
        String scope = decision.getRejectedScope();
        String kind = scope.startsWith("cluster/") ? "CLUSTER" : "HOST";
        String dimension = scope.endsWith("/cpu") ? "CPU_MHZ" : "MEMORY_BYTES";
        return "CAPACITY_ADMISSION_" + kind + "_" + dimension + ": required " + decision.getRequested() +
                ", available " + decision.getAvailable();
    }

    private static boolean eligible(Host host) {
        return host != null && host.getStatus() == Status.Up && host.getResourceState() == ResourceState.Enabled;
    }

    private static State sampleState(CapacitySample<PhysicalHostCapacity> sample, Host host, StatsCollector collector, long now) {
        Date disconnected = host.getDisconnectedOn();
        return sample == null ? State.MISSING : sample.state(now, collector.getHostCapacitySampleMaxAge(),
                disconnected == null ? 0 : disconnected.getTime());
    }

    private Usage getUsage(VirtualMachine vm, Host host, CapacitySample<PhysicalHostCapacity> sample, long requestMemory) {
        PhysicalHostCapacity physical = sample.getMeasurement();
        if (host.getSpeed() == null || host.getSpeed() <= 0) {
            return null;
        }
        Usage usage = new Usage();
        usage.totalCpu = Math.multiplyExact(physical.getOnlineCpuCount(), host.getSpeed());
        usage.usedCpu = (long) Math.ceil(usage.totalCpu * physical.getCpuBusyFraction());
        usage.totalMemory = physical.getMemoryTotalBytes();
        usage.usedMemory = usage.totalMemory - physical.getMemoryAvailableBytes();

        // Without resident memory per guarantee, keep the managed VM guarantees as a conservative floor.
        CapacityVO memory = capacities.findByHostIdType(host.getId(), Capacity.CAPACITY_TYPE_MEMORY);
        if (memory != null) {
            long committed = memory.getUsedCapacity();
            if (vm.getState() == VirtualMachine.State.Starting && Long.valueOf(host.getId()).equals(vm.getHostId())) {
                committed = Math.max(0, committed - requestMemory);
            }
            usage.usedMemory = Math.max(usage.usedMemory, committed);
        }
        usage.memoryObservedAt = sample.getObservedAt();
        usage.cpuObservedAt = Math.max(1, usage.memoryObservedAt - physical.getCpuWindowMillis());
        return usage;
    }

    static long limit(long total, double fraction) {
        return BigDecimal.valueOf(total).multiply(BigDecimal.valueOf(fraction)).setScale(0, java.math.RoundingMode.DOWN).longValueExact();
    }

    private static final class Usage {
        private long totalCpu;
        private long usedCpu;
        private long totalMemory;
        private long usedMemory;
        private long cpuObservedAt = Long.MAX_VALUE;
        private long memoryObservedAt = Long.MAX_VALUE;

        private void add(Usage other) {
            totalCpu = Math.addExact(totalCpu, other.totalCpu);
            usedCpu = Math.addExact(usedCpu, other.usedCpu);
            totalMemory = Math.addExact(totalMemory, other.totalMemory);
            usedMemory = Math.addExact(usedMemory, other.usedMemory);
            cpuObservedAt = Math.min(cpuObservedAt, other.cpuObservedAt);
            memoryObservedAt = Math.min(memoryObservedAt, other.memoryObservedAt);
        }
    }
}
