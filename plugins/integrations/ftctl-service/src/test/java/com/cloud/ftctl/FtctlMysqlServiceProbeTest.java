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
package com.cloud.ftctl;

import org.junit.Assert;
import org.junit.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

public class FtctlMysqlServiceProbeTest {
    @Test
    public void reportsClassicProtocolGreeting() throws Exception {
        Assert.assertEquals("responding", greet(new byte[] {16, 0, 0, 0, 10}));
    }

    @Test
    public void rejectsProtocolErrorAndNonGreetingPackets() throws Exception {
        Assert.assertEquals("unexpected_protocol", greet(new byte[] {16, 0, 0, 0, (byte) 0xff}));
        Assert.assertEquals("unexpected_protocol", greet(new byte[] {16, 0, 0, 1, 10}));
    }

    @Test
    public void invalidEndpointIsNotProbed() {
        Assert.assertEquals("no_endpoint", FtctlMysqlServiceProbe.check("mysql.example", 3306));
        Assert.assertEquals("no_endpoint", FtctlMysqlServiceProbe.check("127.0.0.1", 0));
    }

    private String greet(byte[] reply) throws Exception {
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            Future<?> server = worker.submit(() -> {
                try (Socket connection = listener.accept()) {
                    connection.getOutputStream().write(reply);
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            });
            String result = FtctlMysqlServiceProbe.check("127.0.0.1", listener.getLocalPort());
            server.get(3, TimeUnit.SECONDS);
            return result;
        } finally {
            worker.shutdownNow();
        }
    }
}
