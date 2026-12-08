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

import java.util.Map;

import com.cloud.storage.StoragePool;
import com.cloud.storage.Volume;

public interface StorageCapacityAdmission {
    boolean supports(StoragePool pool);

    String check(StoragePool pool, long physicalDemand);

    String reserve(String operation, StoragePool pool, long physicalDemand);

    String reserveForVm(String operation, long vmId, Map<Volume, StoragePool> destinationPools, boolean starting);

    void complete(String operation);

    void cancel(String operation);
}
