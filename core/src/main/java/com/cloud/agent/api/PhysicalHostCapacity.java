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

package com.cloud.agent.api;

/** KVM host capacity measured independently of allocated and legacy dashboard memory. */
public final class PhysicalHostCapacity {
    private final double cpuBusyFraction;
    private final int onlineCpuCount;
    private final long cpuWindowMillis;
    private final long memoryTotalBytes;
    private final long memoryAvailableBytes;
    private final long agentStartedAt;

    public PhysicalHostCapacity(double cpuBusyFraction, int onlineCpuCount, long cpuWindowMillis,
            long memoryTotalBytes, long memoryAvailableBytes, long agentStartedAt) {
        if (!Double.isFinite(cpuBusyFraction) || cpuBusyFraction < 0 || cpuBusyFraction > 1 || onlineCpuCount <= 0 ||
                cpuWindowMillis <= 0 || memoryTotalBytes <= 0 || memoryAvailableBytes < 0 ||
                memoryAvailableBytes > memoryTotalBytes || agentStartedAt <= 0) {
            throw new IllegalArgumentException("Invalid physical host capacity sample");
        }
        this.cpuBusyFraction = cpuBusyFraction;
        this.onlineCpuCount = onlineCpuCount;
        this.cpuWindowMillis = cpuWindowMillis;
        this.memoryTotalBytes = memoryTotalBytes;
        this.memoryAvailableBytes = memoryAvailableBytes;
        this.agentStartedAt = agentStartedAt;
    }

    public double getCpuBusyFraction() { return cpuBusyFraction; }
    public int getOnlineCpuCount() { return onlineCpuCount; }
    public long getCpuWindowMillis() { return cpuWindowMillis; }
    public long getMemoryTotalBytes() { return memoryTotalBytes; }
    public long getMemoryAvailableBytes() { return memoryAvailableBytes; }
    public long getAgentStartedAt() { return agentStartedAt; }
}
