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

public class GetVmObservationBatchAnswer extends Answer {
    private String epoch;
    private long lastSequence;
    private boolean gap;
    private String itemsJson;
    private long skipped;

    protected GetVmObservationBatchAnswer() {
    }

    public GetVmObservationBatchAnswer(Command command, boolean success, String details, String epoch,
                                       long lastSequence, boolean gap, String itemsJson) {
        this(command, success, details, epoch, lastSequence, gap, itemsJson, 0);
    }

    public GetVmObservationBatchAnswer(Command command, boolean success, String details, String epoch,
                                       long lastSequence, boolean gap, String itemsJson, long skipped) {
        super(command, success, details);
        this.epoch = epoch;
        this.lastSequence = lastSequence;
        this.gap = gap;
        this.itemsJson = itemsJson;
        this.skipped = skipped;
    }

    public String getEpoch() {
        return epoch;
    }

    public long getLastSequence() {
        return lastSequence;
    }

    public boolean isGap() {
        return gap;
    }

    public String getItemsJson() {
        return itemsJson;
    }

    public long getSkipped() {
        return skipped;
    }
}
