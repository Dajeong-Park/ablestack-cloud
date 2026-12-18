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
package com.cloud.hypervisor.kvm.resource.wrapper;

import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import com.cloud.hypervisor.kvm.storage.KVMStoragePool;
import com.cloud.utils.exception.CloudRuntimeException;
import com.cloud.utils.script.Script;
import org.junit.Test;

public class LibvirtAblestackRbdSnapshotOwnershipTest {
    private void inspect(String output, List<String> allowed) {
        KVMStoragePool pool = mock(KVMStoragePool.class);
        when(pool.getSourceDir()).thenReturn("rbd");
        List<String> commands = new ArrayList<>();
        try (var scripts = mockStatic(Script.class)) {
            scripts.when(() -> Script.runSimpleBashScriptWithFullResult(anyString(), anyInt())).thenAnswer(call -> {
                commands.add(call.getArgument(0)); return output;
            });
            try { LibvirtAblestackRbdRestoreHelper.checkSnapshotOwnership(pool, "original", allowed, 30); }
            finally {
                assertTrue(commands.size() == 1 && commands.get(0).contains(" snap 'ls'")
                        && !commands.get(0).contains("'purge'") && !commands.get(0).contains("'rm'") && !commands.get(0).contains("'rename'"));
            }
        }
    }

    @Test public void backupOwnedCheckpointIsAllowedButNativeSnapshotIsPreserved() {
        inspect("[{\"name\":\"nas-point\",\"protected\":false}]\n__CS_COMMAND_EXIT__=0", List.of("nas-point"));
        CloudRuntimeException error = assertThrows(CloudRuntimeException.class, () -> inspect(
                "[{\"name\":\"nas-point\"},{\"name\":\"native-user-point\"}]\n__CS_COMMAND_EXIT__=0", List.of("nas-point")));
        assertTrue(error.getMessage().contains("BACKUP_VOLUME_SNAPSHOT_EXISTS"));
    }

    @Test public void protectedCheckpointsAndUnreadableInventoriesAreRejected() {
        for (String output : List.of("[{\"name\":\"nas-point\",\"protected\":true}]\n__CS_COMMAND_EXIT__=0",
                "Permission denied\n__CS_COMMAND_EXIT__=13", "not-json\n__CS_COMMAND_EXIT__=0", "[{}]\n__CS_COMMAND_EXIT__=0")) {
            assertThrows(CloudRuntimeException.class, () -> inspect(output, List.of("nas-point")));
        }
    }

    @Test public void newlyCreatedTargetWithoutAnExistingImageHasNoNativeHistory() {
        inspect("rbd: error opening image original: (2) No such file or directory\n__CS_COMMAND_EXIT__=2", List.of());
    }
}
