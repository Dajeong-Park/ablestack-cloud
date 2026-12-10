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

/** Physical or backend-writable capacity in one consistent byte basis. */
public final class PhysicalStorageCapacity {
    public enum Source { FILESYSTEM, CEPH }

    private final Source source;
    private final String backendIdentity;
    private final long totalBytes;
    private final long usedBytes;
    private final long writableBytes;
    private final Long quotaBytes;
    private final Long cephRawUsedBytes;
    private final boolean writable;

    public PhysicalStorageCapacity(Source source, String backendIdentity, long totalBytes, long usedBytes,
            long writableBytes, Long quotaBytes, Long cephRawUsedBytes, boolean writable) {
        if (source == null || backendIdentity == null || backendIdentity.isBlank() || totalBytes <= 0 ||
                usedBytes < 0 || writableBytes < 0 || usedBytes > totalBytes || writableBytes > totalBytes - usedBytes ||
                (quotaBytes != null && quotaBytes < 0) || (cephRawUsedBytes != null && cephRawUsedBytes < 0)) {
            throw new IllegalArgumentException("Invalid physical storage capacity sample");
        }
        this.source = source;
        this.backendIdentity = backendIdentity;
        this.totalBytes = totalBytes;
        this.usedBytes = usedBytes;
        this.writableBytes = writableBytes;
        this.quotaBytes = quotaBytes;
        this.cephRawUsedBytes = cephRawUsedBytes;
        this.writable = writable;
    }

    public Source getSource() { return source; }
    public String getBackendIdentity() { return backendIdentity; }
    public long getTotalBytes() { return totalBytes; }
    public long getUsedBytes() { return usedBytes; }
    public long getWritableBytes() { return writableBytes; }
    public Long getQuotaBytes() { return quotaBytes; }
    public Long getCephRawUsedBytes() { return cephRawUsedBytes; }
    public boolean isWritable() { return writable; }
}
