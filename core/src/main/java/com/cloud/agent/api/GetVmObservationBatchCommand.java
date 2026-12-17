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
package com.cloud.agent.api;

/** Read-only, host-wide incremental poll. Neither paths nor executable input cross the wire. */
public class GetVmObservationBatchCommand extends Command {
    public static final String CAPABILITY = "vm.observation.version";
    public static final String VERSION = "1";

    private String ackEpoch;
    private long ackSequence;

    public GetVmObservationBatchCommand() {
    }

    public GetVmObservationBatchCommand(String ackEpoch, long ackSequence) {
        this.ackEpoch = ackEpoch;
        this.ackSequence = ackSequence;
    }

    public String getAckEpoch() {
        return ackEpoch;
    }

    public long getAckSequence() {
        return ackSequence;
    }

    @Override
    public boolean executeInSequence() {
        return false;
    }
}
