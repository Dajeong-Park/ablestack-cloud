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
package com.cloud.vm;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Date;
import java.util.Objects;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import javax.inject.Inject;

import org.apache.cloudstack.framework.messagebus.MessageBus;
import org.apache.cloudstack.framework.messagebus.PublishScope;
import org.apache.cloudstack.utils.cache.LazyCache;
import org.apache.commons.collections.CollectionUtils;
import org.apache.commons.collections.MapUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.cloud.agent.api.HostVmStateReportEntry;
import com.cloud.configuration.ManagementServiceConfiguration;
import com.cloud.ftctl.FtctlProtectionVO;
import com.cloud.ftctl.dao.FtctlProtectionDao;
import com.cloud.host.Host;
import com.cloud.host.Status;
import com.cloud.host.HostVO;
import com.cloud.host.dao.HostDao;
import com.cloud.utils.DateUtil;
import com.cloud.vm.dao.VMInstanceDao;
import com.cloud.vm.dao.VMInstanceDetailsDao;

public class VirtualMachinePowerStateSyncImpl implements VirtualMachinePowerStateSync {
    protected Logger logger = LogManager.getLogger(getClass());

    @Inject MessageBus _messageBus;
    @Inject VMInstanceDao _instanceDao;
    @Inject VMInstanceDetailsDao detailsDao;
    @Inject FtctlProtectionDao protectionDao;
    @Inject HostDao hostDao;
    @Inject ManagementServiceConfiguration mgmtServiceConf;

    private LazyCache<Long, VMInstanceVO> vmCache;
    private LazyCache<Long, HostVO> hostCache;

    public VirtualMachinePowerStateSyncImpl() {
        vmCache = new LazyCache<>(16, 10, this::getVmFromId);
        hostCache = new LazyCache<>(16, 10, this::getHostFromId);
    }

    @Override
    public void resetHostSyncState(Host host) {
        logger.info("Reset VM power state sync for host: {}", host);
        _instanceDao.resetHostPowerStateTracking(host.getId());
    }

    @Override
    public void processHostVmStateReport(long hostId, Map<String, HostVmStateReportEntry> report) {
        logger.debug("Process host VM state report. host: {}", hostCache.get(hostId));
        Map<Long, VirtualMachine.PowerState> translatedInfo = convertVmStateReport(report);
        processReport(hostId, translatedInfo, false);
    }

    @Override
    public void processHostVmStatePingReport(long hostId, Map<String, HostVmStateReportEntry> report, boolean force) {
        logger.debug("Process host VM state report from ping process. host: {}", hostCache.get(hostId));
        Map<Long, VirtualMachine.PowerState> translatedInfo = convertVmStateReport(report);
        processReport(hostId, translatedInfo, force);
    }

    protected void updateAndPublishVmPowerStates(long hostId, Map<Long, VirtualMachine.PowerState> instancePowerStates,
               Date updateTime) {
        if (instancePowerStates.isEmpty()) {
            return;
        }
        Set<Long> vmIds = instancePowerStates.keySet();
        Map<Long, VirtualMachine.PowerState> notUpdated =
                _instanceDao.updatePowerState(instancePowerStates, hostId, updateTime);
        if (notUpdated.size() > vmIds.size()) {
            return;
        }
        for (Long vmId : vmIds) {
            if (MapUtils.isEmpty(notUpdated) || !notUpdated.containsKey(vmId)) {
                logger.debug("VM state report is updated. {}, {}, power state: {}",
                        () -> hostCache.get(hostId), () -> vmCache.get(vmId), () -> instancePowerStates.get(vmId));
                _messageBus.publish(null, VirtualMachineManager.Topics.VM_POWER_STATE,
                        PublishScope.GLOBAL, vmId);
                continue;
            }
            logger.trace("VM power state does not change, skip DB writing. {}", () -> vmCache.get(vmId));
        }
    }

    private List<VMInstanceVO> filterOutdatedFromMissingVmReport(List<VMInstanceVO> vmsThatAreMissingReport) {
        List<Long> outdatedVms = vmsThatAreMissingReport.stream()
                .filter(v -> !_instanceDao.isPowerStateUpToDate(v))
                .map(VMInstanceVO::getId)
                .collect(Collectors.toList());
        if (CollectionUtils.isEmpty(outdatedVms)) {
            return vmsThatAreMissingReport;
        }
        _instanceDao.resetVmPowerStateTracking(outdatedVms);
        return vmsThatAreMissingReport.stream()
                .filter(v -> !outdatedVms.contains(v.getId()))
                .collect(Collectors.toList());
    }

    private String detail(long id, String key) {
        VMInstanceDetailVO row = detailsDao.findDetail(id, key);
        return row == null ? null : row.getValue();
    }

    // A completed protection can retain its lifecycle/HA guard for months. Only
    // suppress absence in this particular cold registration, never explicit OFF.
    boolean deferFtAbsence(long hostId, VMInstanceVO candidate, Instant now) {
        if (candidate.getState() != VirtualMachine.State.Running || candidate.getType() != VirtualMachine.Type.User
                || !Objects.equals(candidate.getHostId(), hostId)) {
            return false;
        }
        long id = candidate.getId();
        String token = detail(id, "ftctl.registration.window");
        if (token == null) {
            return false;
        }
        String started = detail(id, "ftctl.lifecycle.guard.started");
        if (started == null || !"ft-cloud-managed-protecting".equals(detail(id, "ftctl.lifecycle.guard"))
                || !Long.toString(hostId).equals(detail(id, "ftctl.lifecycle.guard.primary.host.id"))
                || detail(id, "ftctl.last.protected.generation") != null) {
            return false;
        }
        Instant start;
        try {
            start = Instant.parse(started);
        } catch (DateTimeParseException invalid) {
            return false;
        }
        if (start.isAfter(now) || !start.isAfter(now.minusSeconds(900))) {
            return false;
        }
        FtctlProtectionVO pair = protectionDao.findActiveByPrimaryVmId(id);
        if (pair == null || pair.getPrimaryVmId() != id || pair.getRemoved() != null
                || !"ft".equalsIgnoreCase(pair.getMode()) || !"cloud-managed".equalsIgnoreCase(pair.getProvisioningBackend())
                || !"Ready".equalsIgnoreCase(pair.getProvisioningState()) || pair.getSecondaryVmId() == null
                || pair.getPeerHostId() == null || pair.getPeerHostId().equals(hostId)
                || !token.equals(pair.getUuid() + ":" + candidate.getUuid() + ":" + hostId + ":" + pair.getPeerHostId() + ":" + started)
                || "error".equalsIgnoreCase(pair.getProtectionState()) || "failed".equalsIgnoreCase(pair.getTransportState())
                || "colo_running".equalsIgnoreCase(pair.getProtectionState()) || "failed_over".equalsIgnoreCase(pair.getProtectionState())
                || (pair.getFencingState() != null && !"clear".equalsIgnoreCase(pair.getFencingState()))) {
            return false;
        }
        HostVO host = hostDao.findById(hostId);
        VMInstanceVO current = _instanceDao.findById(id);
        if (host == null || host.getStatus() != Status.Up || current == null || current.getState() != VirtualMachine.State.Running
                || !Objects.equals(current.getHostId(), hostId) || !Objects.equals(current.getUuid(), candidate.getUuid())
                || !token.equals(detail(id, "ftctl.registration.window"))) {
            return false;
        }
        logger.info("FT registration defers PowerReportMissing vm={} host={} pair={} started={} until={}",
                candidate.getUuid(), hostId, pair.getUuid(), start, start.plusSeconds(900));
        return true;
    }

    private void processMissingVmReport(long hostId, Set<Long> vmIds, boolean force) {
        // any state outdates should be checked against the time before this list was retrieved
        Date startTime = DateUtil.currentGMTTime();
        // for all running/stopping VMs, we provide monitoring of missing report
        List<VMInstanceVO> vmsThatAreMissingReport = _instanceDao.findByHostInStatesExcluding(hostId, vmIds,
                VirtualMachine.State.Running, VirtualMachine.State.Stopping, VirtualMachine.State.Starting);
        // here we need to be wary of out of band migration as opposed to other, more unexpected state changes
        if (vmsThatAreMissingReport.isEmpty()) {
            return;
        }
        Date currentTime = DateUtil.currentGMTTime();
        logger.debug("Run missing VM report. current time: {}", currentTime.getTime());
        if (!force) {
            vmsThatAreMissingReport = filterOutdatedFromMissingVmReport(vmsThatAreMissingReport);
        }

        // 2 times of sync-update interval for graceful period
        long milliSecondsGracefulPeriod = mgmtServiceConf.getPingInterval() * 2000L;
        Map<Long, VirtualMachine.PowerState> instancePowerStates = new HashMap<>();
        for (VMInstanceVO instance : vmsThatAreMissingReport) {
            Date vmStateUpdateTime = instance.getPowerStateUpdateTime();
            if (vmStateUpdateTime == null) {
                logger.warn("VM power state update time is null, falling back to update time for {}", instance);
                vmStateUpdateTime = instance.getUpdateTime();
                if (vmStateUpdateTime == null) {
                    logger.warn("VM update time is null, falling back to creation time for {}", instance);
                    vmStateUpdateTime = instance.getCreated();
                }
            }
            logger.debug("Detected missing VM. host: {}, vm id: {}({}), power state: {}, last state update: {}",
                    hostId,
                    instance.getId(),
                    instance.getUuid(),
                    VirtualMachine.PowerState.PowerReportMissing,
                    DateUtil.getOutputString(vmStateUpdateTime));
            long milliSecondsSinceLastStateUpdate = currentTime.getTime() - vmStateUpdateTime.getTime();
            if (force || (milliSecondsSinceLastStateUpdate > milliSecondsGracefulPeriod)) {
                logger.debug("vm id: {} - time since last state update({} ms) has passed graceful period",
                        instance.getId(), milliSecondsSinceLastStateUpdate);
                // this is where a race condition might have happened if we don't re-fetch the instance;
                // between the startime of this job and the currentTime of this missing-branch
                // an update might have occurred that we should not override in case of out of band migration
                // Leave the last observation untouched so the next report retries
                // normally after completion, management restart or lease expiry.
                if (!deferFtAbsence(hostId, instance, Instant.now())) {
                    instancePowerStates.put(instance.getId(), VirtualMachine.PowerState.PowerReportMissing);
                }
            } else {
                logger.debug("vm id: {} - time since last state update({} ms) has not passed graceful period ({} ms) yet",
                        instance.getId(), milliSecondsSinceLastStateUpdate, milliSecondsGracefulPeriod);
            }
        }
        updateAndPublishVmPowerStates(hostId, instancePowerStates, startTime);
    }

    private void processReport(long hostId, Map<Long, VirtualMachine.PowerState> translatedInfo, boolean force) {
        logger.debug("Process VM state report. {}, number of records in report: {}. VMs: [{}]",
                () -> hostCache.get(hostId),
                translatedInfo::size,
                () -> translatedInfo.entrySet().stream().map(entry -> entry.getKey() + ":" + entry.getValue())
                        .collect(Collectors.joining(", ")) + "]");
        updateAndPublishVmPowerStates(hostId, translatedInfo, DateUtil.currentGMTTime());

        processMissingVmReport(hostId, translatedInfo.keySet(), force);

        logger.debug("Done with process of VM state report. host: {}", () -> hostCache.get(hostId));
    }

    public Map<Long, VirtualMachine.PowerState> convertVmStateReport(Map<String, HostVmStateReportEntry> states) {
        final HashMap<Long, VirtualMachine.PowerState> map = new HashMap<>();
        if (MapUtils.isEmpty(states)) {
            return map;
        }
        Map<String, Long> nameIdMap = _instanceDao.getNameIdMapForVmInstanceNames(states.keySet());
        for (Map.Entry<String, HostVmStateReportEntry> entry : states.entrySet()) {
            Long id = nameIdMap.get(entry.getKey());
            if (id != null) {
                map.put(id, entry.getValue().getState());
            } else {
                logger.debug("Unable to find matched VM in CloudStack DB. name: {} powerstate: {}", entry.getKey(), entry.getValue());
            }
        }
        return map;
    }

    protected VMInstanceVO getVmFromId(long vmId) {
        return _instanceDao.findById(vmId);
    }

    protected HostVO getHostFromId(long hostId) {
        return hostDao.findById(hostId);
    }
}
