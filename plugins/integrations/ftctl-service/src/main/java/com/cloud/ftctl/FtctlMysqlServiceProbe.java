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

import com.cloud.utils.net.NetUtils;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;

/** Bounded, credential-free check of a MySQL classic protocol greeting. */
final class FtctlMysqlServiceProbe {
    private static final int TIMEOUT_MILLIS = 1200;

    private FtctlMysqlServiceProbe() {
    }

    static String check(String address, int port) {
        if (address == null || !NetUtils.isValidIp4(address) || port < 1 || port > 65535) {
            return "no_endpoint";
        }
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(address, port), TIMEOUT_MILLIS);
            socket.setSoTimeout(TIMEOUT_MILLIS);
            InputStream input = socket.getInputStream();
            byte[] header = input.readNBytes(4);
            if (header.length != 4 || header[3] != 0) {
                return "unexpected_protocol";
            }
            int size = Byte.toUnsignedInt(header[0]) + (Byte.toUnsignedInt(header[1]) << 8) +
                    (Byte.toUnsignedInt(header[2]) << 16);
            return size >= 10 && input.read() == 10 ? "responding" : "unexpected_protocol";
        } catch (IOException e) {
            return "unreachable";
        }
    }
}
