//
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
//

package com.cloud.hypervisor.kvm.resource.wrapper;

import com.cloud.agent.api.Answer;
import com.cloud.agent.api.GpuPartitionAnswer;
import com.cloud.agent.api.GpuPartitionCommand;
import com.cloud.agent.properties.AgentProperties;
import com.cloud.agent.properties.AgentPropertiesFileHandler;
import com.cloud.hypervisor.kvm.resource.LibvirtComputingResource;
import com.cloud.resource.CommandWrapper;
import com.cloud.resource.ResourceWrapper;
import com.cloud.utils.script.Script;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

@ResourceWrapper(handles = GpuPartitionCommand.class)
public class LibvirtGpuPartitionCommandWrapper extends CommandWrapper<GpuPartitionCommand, Answer,
        LibvirtComputingResource> {
    @Override
    public Answer execute(GpuPartitionCommand command, LibvirtComputingResource resource) {
        String path = Script.findScript(AgentPropertiesFileHandler.getPropertyValue(AgentProperties.KVM_SCRIPTS_DIR),
                "gpu-device.py");
        if (path == null) {
            return new GpuPartitionAnswer(command, false, "GPU host tool is unavailable", null);
        }

        List<String> arguments = new ArrayList<>(List.of("/usr/bin/python3", path, command.getOperation()));
        arguments.addAll(command.getArguments());
        Path output = null;
        Process process = null;
        try {
            output = Files.createTempFile("cloudstack-gpu-", ".out");
            process = new ProcessBuilder(arguments).redirectErrorStream(true).redirectOutput(output.toFile()).start();
            if (!process.waitFor(60, TimeUnit.SECONDS)) {
                return new GpuPartitionAnswer(command, false, "Host GPU operation timed out", null);
            }
            String result = Files.readString(output).strip();
            if (process.exitValue() != 0) {
                return new GpuPartitionAnswer(command, false,
                        result.isEmpty() ? "Host GPU operation exited " + process.exitValue() : result, null);
            }
            return new GpuPartitionAnswer(command, true, null, result);
        } catch (IOException error) {
            logger.warn("Could not run the GPU host tool", error);
            return new GpuPartitionAnswer(command, false, "Could not run the GPU host tool", null);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return new GpuPartitionAnswer(command, false, "Host GPU operation was interrupted", null);
        } finally {
            if (process != null && process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
            }
            if (output != null) {
                try {
                    Files.deleteIfExists(output);
                } catch (IOException error) {
                    logger.warn("Could not clean up GPU host tool output", error);
                }
            }
        }
    }
}
