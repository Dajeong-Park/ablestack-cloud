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

package org.apache.cloudstack.vm;

import java.util.Objects;

import org.apache.cloudstack.api.ImportWorkspaceCommand;
import org.apache.cloudstack.api.command.admin.vm.ImportUnmanagedInstanceCmd;
import org.apache.cloudstack.api.command.admin.vm.ImportVmCmd;
import org.apache.cloudstack.api.command.admin.vm.UnmanageVMInstanceCmd;
import org.apache.cloudstack.api.command.admin.volume.ImportVolumeCmd;
import org.apache.cloudstack.api.command.admin.volume.UnmanageVolumeCmd;
import org.apache.cloudstack.framework.jobs.AsyncJob;
import org.apache.cloudstack.framework.jobs.dao.AsyncJobDao;
import org.apache.cloudstack.framework.jobs.impl.AsyncJobVO;
import org.apache.cloudstack.api.ApiConstants;
import org.apache.cloudstack.api.ApiServerService.AsyncCmdResult;
import org.apache.cloudstack.api.BaseAsyncCmd;
import org.apache.commons.codec.digest.DigestUtils;
import org.apache.commons.lang3.StringUtils;

import com.cloud.dc.dao.ClusterDao;
import com.cloud.exception.InvalidParameterValueException;
import com.cloud.exception.PermissionDeniedException;
import com.cloud.host.HostVO;
import com.cloud.host.dao.HostDao;
import com.cloud.storage.StoragePool;
import com.cloud.storage.Volume;
import org.apache.cloudstack.storage.datastore.db.PrimaryDataStoreDao;
import com.cloud.storage.dao.VolumeDao;
import com.cloud.user.Account;
import com.cloud.utils.db.GlobalLock;
import com.cloud.utils.exception.CloudRuntimeException;
import com.cloud.vm.UserVmVO;
import com.cloud.vm.dao.UserVmDao;
import com.google.gson.Gson;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

import javax.inject.Inject;

public class ImportWorkspaceOperations {
    private static final Set<String> EXCLUDED = Set.of("response", "sessionkey", "apikey", "signature",
            "signatureversion", "expires", "customjobid", "httpmethod");

    @Inject private ImportWorkspaceHistory history;
    @Inject private AsyncJobDao jobs;
    @Inject private ClusterDao clusters;
    @Inject private PrimaryDataStoreDao pools;
    @Inject private UserVmDao vms;
    @Inject private VolumeDao volumes;
    @Inject private HostDao hosts;

    private static final Set<Class<?>> COMMANDS = Set.of(ImportVmCmd.class, ImportUnmanagedInstanceCmd.class,
            ImportVolumeCmd.class, UnmanageVolumeCmd.class, UnmanageVMInstanceCmd.class);

    public static boolean tracks(BaseAsyncCmd command, Map<String, String> params) {
        return COMMANDS.contains(command.getClass()) && StringUtils.isNotBlank(params.get(ImportWorkspaceCommand.OPERATION));
    }

    @FunctionalInterface
    public interface Submission {
        AsyncCmdResult submit() throws Exception;
    }

    public AsyncCmdResult submit(BaseAsyncCmd cmd, Map<String, String> params, long user, Account caller,
            Submission submission) throws Exception {
        String requestId = params.get(ApiConstants.CUSTOM_JOB_ID);
        if (!validUuid(requestId)) {
            throw new InvalidParameterValueException("An import workspace request requires a canonical customjobid");
        }
        String fingerprint = fingerprint(cmd, params);
        GlobalLock lock = GlobalLock.getInternLock("import-workspace-" + requestId);
        boolean acquired = false;
        try {
            acquired = lock.lock(30);
            if (!acquired) {
                throw new CloudRuntimeException("The import request is being submitted. Retry with the same request ID.");
            }
            ImportWorkspaceHistory.Request existing = history.findRequest(requestId);
            AsyncJobVO job = jobs.findByUuidIncludingRemoved(requestId);
            if (existing != null) {
                if (existing.callerId() != caller.getId() || existing.userId() != user) {
                    throw new PermissionDeniedException("The import request belongs to another caller");
                }
                if (!Objects.equals(existing.fingerprint(), fingerprint)) {
                    throw new InvalidParameterValueException("The import request ID belongs to a different specification");
                }
                if (job != null && job.getAccountId() == caller.getId() && job.getUserId() == user) {
                    return new AsyncCmdResult(null, null, cmd, job.getId());
                }
                if (job != null || !"Queued".equals(existing.status())) {
                    throw new InvalidParameterValueException("The import request was already accepted");
                }
            } else if (job != null) {
                throw new InvalidParameterValueException("The import request ID is in use");
            }
            params.put("ctxImportWorkspaceRequestHash", fingerprint);
            return submission.submit();
        } finally {
            if (acquired) {
                lock.unlock();
            }
            lock.releaseRef();
        }
    }

    public void reserve(ImportWorkspaceCommand cmd, String fingerprint, long user, long caller) {
        String requested = cmd.getImportOperation();
        long owner = cmd.getEntityOwnerId();
        if (cmd instanceof ImportVmCmd) {
            ImportVmCmd vm = (ImportVmCmd) cmd;
            boolean image = StringUtils.isNotBlank(vm.getDiskPath());
            requireOperation(requested, image ? "image" : "kvm");
            history.reserve(cmd.getInjectedJobId(), requested, user, caller, owner, vm.getZoneId(),
                    image ? fileName(vm.getDiskPath()) : vm.getName(), target(vm), StringUtils.defaultIfBlank(vm.getHostIp(), vm.getHost()), hostName(vm.getHostId()), null, fingerprint);
        } else if (cmd instanceof ImportUnmanagedInstanceCmd) {
            ImportUnmanagedInstanceCmd vm = (ImportUnmanagedInstanceCmd) cmd;
            requireOperation(requested, "kvm", "manage-vm");
            history.reserve(cmd.getInjectedJobId(), requested, user, caller, owner, clusters.findById(vm.getClusterId()).getDataCenterId(),
                    vm.getName(), target(vm), null, null, null, fingerprint);
        } else if (cmd instanceof ImportVolumeCmd) {
            ImportVolumeCmd volume = (ImportVolumeCmd) cmd;
            requireOperation(requested, "volume");
            StoragePool pool = pools.findById(volume.getStorageId());
            history.reserve(cmd.getInjectedJobId(), requested, user, caller, owner, pool.getDataCenterId(),
                    fileName(volume.getPath()), StringUtils.defaultIfBlank(volume.getName(), fileName(volume.getPath())),
                    null, null, null, fingerprint);
        } else if (cmd instanceof UnmanageVMInstanceCmd) {
            requireOperation(requested, "unmanage-vm");
            UserVmVO vm = vms.findById(((UnmanageVMInstanceCmd) cmd).getVmId());
            history.reserve(cmd.getInjectedJobId(), requested, user, caller, owner, vm.getDataCenterId(),
                    StringUtils.defaultIfBlank(vm.getDisplayName(), vm.getName()), null, hostName(vm.getHostId()), null, vm.getUuid(), fingerprint);
        } else if (cmd instanceof UnmanageVolumeCmd) {
            requireOperation(requested, "unmanage-volume");
            Volume volume = volumes.findById(((UnmanageVolumeCmd) cmd).getVolumeId());
            history.reserve(cmd.getInjectedJobId(), requested, user, caller, owner, volume.getDataCenterId(),
                    volume.getName(), null, null, null, volume.getUuid(), fingerprint);
        }
    }

    public void complete(AsyncJob job) {
        if (job.getStatus().done() && validUuid(job.getUuid()) && COMMANDS.stream().anyMatch(c -> c.getName().equals(job.getCmd()))) {
            history.complete(job);
        }
    }

    public void accepted(String requestUuid) {
        history.accepted(requestUuid);
    }

    public void rejected(String requestUuid) {
        history.rejected(requestUuid);
    }

    private static void requireOperation(String requested, String... allowed) {
        if (!Set.of(allowed).contains(requested)) {
            throw new InvalidParameterValueException("Import workspace operation does not match this command");
        }
    }

    private static String target(ImportUnmanagedInstanceCmd vm) {
        return StringUtils.defaultIfBlank(vm.getDisplayName(), vm.getName());
    }

    private String hostName(Long id) {
        HostVO host = id == null ? null : hosts.findById(id);
        return host == null ? null : host.getName();
    }

    private static String fileName(String path) {
        return StringUtils.substringAfterLast("/" + path, "/");
    }

    static boolean validUuid(String id) {
        try {
            return id != null && UUID.fromString(id).toString().equals(id);
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private static String fingerprint(BaseAsyncCmd cmd, Map<String, String> params) {
        Map<String, String> stable = new TreeMap<>();
        params.forEach((key, value) -> {
            if (!EXCLUDED.contains(key) && !key.startsWith("ctx") && !key.toLowerCase(java.util.Locale.ROOT).contains("password")) {
                stable.put(key, value);
            }
        });
        return DigestUtils.sha256Hex(cmd.getClass().getName() + new Gson().toJson(stable));
    }
}
