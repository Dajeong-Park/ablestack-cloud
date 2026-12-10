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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import javax.inject.Inject;

import org.apache.cloudstack.storage.datastore.db.PrimaryDataStoreDao;

import com.cloud.agent.api.PhysicalStorageCapacity;
import com.cloud.capacity.CapacityReservationCoordinator.Budget;
import com.cloud.capacity.CapacityReservationCoordinator.Decision;
import com.cloud.capacity.CapacityReservationCoordinator.Outcome;
import com.cloud.hypervisor.Hypervisor.HypervisorType;
import com.cloud.server.CapacitySample;
import com.cloud.server.CapacitySample.State;
import com.cloud.server.StatsCollector;
import com.cloud.storage.Storage;
import com.cloud.storage.StoragePool;
import com.cloud.storage.StoragePoolStatus;
import com.cloud.storage.VMTemplateVO;
import com.cloud.storage.Volume;
import com.cloud.storage.VolumeVO;
import com.cloud.storage.dao.VMTemplateDao;
import com.cloud.storage.dao.VMTemplatePoolDao;
import com.cloud.storage.dao.VolumeDao;

public class StorageCapacityAdmissionImpl implements StorageCapacityAdmission {
    private static final long BOOT_WRITE_ALLOWANCE = 64L << 20;
    private static final long MIN_THIN_WRITE_ALLOWANCE = 256L << 20;

    @Inject private VolumeDao volumes;
    @Inject private PrimaryDataStoreDao pools;
    @Inject private VMTemplateDao templates;
    @Inject private VMTemplatePoolDao templatesOnPool;
    @Inject private CapacityReservationCoordinator reservations;

    @Override
    public boolean supports(StoragePool pool) {
        if (pool == null) {
            return false;
        }
        HypervisorType hypervisor = pool.getHypervisor();
        boolean mayBeKvm = hypervisor == null || hypervisor == HypervisorType.Any || hypervisor == HypervisorType.KVM;
        return mayBeKvm && CapacityAdmissionPolicy.supportsStorage(CapacityAdmissionPolicy.Operation.PREPARE_VOLUME,
                HypervisorType.KVM, pool.getPoolType(), pool.isManaged());
    }

    @Override
    public String check(StoragePool pool, long physicalDemand) {
        return evaluate("preview/pool/" + pool.getId(), Map.of(pool.getId(), physicalDemand), false);
    }

    @Override
    public String reserve(String operation, StoragePool pool, long physicalDemand) {
        return evaluate(operation, Map.of(pool.getId(), physicalDemand), true);
    }

    @Override
    public String reserveForVm(String operation, long vmId, Map<Volume, StoragePool> destinationPools, boolean starting) {
        Map<Long, StoragePool> assignedPools = new HashMap<>();
        if (destinationPools != null) {
            destinationPools.forEach((volume, pool) -> assignedPools.put(volume.getId(), pool));
        }
        Map<Long, Long> changes = new HashMap<>();
        Set<String> includedTemplates = new HashSet<>();
        for (VolumeVO volume : volumes.findUsableVolumesForInstance(vmId)) {
            StoragePool target = assignedPools.get(volume.getId());
            if (target == null && volume.getPoolId() != null) {
                target = pools.findById(volume.getPoolId());
            }
            if (!supports(target)) {
                continue;
            }
            boolean ready = volume.getState() == Volume.State.Ready && Objects.equals(volume.getPoolId(), target.getId());
            if (ready && !starting) {
                continue;
            }
            long added = volumeDemand(volume, target, starting);
            Long templateId = volume.getTemplateId();
            if (!ready && templateId != null && includedTemplates.add(target.getId() + "/" + templateId)) {
                added = Math.addExact(added, templateDemand(templateId, target.getId()));
            }
            changes.merge(target.getId(), added, Math::addExact);
        }
        return evaluate(operation, changes, true);
    }

    private long templateDemand(long templateId, long poolId) {
        if (templatesOnPool.findByPoolTemplate(poolId, templateId, null) != null) {
            return 0;
        }
        VMTemplateVO template = templates.findByIdIncludingRemoved(templateId);
        Long size = template == null ? null : template.getSize();
        return size == null ? 0 : Math.max(0, size);
    }

    public static long volumeDemand(VolumeVO volume, StoragePool pool, boolean starting) {
        long size = volume.getSize();
        if (volume.getState() == Volume.State.Ready && Objects.equals(volume.getPoolId(), pool.getId())) {
            return starting ? Math.min(BOOT_WRITE_ALLOWANCE, size) : 0;
        }
        if (volume.getProvisioningType() == Storage.ProvisioningType.THIN && volume.getTemplateId() == null &&
                volume.getPoolId() == null && volume.getState() == Volume.State.Allocated) {
            return Math.min(size, Math.max(MIN_THIN_WRITE_ALLOWANCE, size / 20));
        }
        return size;
    }

    private String evaluate(String operation, Map<Long, Long> changes, boolean reserve) {
        if (changes.isEmpty()) {
            return null;
        }
        StatsCollector collector = StatsCollector.getInstance();
        if (collector == null) {
            return "CAPACITY_ADMISSION_STORAGE_SAMPLE_MISSING";
        }
        List<Budget> budgets = new ArrayList<>();
        Map<String, BackendBudget> ceph = new HashMap<>();
        long now = System.currentTimeMillis();
        StringBuilder policy = new StringBuilder("actual-storage");
        for (Map.Entry<Long, Long> entry : new java.util.TreeMap<>(changes).entrySet()) {
            long poolId = entry.getKey();
            StoragePool pool = pools.findById(poolId);
            if (pool == null || pool.getStatus() != StoragePoolStatus.Up) {
                return "CAPACITY_ADMISSION_BACKEND_SPACE_UNAVAILABLE";
            }
            CapacitySample<PhysicalStorageCapacity> sample = collector.getPoolCapacitySample(poolId);
            State state = sample == null ? State.MISSING : sample.state(now, collector.getPoolCapacitySampleMaxAge(), 0);
            if (state != State.READY) {
                collector.refreshPoolCapacity(poolId);
                return "CAPACITY_ADMISSION_STORAGE_SAMPLE_" + state;
            }
            PhysicalStorageCapacity physical = sample.getMeasurement();
            if (!physical.isWritable() || physical.getWritableBytes() == 0) {
                return "CAPACITY_ADMISSION_BACKEND_SPACE_UNAVAILABLE";
            }
            double threshold = CapacityManager.StorageCapacityDisableThreshold.valueIn(poolId);
            long thresholdBytes = ComputeCapacityAdmissionImpl.limit(physical.getTotalBytes(), threshold);
            long safeTotal = Math.min(thresholdBytes, Math.addExact(physical.getUsedBytes(), physical.getWritableBytes()));
            policy.append(':').append(threshold);
            budgets.add(new Budget("pool/" + poolId, safeTotal, physical.getUsedBytes(), entry.getValue(), sample.getObservedAt()));
            if (physical.getSource() == PhysicalStorageCapacity.Source.CEPH) {
                ceph.computeIfAbsent(physical.getBackendIdentity(), ignored -> new BackendBudget())
                        .add(physical.getWritableBytes(), entry.getValue(), sample.getObservedAt());
            }
        }
        ceph.forEach((identity, budget) -> budgets.add(
                new Budget("backend/" + identity, budget.free, 0, budget.demand, budget.observedAt)));
        // The requested mode is captured by the operation. The DB keeps a bounded identifier for its threshold snapshot.
        String policyVersion = "actual-storage/" + Integer.toUnsignedString(policy.toString().hashCode(), 16);
        Decision decision = reserve ? reservations.reserve(operation, policyVersion, budgets) : reservations.check(operation, budgets);
        if (decision.isAllowed()) {
            return null;
        }
        String reason = decision.getRejectedScope().startsWith("backend/") ? "BACKEND_SPACE_UNAVAILABLE" : "POOL_STORAGE_BYTES";
        return "CAPACITY_ADMISSION_" + reason + ": required " + decision.getRequested() + ", available " + decision.getAvailable();
    }

    @Override
    public void complete(String operation) {
        reservations.settle(operation, Outcome.SUCCEEDED);
    }

    @Override
    public void cancel(String operation) {
        reservations.settle(operation, Outcome.NO_RESOURCE_CONSUMED);
    }

    private static final class BackendBudget {
        private long free = Long.MAX_VALUE;
        private long demand;
        private long observedAt = Long.MAX_VALUE;

        private void add(long capacity, long bytes, long timestamp) {
            free = Math.min(free, capacity);
            demand = Math.addExact(demand, bytes);
            observedAt = Math.min(observedAt, timestamp);
        }
    }
}
