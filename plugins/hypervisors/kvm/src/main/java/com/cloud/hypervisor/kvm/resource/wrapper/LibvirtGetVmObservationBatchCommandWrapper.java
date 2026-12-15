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
import java.nio.file.NoSuchFileException;
import java.util.concurrent.atomic.AtomicBoolean;

import com.cloud.agent.api.Answer;
import com.cloud.agent.api.GetVmObservationBatchAnswer;
import com.cloud.agent.api.GetVmObservationBatchCommand;
import com.cloud.hypervisor.kvm.resource.LibvirtComputingResource;
import com.cloud.resource.CommandWrapper;
import com.cloud.resource.ResourceWrapper;

@ResourceWrapper(handles = GetVmObservationBatchCommand.class)
public class LibvirtGetVmObservationBatchCommandWrapper
        extends CommandWrapper<GetVmObservationBatchCommand, Answer, LibvirtComputingResource> {

    // Command wrappers can be instantiated per dispatch. The cursor belongs to this host process.
    private static final VmObservationCollector LOCAL = new VmObservationCollector();
    private static final AtomicBoolean POLLING = new AtomicBoolean();

    @Override
    public Answer execute(GetVmObservationBatchCommand command, LibvirtComputingResource resource) {
        if (!POLLING.compareAndSet(false, true)) {
            return unavailable(command, "BUSY");
        }
        try {
            return LOCAL.poll(command);
        } catch (NoSuchFileException missing) {
            return unavailable(command, "SOURCE_MISSING");
        } catch (IOException | RuntimeException failure) {
            return unavailable(command, "SOURCE_UNAVAILABLE");
        } finally {
            POLLING.set(false);
        }
    }

    private GetVmObservationBatchAnswer unavailable(GetVmObservationBatchCommand command, String reason) {
        return new GetVmObservationBatchAnswer(command, false, reason, null, 0, false, "[]");
    }
}
