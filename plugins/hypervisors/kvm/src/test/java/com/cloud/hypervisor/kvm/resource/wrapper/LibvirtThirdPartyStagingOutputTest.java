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
package com.cloud.hypervisor.kvm.resource.wrapper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import org.apache.logging.log4j.LogManager;
import org.junit.Test;
import com.cloud.utils.script.Script;

public class LibvirtThirdPartyStagingOutputTest {
    @Test public void capacityAndExpectedValidationFailureKeepTheirOutput() {
        for (int exit : new int[] {0, 1}) {
            var parser = LibvirtAblestackThirdPartyStagingCommandWrapper.stagingOutputParser();
            Script script = new Script("/bin/bash", 10000, LogManager.getLogger(getClass()));
            script.add("-c", "printf '%s\\n' '" + (exit == 0 ? "1024" : "Staging path is not writable") + "'; exit " + exit);
            assertNull(script.executeIgnoreExitValue(parser, 1));
            assertEquals(exit, script.getExitValue());
            assertEquals(exit == 0 ? "1024" : "Staging path is not writable", parser.getLines().trim());
        }
    }

    @Test public void unexpectedNonzeroExitPreservesTheReasonInsteadOfClosedStream() {
        var parser = LibvirtAblestackThirdPartyStagingCommandWrapper.stagingOutputParser();
        Script script = new Script("/bin/bash", 10000, LogManager.getLogger(getClass()));
        script.add("-c", "printf '%s\\n' 'filesystem unavailable' >&2; exit 2");
        String error = script.executeIgnoreExitValue(parser, 1);
        assertEquals(2, script.getExitValue());
        assertTrue(error, error.contains("filesystem unavailable"));
        assertFalse(error, error.contains("Stream closed"));
    }
}
