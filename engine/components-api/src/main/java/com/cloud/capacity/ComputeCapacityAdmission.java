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
package com.cloud.capacity;

import com.cloud.host.Host;
import com.cloud.vm.VirtualMachineProfile;

public interface ComputeCapacityAdmission {
    default boolean isMeasured(VirtualMachineProfile profile) {
        return Boolean.TRUE.equals(profile.getParameter(VirtualMachineProfile.Param.MeasuredComputeAdmission));
    }

    /** Returns an operator-readable capacity reason, or null if the candidate fits. */
    String check(VirtualMachineProfile profile, Host host, String requestId);

    /** Atomically revalidates measured usage and claims this capacity for a start attempt. */
    String reserve(VirtualMachineProfile profile, Host host, String requestId);

    void complete(String requestId);

    void cancel(String requestId);
}
