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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

import com.cloud.agent.api.Answer;
import com.cloud.agent.api.FtctlActionAnswer;
import com.cloud.agent.api.FtctlActionCommand;
import com.cloud.hypervisor.kvm.resource.LibvirtComputingResource;
import com.cloud.resource.CommandWrapper;
import com.cloud.resource.ResourceWrapper;
import com.cloud.utils.script.OutputInterpreter;
import com.cloud.utils.script.Script;
import com.google.gson.JsonObject;
import org.apache.commons.lang3.StringUtils;

@ResourceWrapper(handles = FtctlActionCommand.class)
public class LibvirtFtctlActionCommandWrapper extends CommandWrapper<FtctlActionCommand, Answer, LibvirtComputingResource> {

    private static final int DEFAULT_TIMEOUT_SECONDS = 60;

    @Override
    public Answer execute(FtctlActionCommand command, LibvirtComputingResource serverResource) {
        if (command.getAction() == null) {
            return new FtctlActionAnswer(command, false, "Missing action for ftctl command");
        }
        if (StringUtils.isBlank(command.getVmName())) {
            return new FtctlActionAnswer(command, false, "Missing VM name for ftctl action command");
        }

        final long timeout = (long) (command.getWait() > 0 ? command.getWait() : DEFAULT_TIMEOUT_SECONDS) * 1000;
        String plannedChange = command.getContextParam(FtctlActionCommand.FT_PLANNED_CHANGE_REQUEST);
        if (plannedChange != null || command.getAction().isPlannedChange()) {
            if (!command.getAction().isPlannedChange() || !"ft".equals(command.getMode())
                    || StringUtils.isBlank(plannedChange)) {
                return new FtctlActionAnswer(command, false, "Invalid FT planned change action");
            }
            return executeWithRequest(command, command.getAction().getCliCommand(), plannedChange, timeout);
        }
        String promotionRequest = command.getContextParam(FtctlActionCommand.FT_TARGET_PROMOTION_REQUEST);
        if (promotionRequest != null) {
            if (command.getAction() != FtctlActionCommand.Action.FAILOVER || !"ft".equalsIgnoreCase(command.getMode())) {
                return new FtctlActionAnswer(command, false, "Invalid FT secondary promotion action");
            }
            return executeWithRequest(command, "promote-secondary", promotionRequest, timeout);
        }
        String incidentRequest = command.getContextParam(FtctlActionCommand.FT_SOURCE_INCIDENT_REQUEST);
        if (incidentRequest != null) {
            if ((command.getAction() != FtctlActionCommand.Action.INCIDENT_OBSERVE &&
                    command.getAction() != FtctlActionCommand.Action.INCIDENT_RESET_GUEST &&
                    command.getAction() != FtctlActionCommand.Action.INCIDENT_COLD_BOOT &&
                    command.getAction() != FtctlActionCommand.Action.PLAN_BEGIN &&
                    command.getAction() != FtctlActionCommand.Action.PLAN_FENCE &&
                    command.getAction() != FtctlActionCommand.Action.PLAN_COMPLETE) ||
                    !"ft".equalsIgnoreCase(command.getMode())) {
                return new FtctlActionAnswer(command, false, "Invalid FT incident action");
            }
            return executeWithRequest(command, command.getAction().getCliCommand(), incidentRequest, timeout);
        }
        Script script = new Script("ablestack_vm_ftctl", timeout, logger);
        script.add(command.getAction().getCliCommand());
        script.add("--vm", command.getVmName());
        if (StringUtils.isNotBlank(command.getMode())) {
            script.add("--mode", command.getMode());
        }
        if (StringUtils.isNotBlank(command.getPeerUri())) {
            script.add("--peer", command.getPeerUri());
        }
        if (StringUtils.isNotBlank(command.getProfileName())) {
            script.add("--profile", command.getProfileName());
        }
        if (command.isForce()) {
            script.add("--force");
        }
        if (command.isForceCleanup()) {
            script.add("--force-cleanup");
        }
        script.add("--json");
        return executeFtctlScript(command, script);
    }

    private FtctlActionAnswer executeWithRequest(FtctlActionCommand command, String cliCommand, String request, long timeout) {
        Path proof = null;
        try {
            proof = Files.createTempFile("mold-ft-promotion-", ".json",
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
            Files.write(proof, request.getBytes(StandardCharsets.UTF_8));
            Script script = new Script("ablestack_vm_ftctl", timeout, logger);
            script.add(cliCommand);
            script.add("--vm", command.getVmName());
            script.add("--promotion-request", proof.toString());
            script.add("--json");
            return executeFtctlScript(command, script);
        } catch (IOException e) {
            logger.warn("Unable to stage FT secondary promotion request", e);
            return new FtctlActionAnswer(command, false, "Unable to stage FT secondary promotion request");
        } finally {
            if (proof != null) {
                try {
                    Files.deleteIfExists(proof);
                } catch (IOException e) {
                    logger.warn("Unable to remove temporary FT secondary promotion request", e);
                }
            }
        }
    }

    private FtctlActionAnswer executeFtctlScript(FtctlActionCommand command, Script script) {
        OutputInterpreter.AllLinesParser parser = new LibvirtFtctlWrapperHelper.FtctlProcessOutputParser();
        String result = script.execute(parser);
        String output = LibvirtFtctlWrapperHelper.getOutput(result, parser);
        JsonObject payload = LibvirtFtctlWrapperHelper.parseJsonObject(output);
        int exitValue = script.getExitValue();
        boolean success = exitValue == 0;

        return new FtctlActionAnswer(command, success,
                StringUtils.defaultIfBlank(output, success ? "OK" : "ftctl action failed"),
                command.getAction(),
                LibvirtFtctlWrapperHelper.getString(payload, "result"),
                exitValue,
                output);
    }
}
