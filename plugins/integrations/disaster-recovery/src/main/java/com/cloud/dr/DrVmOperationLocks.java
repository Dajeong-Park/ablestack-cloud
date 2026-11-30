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

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.TreeSet;

import com.cloud.dr.cluster.DrVmOperationGuard;
import com.cloud.exception.InvalidParameterValueException;
import com.cloud.utils.db.GlobalLock;

/** Orders resource locks across Cloud VM jobs and DR admission. */
public final class DrVmOperationLocks implements DrVmOperationGuard.RunnableScope {
    private final GlobalLock lock;

    private DrVmOperationLocks(GlobalLock lock) {
        this.lock = lock;
    }

    public static DrVmOperationLocks lockResource(long vmId) {
        GlobalLock lock = GlobalLock.getInternLock("DrVmOperation:" + vmId);
        try {
            if (lock.lock(2)) {
                return new DrVmOperationLocks(lock);
            }
            throw new InvalidParameterValueException("DR_VM_OPERATION_BUSY: another operation is using this virtual machine");
        } catch (RuntimeException | Error e) {
            lock.releaseRef();
            throw e;
        }
    }

    public static DrVmOperationGuard.RunnableScope lockResources(Collection<Long> vmIds) {
        Deque<DrVmOperationLocks> guards = new ArrayDeque<>();
        DrVmOperationGuard.RunnableScope release = () -> {
            while (!guards.isEmpty()) {
                guards.pop().close();
            }
        };
        try {
            for (long vmId : new TreeSet<>(vmIds)) {
                guards.push(lockResource(vmId));
            }
            return release;
        } catch (RuntimeException | Error e) {
            release.close();
            throw e;
        }
    }

    @Override
    public void close() {
        if (lock != null) {
            try {
                lock.unlock();
            } finally {
                lock.releaseRef();
            }
        }
    }

}
