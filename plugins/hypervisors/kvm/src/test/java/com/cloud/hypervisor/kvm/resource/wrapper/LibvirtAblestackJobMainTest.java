// Licensed to the Apache Software Foundation (ASF) under one
// or more contributor license agreements. See the NOTICE file
// distributed with this work for additional information
// regarding copyright ownership. The ASF licenses this file
// to you under the Apache License, Version 2.0 (the
// "License"); you may not use this file except in compliance
// with the License. You may obtain a copy of the License at
//
//   http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing,
// software distributed under the License is distributed on an
// "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
// KIND, either express or implied. See the License for the
// specific language governing permissions and limitations
// under the License.
package com.cloud.hypervisor.kvm.resource.wrapper;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.cloud.agent.api.Answer;
import com.cloud.agent.api.Command;
import com.cloud.serializer.GsonHelper;
import com.google.gson.Gson;
import org.apache.cloudstack.backup.AblestackCommvaultRestoreBackupCommand;
import org.apache.cloudstack.backup.AblestackCommvaultTakeBackupCommand;
import org.apache.cloudstack.backup.AblestackNetBackupRestoreBackupCommand;
import org.apache.cloudstack.backup.AblestackNetBackupTakeBackupCommand;
import org.apache.cloudstack.backup.AblestackVeeamRestoreBackupCommand;
import org.apache.cloudstack.backup.AblestackVeeamTakeBackupCommand;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class LibvirtAblestackJobMainTest {
    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void allThreeExternalProviderRestoresKeepLegacyAndAgentSerializedPlans() {
        String plan = "{\"vmName\":\"target-vm\",\"backupPath\":\"/staging/restore\","
                + "\"restoreJobId\":\"restore-job\",\"vmState\":\"Running\",\"vmExists\":true,"
                + "\"restoreVolumeUUID\":\"data-id\",\"diskType\":\"DATADISK\",\"cacheMode\":\"none\","
                + "\"restoreVolumePools\":[{\"uuid\":\"pool-id\",\"poolType\":\"RBD\",\"path\":\"rbd\"}],"
                + "\"restoreVolumePaths\":[\"restored-data\"],\"backupVolumesUUIDs\":[\"source-data\"],"
                + "\"backupFiles\":[\"full.img\"],\"backupFileChains\":[\"full.img,inc.diff\"],"
                + "\"primaryStorageCapacityBufferPercent\":10,\"restoreVolumeProvisioningTypes\":{\"restored-data\":\"THIN\"},"
                + "\"restoreVolumeAllocation\":{\"restored-data\":{\"volumeUuid\":\"data-id\","
                + "\"intent\":{\"policy\":\"off\",\"format\":\"raw\"}}},\"timeout\":3600,\"waitForCompletion\":false}";
        for (Class<? extends Command> type : List.of(AblestackCommvaultRestoreBackupCommand.class,
                AblestackNetBackupRestoreBackupCommand.class, AblestackVeeamRestoreBackupCommand.class)) {
            assertDetachedSerializationPreservesPlan(type, plan);
        }
    }

    @Test
    public void allThreeExternalProviderBackupsKeepLegacyAndAgentSerializedPlans() {
        String plan = "{\"vmName\":\"source-vm\",\"backupPath\":\"/staging/backup\","
                + "\"backupJobId\":\"backup-job\",\"backupType\":\"INCREMENTAL\",\"quiesce\":true,"
                + "\"volumePools\":[{\"uuid\":\"pool-id\",\"poolType\":\"RBD\",\"path\":\"rbd\"}],"
                + "\"volumePaths\":[\"root-id\",\"data-id\"],\"backupFiles\":[\"root.diff\",\"data.diff\"],"
                + "\"parentCheckpointXmlChain\":{\"full\":\"<checkpoint/>\"},\"parentBackupPath\":\"/staging/full\","
                + "\"volumeStagingManifest\":\"staging-manifest\",\"volumeBackupStartPlan\":\"start-plan\","
                + "\"stagingBufferPercent\":10,\"stagingQueueTimeout\":30,\"timeout\":3600,\"waitForCompletion\":false}";
        for (Class<? extends Command> type : List.of(AblestackCommvaultTakeBackupCommand.class,
                AblestackNetBackupTakeBackupCommand.class, AblestackVeeamTakeBackupCommand.class)) {
            assertDetachedSerializationPreservesPlan(type, plan);
        }
    }

    private void assertDetachedSerializationPreservesPlan(Class<? extends Command> type, String fixture) {
        Gson legacy = new Gson();
        Gson agent = GsonHelper.getGson();
        Command original = legacy.fromJson(fixture, type);
        for (Gson encoder : List.of(legacy, agent)) {
            Command worker = agent.fromJson(encoder.toJson(original), type);
            assertEquals(type.getSimpleName(), legacy.toJsonTree(original), legacy.toJsonTree(worker));
            Command restartedWorker = agent.fromJson(agent.toJson(worker), type);
            assertEquals(type.getSimpleName(), legacy.toJsonTree(original), legacy.toJsonTree(restartedWorker));
        }
    }

    @Test
    public void failedAnswerPreservesItsReasonInWorkerOutput() {
        PrintStream previous = System.err;
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try {
            System.setErr(new PrintStream(output));
            assertEquals(1, LibvirtAblestackJobMain.reportResult(new Answer(null, false, "Hypervisor version is insufficient")));
            assertTrue(output.toString(StandardCharsets.UTF_8).contains("Detached backup job failed: Hypervisor version is insufficient"));
            output.reset();
            assertEquals(0, LibvirtAblestackJobMain.reportResult(new Answer(null, true, null)));
            assertEquals("", output.toString(StandardCharsets.UTF_8));
        } finally {
            System.setErr(previous);
        }
    }

    @Test
    public void absentAnswerStillReportsAUsefulFailure() {
        PrintStream previous = System.err;
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try {
            System.setErr(new PrintStream(output));
            assertEquals(1, LibvirtAblestackJobMain.reportResult(null));
            assertTrue(output.toString(StandardCharsets.UTF_8).contains("No failure details returned"));
        } finally {
            System.setErr(previous);
        }
    }

    @Test
    public void detachedWorkerInitializesAgentFileLoggingInFreshJvm() throws Exception {
        final Path directory = temporaryFolder.getRoot().toPath();
        final Path agentLog = directory.resolve("agent.log");
        final Path workerOutput = directory.resolve("job.log");
        final String configuration = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<Configuration><Appenders><File name=\"AGENT\" fileName=\""
                + agentLog.toString().replace("&", "&amp;").replace("\"", "&quot;")
                + "\"><PatternLayout pattern=\"%level %message%n\"/></File></Appenders>"
                + "<Loggers><Root level=\"INFO\"><AppenderRef ref=\"AGENT\"/></Root></Loggers></Configuration>";
        Files.writeString(directory.resolve("log4j-cloud.xml"), configuration, StandardCharsets.UTF_8);
        final String classpath = directory + File.pathSeparator
                + System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        final Process worker = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", classpath, LibvirtAblestackJobMain.class.getName())
                .directory(directory.toFile()).redirectErrorStream(true).redirectOutput(workerOutput.toFile()).start();
        try {
            assertTrue("The detached entry point must exit without contacting libvirt when arguments are missing",
                    worker.waitFor(30, TimeUnit.SECONDS));
            assertEquals(1, worker.exitValue());
            assertTrue(Files.readString(workerOutput).contains("backup command class and command file are required"));
            assertTrue("The worker must discover log4j-cloud.xml and persist INFO logs outside its job output",
                    Files.isRegularFile(agentLog));
            assertTrue(Files.readString(agentLog).contains("INFO log4j configuration found at"));
            assertTrue(Files.readString(agentLog).contains("phase=[WORKER_LOGGING_INITIALIZED]"));
        } finally {
            if (worker.isAlive()) {
                worker.destroyForcibly();
            }
        }
    }
}
