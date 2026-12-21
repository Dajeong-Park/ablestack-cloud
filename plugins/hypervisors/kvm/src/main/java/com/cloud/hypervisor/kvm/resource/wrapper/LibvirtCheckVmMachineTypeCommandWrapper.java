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

import com.cloud.agent.api.Answer;
import com.cloud.agent.api.CheckVmMachineTypeCommand;
import com.cloud.hypervisor.kvm.resource.LibvirtComputingResource;
import com.cloud.resource.CommandWrapper;
import com.cloud.resource.ResourceWrapper;
import com.cloud.utils.script.OutputInterpreter;
import com.cloud.utils.script.Script;
import org.apache.commons.lang3.StringUtils;

@ResourceWrapper(handles = CheckVmMachineTypeCommand.class)
public class LibvirtCheckVmMachineTypeCommandWrapper
        extends CommandWrapper<CheckVmMachineTypeCommand, Answer, LibvirtComputingResource> {
    @Override
    public Answer execute(CheckVmMachineTypeCommand command, LibvirtComputingResource resource) {
        if (command.getMachineType() == null || !command.getMachineType().matches("[A-Za-z0-9_.-]+")
                || (command.getArchitecture() != null && !command.getArchitecture().matches("[A-Za-z0-9_]+"))) {
            return new Answer(command, false, "Invalid KVM machine type capability request");
        }
        Script script = new Script(true, "virsh", 20000L, logger);
        script.add("-c", "qemu:///system", "domcapabilities", "--virttype", "kvm", "--machine", command.getMachineType());
        if (command.getArchitecture() != null) script.add("--arch", command.getArchitecture());
        OutputInterpreter.AllLinesParser output = new OutputInterpreter.AllLinesParser();
        String error = script.executeIgnoreExitValue(output, 1);
        boolean supported = error == null && script.getExitValue() == 0 && StringUtils.isNotBlank(output.getLines());
        return new Answer(command, supported, supported ? "KVM machine type is supported"
                : "KVM_MACHINE_TYPE_UNSUPPORTED: This host cannot provide machine type " + command.getMachineType());
    }
}
