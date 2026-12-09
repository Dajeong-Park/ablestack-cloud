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

package com.cloud.server;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import com.cloud.server.CapacitySample.State;

public class CapacitySampleTest {
    @Test
    public void distinguishesMeasuredZeroFromAnOlderAgentAndMissingData() {
        assertEquals(State.READY, new CapacitySample<>(true, 0, 1_000).state(1_001, 200, 0));
        assertEquals(State.MISSING, new CapacitySample<>(true, null, 1_000).state(1_001, 200, 0));
        assertEquals(State.UNSUPPORTED, new CapacitySample<>(false, null, 1_000).state(1_001, 200, 0));
    }

    @Test
    public void expiresAtTwoIntervalsAndAfterAHostReconnect() {
        long maxAge = StatsCollector.capacitySampleMaxAge(100);
        CapacitySample<Integer> sample = new CapacitySample<>(true, 7, 1_000);
        assertEquals(State.READY, sample.state(1_200, maxAge, 0));
        assertEquals(State.STALE, sample.state(1_201, maxAge, 0));
        assertEquals(State.STALE, sample.state(1_020, maxAge, 1_010));
        assertEquals(State.STALE, sample.state(999, maxAge, 0));
    }
}
