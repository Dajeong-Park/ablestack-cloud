// Licensed to the Apache Software Foundation (ASF) under one
// or more contributor license agreements. See the NOTICE file
// distributed with this work for additional information
// regarding copyright ownership. The ASF licenses this file
// to you under the Apache License, Version 2.0 (the
// "License"); you may not use this file except in compliance
// with the License. You may obtain a copy of the License at
//
// http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing,
// software distributed under the License is distributed on an
// "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
// KIND, either express or implied. See the License for the
// specific language governing permissions and limitations
// under the License.
package com.cloud.hypervisor.kvm.resource.wrapper;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import com.cloud.agent.api.Answer;
import com.cloud.agent.api.to.DiskTO;
import com.cloud.hypervisor.kvm.resource.LibvirtComputingResource;
import com.cloud.hypervisor.kvm.storage.KVMStoragePoolManager;
import com.cloud.hypervisor.kvm.storage.KVMStorageProcessor;
import com.cloud.storage.Storage;
import com.cloud.storage.Volume;
import com.cloud.storage.VolumeAllocationPolicy;
import com.cloud.vm.VirtualMachine;
import com.cloud.vm.VmDetailConstants;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import org.apache.cloudstack.backup.AblestackBackupFrameworkUtils;
import org.apache.cloudstack.backup.AblestackCommvaultRestoreBackupCommand;
import org.apache.cloudstack.backup.AblestackNetBackupRestoreBackupCommand;
import org.apache.cloudstack.backup.AblestackRestoreBackupCommand;
import org.apache.cloudstack.backup.AblestackVeeamRestoreBackupCommand;
import org.apache.cloudstack.backup.BackupVolumeAllocation;
import org.apache.cloudstack.backup.ThirdPartyBackupRestore;
import org.apache.cloudstack.storage.command.AttachCommand;
import org.apache.cloudstack.storage.to.PrimaryDataStoreTO;
import org.apache.cloudstack.storage.to.VolumeObjectTO;
import org.apache.cloudstack.utils.qemu.QemuImg;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

@RunWith(Parameterized.class)
public class LibvirtExternalRestoreVolumeAttachmentTest {
    @Parameterized.Parameters(name = "{0}/{1}")
    public static Collection<Object[]> cases() {
        List<Object[]> cases = new ArrayList<>();
        for (String provider : List.of("commvault", "netbackup", "veeam")) {
            for (String route : List.of("staged", "allocated", "legacy")) { cases.add(new Object[]{provider, route}); }
        }
        return cases;
    }

    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private final String provider;
    private final String route;
    private AblestackRestoreBackupCommand command;
    private LibvirtComputingResource resource;
    private KVMStoragePoolManager pools;
    private final AtomicBoolean copied = new AtomicBoolean();

    public LibvirtExternalRestoreVolumeAttachmentTest(String provider, String route) {
        this.provider = provider;
        this.route = route;
    }

    @Before public void setup() throws Exception {
        Gson json = new Gson();
        Path directory = temporary.getRoot().toPath();
        Files.writeString(directory.resolve("data.qcow2"), "source fixture");
        JsonObject fixture = new JsonObject();
        fixture.addProperty("vmName", "target-vm");
        fixture.addProperty("vmState", "Running");
        fixture.addProperty("backupPath", directory.toString());
        fixture.addProperty("diskType", "datadisk");
        fixture.addProperty("restoreVolumeUUID", "source-data");
        fixture.addProperty("restoreJobId", "restore-fixture");
        fixture.add("backupVolumesUUIDs", json.toJsonTree(List.of("source-data")));
        fixture.add("backupFiles", json.toJsonTree(List.of("data.qcow2")));
        fixture.add("restoreVolumePaths", json.toJsonTree(List.of(directory.resolve("new-volume").toString())));
        PrimaryDataStoreTO store = new PrimaryDataStoreTO(mock(org.apache.cloudstack.engine.subsystem.api.storage.PrimaryDataStore.class));
        store.setUuid("pool-id"); store.setPoolType(Storage.StoragePoolType.SharedMountPoint); store.setPath(directory.toString());
        fixture.add("restoreVolumePools", json.toJsonTree(List.of(store)));
        fixture.add("restorePlan", json.toJsonTree(AblestackBackupFrameworkUtils.createRestorePlan(true, false)));
        if ("staged".equals(route)) { fixture.add("volumeRestorePlan", json.toJsonTree(new ThirdPartyBackupRestore.Plan())); }
        Class<? extends AblestackRestoreBackupCommand> type = "commvault".equals(provider) ? AblestackCommvaultRestoreBackupCommand.class
                : "netbackup".equals(provider) ? AblestackNetBackupRestoreBackupCommand.class : AblestackVeeamRestoreBackupCommand.class;
        command = json.fromJson(fixture, type);
        command.setTimeout(30); command.setWaitForCompletion(true); command.setAttachDeviceId(1L);
        if ("allocated".equals(route)) {
            BackupVolumeAllocation policy = new BackupVolumeAllocation();
            policy.volumeUuid = "new-volume";
            policy.bytes = 1073741824L;
            policy.backend = "GFS2";
            policy.format = "qcow2";
            policy.intent = VolumeAllocationPolicy.request("metadata", "qcow2", null);
            command.setRestoreVolumeAllocation(Map.of(directory.resolve("new-volume").toString(), policy));
        }
        VolumeObjectTO volume = new VolumeObjectTO();
        volume.setUuid("new-volume"); volume.setPath("new-volume"); volume.setVolumeType(Volume.Type.DATADISK);
        volume.setDataStore(command.getRestoreVolumePools().get(0));
        command.setAttachVolumeCommand(new AttachCommand(new DiskTO(volume, 1L, null, Volume.Type.DATADISK), "target-vm",
                Map.of(VmDetailConstants.ROOT_DISK_CONTROLLER, "virtio", VmDetailConstants.DATA_DISK_CONTROLLER, "scsi")));
        resource = mock(LibvirtComputingResource.class); pools = mock(KVMStoragePoolManager.class);
        when(resource.getStoragePoolMgr()).thenReturn(pools);
    }

    private Answer execute() {
        if (command instanceof AblestackCommvaultRestoreBackupCommand) {
            return new LibvirtAblestackCommvaultRestoreBackupCommandWrapper().execute((AblestackCommvaultRestoreBackupCommand)command, resource);
        }
        if (command instanceof AblestackNetBackupRestoreBackupCommand) {
            return new LibvirtAblestackNetBackupRestoreBackupCommandWrapper().execute((AblestackNetBackupRestoreBackupCommand)command, resource);
        }
        return new LibvirtAblestackVeeamRestoreBackupCommandWrapper().execute((AblestackVeeamRestoreBackupCommand)command, resource);
    }

    private Answer runWithCopyAndAttachment(boolean attachSucceeds, boolean expectAttachment) throws Exception {
        try (var workers = mockStatic(LibvirtAblestackAsyncBackupRunner.class);
                var allocation = mockStatic(LibvirtAblestackRestoreAllocation.class);
                var staged = mockStatic(LibvirtAblestackVolumeRestoreHelper.class);
                var transaction = mockStatic(LibvirtAblestackRestoreTransaction.class);
                var files = mockStatic(LibvirtAblestackFileRestoreHelper.class, CALLS_REAL_METHODS);
                var images = mockConstruction(QemuImg.class, (image, context) ->
                        when(image.info(any())).thenReturn(Map.of(QemuImg.VIRTUAL_SIZE, "1048576")));
                var processors = mockConstruction(KVMStorageProcessor.class, (processor, context) -> {
                    assertSame(pools, context.arguments().get(0));
                    when(processor.attachVolume(command.getAttachVolumeCommand())).thenAnswer(call -> {
                        assertTrue("The DATA copy must finish before standard attachment", copied.get());
                        return new Answer(command.getAttachVolumeCommand(), attachSucceeds, attachSucceeds ? null : "attachment rejected");
                    });
                })) {
            staged.when(() -> LibvirtAblestackVolumeRestoreHelper.restore(eq(resource), any(), any(), anyString(), anyList(), anyList()))
                    .thenAnswer(call -> { copied.set(true); return null; });
            transaction.when(() -> LibvirtAblestackRestoreTransaction.restore(any(), anyString(), anyString(), eq(pools), anyList(), anyList(),
                    anyList(), anyInt(), any(LibvirtAblestackRestoreTransaction.Restorer.class)))
                    .thenAnswer(call -> { copied.set(true); return null; });
            files.when(() -> LibvirtAblestackFileRestoreHelper.replaceFileVolumeChain(anyString(), any(), anyString(), anyList(), anyInt(), anyString()))
                    .thenAnswer(call -> { copied.set(true); return true; });
            files.when(() -> LibvirtAblestackFileRestoreHelper.validatePrimaryStorageSpaceForFileRestorePlan(
                    anyString(), any(), anyString(), anyList(), anyList(), anyList())).thenAnswer(call -> null);
            Answer answer = execute();
            assertTrue("Unexpected copy failure: " + answer.getDetails(), copied.get());
            assertTrue(expectAttachment ? processors.constructed().size() == 1 : processors.constructed().isEmpty());
            return answer;
        }
    }

    @Test public void everyCopyRouteUsesStandardDataAttachment() throws Exception {
        Answer answer = runWithCopyAndAttachment(true, true);
        assertTrue(answer.getDetails(), answer.getResult());
    }

    @Test public void attachmentFailureIsNotReportedAsRestoreSuccess() throws Exception {
        Answer answer = runWithCopyAndAttachment(false, true);
        assertFalse(answer.getResult()); assertTrue(answer.getDetails(), answer.getDetails().contains("attachment rejected"));
    }

    @Test public void stoppedVmDefersAttachmentToManagement() throws Exception {
        org.springframework.test.util.ReflectionTestUtils.setField(command, "vmState", VirtualMachine.State.Stopped);
        command.setAttachVolumeCommand(null);
        Answer answer = runWithCopyAndAttachment(true, false);
        assertTrue(answer.getDetails(), answer.getResult());
    }

    @Test public void missingPlanFailsBeforeAnyCopy() {
        command.setAttachVolumeCommand(null);
        try (var workers = mockStatic(LibvirtAblestackAsyncBackupRunner.class);
                var staged = mockStatic(LibvirtAblestackVolumeRestoreHelper.class);
                var transaction = mockStatic(LibvirtAblestackRestoreTransaction.class)) {
            Answer answer = execute();
            assertFalse(answer.getResult()); assertTrue(answer.getDetails().contains("BACKUP_VOLUME_ATTACH_PLAN_REQUIRED"));
            staged.verifyNoInteractions(); transaction.verifyNoInteractions();
        }
    }
}
