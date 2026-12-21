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
package com.cloud.hypervisor.kvm.resource.wrapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import com.cloud.agent.api.Answer;
import com.cloud.agent.api.FtctlStatusAnswer;
import com.cloud.agent.api.FtctlStatusCommand;
import com.cloud.hypervisor.kvm.resource.LibvirtComputingResource;
import com.cloud.resource.CommandWrapper;
import com.cloud.resource.ResourceWrapper;
import com.cloud.utils.script.OutputInterpreter;
import com.cloud.utils.script.Script;
import com.google.gson.JsonObject;
import org.apache.commons.lang3.StringUtils;

@ResourceWrapper(handles = FtctlStatusCommand.class)
public class LibvirtFtctlStatusCommandWrapper extends CommandWrapper<FtctlStatusCommand, Answer, LibvirtComputingResource> {

    private static final int DEFAULT_TIMEOUT_SECONDS = 30;

    static boolean matchesSeed(String vm, String plan, String[] args) {
        if (args.length < 3 || !"convert".equals(args[0])) {
            return false;
        }
        String uri = args[args.length - 2];
        String dest = args[args.length - 1];
        for (String disk : plan.split(";")) {
            String[] fields = disk.split("\\|", -1);
            if (fields.length == 5 && fields[4].startsWith("/") && uri.startsWith("nbd://")
                    && uri.endsWith("/ftctl-xcolo-seed-" + vm + "-" + fields[0])
                    && (dest.equals(fields[4]) || dest.startsWith(fields[4] + ".ftctl-seed."))) {
                return true;
            }
        }
        return false;
    }

    // Only kernel task stop (T) is evidence. Never confuse sleep, slow I/O
    // or a disappeared process with an operator pause or failed transfer.
    private static String stoppedSeed(ProcessHandle process, FtctlStatusCommand command) {
        ProcessHandle.Info info = process.info();
        if (!info.command().orElse("").endsWith("/qemu-img")
                || !matchesSeed(command.getVmName(), command.getSeedPlan(), info.arguments().orElse(new String[0]))) {
            return null;
        }
        Path dir = Path.of("/proc", Long.toString(process.pid()));
        try {
            String stat = Files.readString(dir.resolve("stat"));
            String[] fields = stat.substring(stat.lastIndexOf(')') + 2).split(" ");
            if (fields.length < 20 || !"T".equals(fields[0])) {
                return null;
            }
            // Sparse NBD scans can advance without read(2). Detect any scheduling between stops.
            String[] schedule = Files.readString(dir.resolve("schedstat")).trim().split(" +");
            if (schedule.length == 3 && !"0".equals(schedule[2]) && process.isAlive()) {
                return process.pid() + ":" + fields[19] + ":" + schedule[2];
            }
        } catch (IOException | RuntimeException e) {
            // A vanishing task supplies no evidence.
            return null;
        }
        return null;
    }

    @Override
    public Answer execute(FtctlStatusCommand command, LibvirtComputingResource serverResource) {
        if (StringUtils.isBlank(command.getVmName())) {
            return new FtctlStatusAnswer(command, false, "Missing VM name for ftctl status command");
        }

        if (command.getSeedPlan() != null) {
            try (Stream<ProcessHandle> processes = ProcessHandle.allProcesses()) {
                String token = processes.map(process -> stoppedSeed(process, command))
                        .filter(java.util.Objects::nonNull).findFirst().orElse("");
                return new Answer(command, true, token);
            }
        }
        return readStatus(command, true);
    }

    static boolean missingWorker(JsonObject payload) {
        Long pid = LibvirtFtctlWrapperHelper.getLong(payload, "protect_job_pid");
        String job = LibvirtFtctlWrapperHelper.getString(payload, "protect_job_id");
        return pid != null && pid > 1 && StringUtils.isNotBlank(job)
                && job.equals(LibvirtFtctlWrapperHelper.getString(payload, "xcolo_overlay_generation"))
                && "running".equals(LibvirtFtctlWrapperHelper.getString(payload, "protect_job_state"))
                && Files.isDirectory(Path.of("/proc/self")) && Files.notExists(Path.of("/proc", pid.toString()));
    }

    private FtctlStatusAnswer readStatus(FtctlStatusCommand command, boolean confirmExit) {
        final long timeout = (long) (command.getWait() > 0 ? command.getWait() : DEFAULT_TIMEOUT_SECONDS) * 1000;
        Script script = new Script("ablestack_vm_ftctl", timeout, logger);
        script.add("status");
        script.add("--vm", command.getVmName());
        script.add("--json");

        OutputInterpreter.AllLinesParser parser = new OutputInterpreter.AllLinesParser();
        String result = script.execute(parser);
        String output = LibvirtFtctlWrapperHelper.getOutput(result, parser);
        JsonObject payload = LibvirtFtctlWrapperHelper.parseJsonObject(output);
        int exitValue = script.getExitValue();

        if (payload == null) {
            return new FtctlStatusAnswer(command, false,
                    StringUtils.defaultIfBlank(output, String.format("Unable to parse ftctl status output for VM %s", command.getVmName())));
        }

        boolean success = exitValue == 0;
        // The worker can finish between the status snapshot and the PID probe.
        // Require the same running receipt again AFTER observing its exit.
        if (success && confirmExit && missingWorker(payload)) {
            FtctlStatusAnswer fresh = readStatus(command, false);
            JsonObject second = LibvirtFtctlWrapperHelper.parseJsonObject(fresh.getDetails());
            if (!fresh.getResult() || second == null || !missingWorker(second)
                    || !payload.get("protect_job_id").equals(second.get("protect_job_id"))
                    || !payload.get("protect_job_pid").equals(second.get("protect_job_pid"))) {
                return fresh;
            }
            payload = second;
            payload.addProperty("protect_job_state", "failed");
            payload.addProperty("last_error", "protect_worker_exited_without_result");
            output = payload.toString();
        }
        JsonObject syncProgress = LibvirtFtctlWrapperHelper.getObject(payload, "sync_progress");
        return new FtctlStatusAnswer(command, success, StringUtils.defaultIfBlank(output, success ? "OK" : "ftctl status failed"),
                LibvirtFtctlWrapperHelper.getString(payload, "result"),
                LibvirtFtctlWrapperHelper.getString(payload, "vm"),
                LibvirtFtctlWrapperHelper.getString(payload, "mode"),
                LibvirtFtctlWrapperHelper.getString(payload, "protection_state"),
                LibvirtFtctlWrapperHelper.getString(payload, "transport_state"),
                LibvirtFtctlWrapperHelper.getString(payload, "active_side"),
                LibvirtFtctlWrapperHelper.getString(payload, "admin_state"),
                LibvirtFtctlWrapperHelper.getString(payload, "fencing_state"),
                LibvirtFtctlWrapperHelper.getString(payload, "last_error"),
                LibvirtFtctlWrapperHelper.getString(payload, "last_reconcile_ts"),
                LibvirtFtctlWrapperHelper.getInteger(payload, "rearm_count"),
                LibvirtFtctlWrapperHelper.getInteger(payload, "failover_count"),
                LibvirtFtctlWrapperHelper.getDouble(syncProgress, "percent"),
                LibvirtFtctlWrapperHelper.getLong(syncProgress, "copied_bytes"),
                LibvirtFtctlWrapperHelper.getLong(syncProgress, "total_bytes"),
                LibvirtFtctlWrapperHelper.getBoolean(syncProgress, "ready"),
                LibvirtFtctlWrapperHelper.getString(syncProgress, "direction"),
                LibvirtFtctlWrapperHelper.getString(syncProgress, "updated"),
                syncProgress != null ? syncProgress.toString() : null);
    }
}
