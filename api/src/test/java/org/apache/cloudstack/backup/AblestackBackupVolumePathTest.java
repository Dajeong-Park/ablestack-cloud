// Licensed to the Apache Software Foundation (ASF) under one
// or more contributor license agreements. See the NOTICE file
// distributed with this work for additional information
// regarding copyright ownership. The ASF licenses this file
// to you under the Apache License, Version 2.0 (the
// "License"); you may not use this file except in compliance
// with the License. You may obtain a copy of the License at
//
//   http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing,
// software distributed under the License is distributed on an
// "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
// KIND, either express or implied. See the License for the
// specific language governing permissions and limitations
// under the License.
package org.apache.cloudstack.backup;

import static org.junit.Assert.assertEquals;

import java.util.Arrays;
import java.util.Collection;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import com.cloud.storage.Storage.StoragePoolType;

@RunWith(Parameterized.class)
public class AblestackBackupVolumePathTest {
    @Parameterized.Parameters(name = "{0}: {1} + {2}")
    public static Collection<Object[]> paths() {
        return Arrays.asList(new Object[][] {
            {StoragePoolType.SharedMountPoint, "/mnt/glue-gfs", "d3d414-volume", "/mnt/glue-gfs/d3d414-volume"},
            {StoragePoolType.SharedMountPoint, "/mnt/glue-gfs", "/mnt/glue-gfs/v2k-root", "/mnt/glue-gfs/v2k-root"},
            {StoragePoolType.SharedMountPoint, "/mnt/glue-gfs/", "/mnt/glue-gfs/imported/v2k-data", "/mnt/glue-gfs/imported/v2k-data"},
            {StoragePoolType.SharedMountPoint, "/mnt/glue-gfs/", "imported/v2k-data", "/mnt/glue-gfs/imported/v2k-data"},
            {StoragePoolType.NetworkFilesystem, "/mnt/pool-uuid", "/mnt/pool-uuid/v2k-root", "/mnt/pool-uuid/v2k-root"},
            {StoragePoolType.NetworkFilesystem, "/mnt/pool-uuid", "normal-volume", "/mnt/pool-uuid/normal-volume"},
            {StoragePoolType.Filesystem, "/mnt/local", "/mnt/local/disk with,comma", "/mnt/local/disk with,comma"},
            {StoragePoolType.RBD, "rbd-pool", "volume-image", "rbd-pool/volume-image"},
            {StoragePoolType.RBD, "rbd-pool", "namespace/v2k-image", "rbd-pool/namespace/v2k-image"}
        });
    }

    private final StoragePoolType poolType;
    private final String poolPath;
    private final String volumePath;
    private final String expectedPath;

    public AblestackBackupVolumePathTest(StoragePoolType poolType, String poolPath, String volumePath, String expectedPath) {
        this.poolType = poolType;
        this.poolPath = poolPath;
        this.volumePath = volumePath;
        this.expectedPath = expectedPath;
    }

    @Test
    public void resolvesTheActualBackupSourceWithoutDuplicatingItsPoolPath() {
        assertEquals(expectedPath, AblestackBackupFrameworkUtils.resolveBackupVolumePath(poolPath, volumePath, poolType));
    }
}
