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

/** Carries the selected mode through synchronous storage allocators for this placement attempt. */
public final class StorageAdmissionScope implements AutoCloseable {
    private static final ThreadLocal<StorageAdmissionScope> MEASURED = new ThreadLocal<>();
    private final StorageAdmissionScope previous;
    private final boolean measured;
    private String failure;

    private StorageAdmissionScope(boolean measured) {
        previous = MEASURED.get();
        this.measured = measured;
        MEASURED.set(this);
    }

    public static StorageAdmissionScope enter(boolean measured) {
        return new StorageAdmissionScope(measured);
    }

    public static boolean isMeasured() {
        StorageAdmissionScope scope = MEASURED.get();
        return scope != null && scope.measured;
    }

    public static void noteFailure(String reason) {
        StorageAdmissionScope scope = MEASURED.get();
        if (scope != null && scope.measured) {
            scope.failure = reason;
        }
    }

    public String failure() {
        return failure;
    }

    @Override
    public void close() {
        if (previous == null) {
            MEASURED.remove();
        } else {
            MEASURED.set(previous);
        }
    }
}
