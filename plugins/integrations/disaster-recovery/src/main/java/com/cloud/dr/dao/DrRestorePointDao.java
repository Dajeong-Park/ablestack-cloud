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
package com.cloud.dr.dao;

import java.util.List;

import com.cloud.dr.DrRestorePointVO;
import com.cloud.utils.db.GenericDao;

public interface DrRestorePointDao extends GenericDao<DrRestorePointVO, Long> {
    List<DrRestorePointVO> listActiveByPlanId(long planId);

    List<DrRestorePointVO> listRecoverableByPlanId(long planId, Long startIndex, Long pageSize);

    boolean transitionState(long pointId, String from, String to);

    List<DrRestorePointVO> listActiveByPlanId(long planId, long startIndex, long pageSize);

    long countActiveByPlanId(long planId);

    DrRestorePointVO findLatestTargetReadyByPlanId(long planId);

    DrRestorePointVO findByPlanIdAndSourceSnapshotRef(long planId, String sourceSnapshotRef);

    DrRestorePointVO findByPlanIdAndCheckpointRefHash(long planId, byte[] checkpointRefHash);
}
