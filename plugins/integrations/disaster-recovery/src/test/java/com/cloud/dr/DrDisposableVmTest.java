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
package com.cloud.dr;

import java.util.Map;
import org.junit.Assert;
import org.junit.Test;
import org.mockito.Mockito;
import com.cloud.vm.UserVmVO;

public class DrDisposableVmTest {
    @Test
    public void requiresVmAndSessionIdentityAndIsolation() {
        DrTestSessionVO session = new DrTestSessionVO(1, 2, "ACTIVE");
        session.setTargetVmId(8L);
        session.setTargetVmUuid("disposable");
        session.setNetworkMode("ISOLATED_NETWORK");
        UserVmVO vm = Mockito.mock(UserVmVO.class);
        Mockito.when(vm.getId()).thenReturn(8L);
        Mockito.when(vm.getUuid()).thenReturn("disposable");
        Map<String, String> tags = Map.of("dr.test.vm", "true", "dr.test.session.uuid", session.getUuid());
        Assert.assertTrue(DrTargetMaterializationServiceImpl.isDisposableTestVm(session, vm, tags));
        Assert.assertFalse(DrTargetMaterializationServiceImpl.isDisposableTestVm(session, vm, Map.of("dr.test.vm", "true")));
        session.setTargetVmUuid("other");
        Assert.assertFalse(DrTargetMaterializationServiceImpl.isDisposableTestVm(session, vm, tags));
        session.setTargetVmUuid("disposable");
        session.setNetworkMode("PRODUCTION_NETWORK");
        Assert.assertFalse(DrTargetMaterializationServiceImpl.isDisposableTestVm(session, vm, tags));
    }
}
