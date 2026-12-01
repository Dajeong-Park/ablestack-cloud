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
import com.cloud.utils.script.OutputInterpreter;
import com.cloud.utils.script.Script;
import org.joda.time.Duration;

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

        Script script = new Script("/usr/bin/python3", Duration.standardSeconds(60), logger);
        script.add(path);
        script.add(command.getOperation());
        command.getArguments().forEach(script::add);
        OutputInterpreter.AllLinesParser parser = new OutputInterpreter.AllLinesParser();
        String error = script.execute(parser);
        return new GpuPartitionAnswer(command, error == null, error, error == null ? parser.getLines() : null);
    }
}
