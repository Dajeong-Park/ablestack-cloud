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

package com.cloud.hypervisor.kvm.resource.wrapper;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;

import org.apache.cloudstack.command.VmMigrationControlAnswer;
import org.apache.cloudstack.command.VmMigrationControlCommand;
import org.libvirt.Domain;
import org.libvirt.DomainInfo.DomainState;
import org.libvirt.DomainJobInfo;
import org.libvirt.LibvirtException;

import com.cloud.agent.api.Answer;
import com.cloud.agent.api.MigrateCommand;
import com.cloud.hypervisor.kvm.resource.LibvirtComputingResource;
import com.cloud.resource.CommandWrapper;
import com.cloud.resource.ResourceWrapper;

@ResourceWrapper(handles = VmMigrationControlCommand.class)
public class LibvirtVmMigrationControlWrapper extends CommandWrapper<VmMigrationControlCommand, Answer, LibvirtComputingResource> {
    private static final int UNBOUNDED_MIGRATION_JOB = 2;
    private static final Map<String, ActiveMigration> MIGRATIONS = new ConcurrentHashMap<>();

    private static final class ActiveMigration {
        private final String name;
        private final String uuid;
        private final boolean verifiedStorageRollback;
        private final Future<Domain> worker;

        private ActiveMigration(MigrateCommand command, Future<Domain> worker) {
            this.name = command.getVmName();
            this.uuid = command.getVirtualMachine().getUuid();
            this.verifiedStorageRollback = command.isSourceStorageCleanupDeferred();
            this.worker = worker;
        }
    }

    static void attach(MigrateCommand command, Future<Domain> worker) {
        if (command.getOperationId() != null) {
            MIGRATIONS.put(command.getOperationId(), new ActiveMigration(command, worker));
        }
    }

    static void detach(MigrateCommand command) {
        if (command.getOperationId() != null) {
            MIGRATIONS.remove(command.getOperationId());
        }
    }

    @Override
    public Answer execute(VmMigrationControlCommand command, LibvirtComputingResource resource) {
        ActiveMigration active = command.getOperationId() == null ? null : MIGRATIONS.get(command.getOperationId());
        if (active == null || active.worker.isDone() || !active.name.equals(command.getInstanceName())
                || !active.uuid.equals(command.getVmUuid())) {
            return new VmMigrationControlAnswer(command, false, false, null);
        }

        Domain domain = null;
        try {
            domain = resource.getLibvirtUtilitiesHelper().getConnectionByVmName(active.name).domainLookupByName(active.name);
            if (!active.uuid.equals(domain.getUUIDString())) {
                return new VmMigrationControlAnswer(command, false, false, null);
            }
            DomainJobInfo job = domain.getJobInfo();
            if (job.getType() != UNBOUNDED_MIGRATION_JOB || active.worker.isDone()) {
                return new VmMigrationControlAnswer(command, false, false, null);
            }
            long total = job.getDataTotal();
            long remaining = job.getDataRemaining();
            Integer percent = total > 0 && remaining >= 0 && remaining <= total
                    ? Math.min(99, (int) (100.0 * (total - remaining) / total)) : null;
            boolean cancelable = active.verifiedStorageRollback && remaining > 0
                    && domain.getInfo().state == DomainState.VIR_DOMAIN_RUNNING && !active.worker.isDone();
            if (command.isCancel()) {
                if (!cancelable) {
                    return new VmMigrationControlAnswer(command, false, false, percent);
                }
                domain.abortJob();
                return new VmMigrationControlAnswer(command, true, false, percent);
            }
            return new VmMigrationControlAnswer(command, true, cancelable, percent);
        } catch (LibvirtException e) {
            // The job may have completed between observation and command delivery.
            logger.debug("VM migration control can no longer confirm the source job for {}", command.getOperationId(), e);
            return new VmMigrationControlAnswer(command, false, false, null);
        } finally {
            if (domain != null) {
                try {
                    domain.free();
                } catch (LibvirtException e) {
                    logger.debug("Unable to release migration control domain reference", e);
                }
            }
        }
    }
}
