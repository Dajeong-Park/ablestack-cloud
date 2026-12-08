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

package org.apache.cloudstack.utils.linux;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.Test;

public class CPUStatAdmissionTest {
    @Test
    public void usesCpuCounterDifferencesAndDoesNotDoubleCountGuestTime() {
        long[] first = CPUStat.parseAdmissionCpu(List.of("cpu 10 0 10 30 5 0 0 0 2 0", "cpu0 1", "cpu1 1"), 0);
        long[] second = CPUStat.parseAdmissionCpu(List.of("cpu 20 0 10 45 10 0 0 0 20 0", "cpu0 1", "cpu1 1"),
                TimeUnit.SECONDS.toNanos(2));
        double[] sample = CPUStat.compareAdmissionCpu(first, second);
        assertEquals(1.0 / 3, sample[0], 0.00001);
        assertEquals(2.0, sample[1], 0);
        assertEquals(2_000.0, sample[2], 0);
    }

    @Test
    public void rejectsFirstSampleAndCpuTopologyChanges() {
        long[] first = {100, 20, 1, TimeUnit.SECONDS.toNanos(1)};
        assertNull(CPUStat.compareAdmissionCpu(null, first));
        assertNull(CPUStat.compareAdmissionCpu(first, new long[]{250, 110, 2, TimeUnit.SECONDS.toNanos(2)}));
        assertNull(CPUStat.compareAdmissionCpu(first, new long[]{10, 5, 1, TimeUnit.SECONDS.toNanos(2)}));
    }
}
