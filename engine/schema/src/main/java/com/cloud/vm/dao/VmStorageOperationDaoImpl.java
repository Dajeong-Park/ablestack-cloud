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
package com.cloud.vm.dao;

import java.util.Collection;
import java.util.List;

import com.cloud.utils.db.Filter;
import com.cloud.utils.db.GenericDaoBase;
import com.cloud.utils.db.SearchCriteria;
import com.cloud.vm.VmStorageOperationVO;
import com.cloud.vm.VmStorageOperationVO.Phase;

public class VmStorageOperationDaoImpl extends GenericDaoBase<VmStorageOperationVO, Long> implements VmStorageOperationDao {
    @Override
    public List<VmStorageOperationVO> listActive(Collection<Long> accountIds) {
        if (accountIds != null && accountIds.isEmpty()) {
            return List.of();
        }
        SearchCriteria<VmStorageOperationVO> criteria = createSearchCriteria();
        criteria.addAnd("phase", SearchCriteria.Op.NIN, Phase.CANCELLED, Phase.SUCCEEDED, Phase.PARTIAL, Phase.FAILED);
        if (accountIds != null) {
            criteria.addAnd("accountId", SearchCriteria.Op.IN, accountIds.toArray());
        }
        return listBy(criteria, new Filter(VmStorageOperationVO.class, "updated", false, null, null));
    }

    @Override
    public List<VmStorageOperationVO> listByEvents(Collection<Long> eventIds) {
        return listLinked("startEventId", eventIds);
    }

    @Override
    public List<VmStorageOperationVO> listByAlerts(Collection<Long> alertIds) {
        return listLinked("alertId", alertIds);
    }

    private List<VmStorageOperationVO> listLinked(String field, Collection<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        SearchCriteria<VmStorageOperationVO> criteria = createSearchCriteria();
        criteria.addAnd(field, SearchCriteria.Op.IN, ids.toArray());
        return listBy(criteria);
    }
}
