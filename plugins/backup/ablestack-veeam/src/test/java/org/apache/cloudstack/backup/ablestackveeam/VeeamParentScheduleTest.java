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
package org.apache.cloudstack.backup.ablestackveeam;

import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

import com.cloud.utils.Pair;
import com.cloud.utils.exception.CloudRuntimeException;

public class VeeamParentScheduleTest {
    private static class StubClient extends AblestackVeeamSshClient {
        private final List<String> commands = new ArrayList<>();
        private Pair<Boolean, String> result = new Pair<>(true, "SCHEDULE_DISABLED");

        StubClient() {
            super("veeam.example", "test", "test");
        }

        @Override
        protected Pair<Boolean, String> executePowerShellCommands(List<String> cmds) {
            commands.addAll(cmds);
            return result;
        }
    }

    @Test
    public void disablesOnlyTheExactParentJobAutomaticSchedule() {
        StubClient client = new StubClient();

        client.ensureParentJobScheduleDisabled("veeam-ablecube1");

        String script = String.join("\n", client.commands);
        assertTrue(script.contains("$name='veeam-ablecube1'"));
        assertTrue(script.contains("$_.Name -ceq $name"));
        assertTrue(script.contains("Set-VBRComputerBackupJob -Job $job -EnableSchedule:$false"));
        assertTrue(script.contains("ScheduleEnabled -ne $false"));
    }

    @Test
    public void rejectsUnconfirmedOrInvalidSchedule() {
        StubClient client = new StubClient();
        client.result = new Pair<>(true, "NO_CONFIRMATION");

        assertThrows(CloudRuntimeException.class, () -> client.ensureParentJobScheduleDisabled("veeam-ablecube1"));
        assertThrows(CloudRuntimeException.class, () -> client.ensureParentJobScheduleDisabled(""));
    }

    @Test
    public void startsOnlyWhenTheExactParentIsIdleAndNotRecent() {
        StubClient client = new StubClient();
        client.result = new Pair<>(true, "PARENT_STARTED");

        assertTrue(client.startParentJobIfIdle("veeam-ablecube1"));

        String script = String.join("\n", client.commands);
        assertTrue(script.contains("$_.Name -ceq $name"));
        assertTrue(script.contains("$_.JobId -eq [string]$job.Id"));
        assertTrue(script.contains("PARENT_ACTIVE"));
        assertTrue(script.contains("PARENT_RECENT"));
        assertTrue(script.contains("CreationTime.ToUniversalTime() -gt [DateTime]::UtcNow.AddSeconds(-45)"));
        assertTrue(script.contains("Start-VBRComputerBackupJob -Job $job -RunAsync"));
        client.result = new Pair<>(true, "PARENT_ACTIVE");
        org.junit.Assert.assertFalse(client.startParentJobIfIdle("veeam-ablecube1"));
        client.result = new Pair<>(true, "PARENT_RECENT");
        org.junit.Assert.assertFalse(client.startParentJobIfIdle("veeam-ablecube1"));
        client.result = new Pair<>(true, "UNCONFIRMED");
        assertThrows(CloudRuntimeException.class, () -> client.startParentJobIfIdle("veeam-ablecube1"));
    }
}
