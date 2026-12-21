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

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.BufferedReader;
import java.io.StringReader;
import com.cloud.agent.api.CheckVmMachineTypeCommand;
import com.cloud.utils.script.OutputInterpreter;
import com.cloud.utils.script.Script;
import org.junit.Test;

public class LibvirtCheckVmMachineTypeCommandWrapperTest {
    private final LibvirtCheckVmMachineTypeCommandWrapper wrapper = new LibvirtCheckVmMachineTypeCommandWrapper();

    @Test public void supportedMachineUsesBoundedReadOnlyHostProbe() {
        try (var scripts = mockConstruction(Script.class, (script, context) -> {
            org.junit.Assert.assertEquals(20000L, context.arguments().get(2));
            when(script.executeIgnoreExitValue(any(OutputInterpreter.class), eq(1))).thenAnswer(call -> {
                OutputInterpreter output = call.getArgument(0);
                output.interpret(new BufferedReader(new StringReader("<domainCapabilities><machine>pc-q35-rhel9.8.0</machine></domainCapabilities>")));
                return null;
            });
        })) {
            assertTrue(wrapper.execute(new CheckVmMachineTypeCommand("pc-q35-rhel9.8.0", "x86_64"), null).getResult());
            verify(scripts.constructed().get(0)).add("-c", "qemu:///system", "domcapabilities", "--virttype", "kvm", "--machine", "pc-q35-rhel9.8.0");
            verify(scripts.constructed().get(0)).add("--arch", "x86_64");
        }
    }

    @Test public void unsupportedOrUnknownMachineCannotPassPlacement() {
        try (var scripts = mockConstruction(Script.class, (script, context) -> when(script.getExitValue()).thenReturn(1))) {
            assertFalse(wrapper.execute(new CheckVmMachineTypeCommand("pc-q35-rhel9.8.0", null), null).getResult());
        }
        try (var scripts = mockConstruction(Script.class)) {
            assertFalse(wrapper.execute(new CheckVmMachineTypeCommand("pc-q35-rhel9.8.0", null), null).getResult());
        }
    }

    @Test public void malformedMachineNeverRunsHostCommand() {
        try (var scripts = mockConstruction(Script.class)) {
            assertFalse(wrapper.execute(new CheckVmMachineTypeCommand("q35 --extra", null), null).getResult());
            assertTrue(scripts.constructed().isEmpty());
        }
    }
}
