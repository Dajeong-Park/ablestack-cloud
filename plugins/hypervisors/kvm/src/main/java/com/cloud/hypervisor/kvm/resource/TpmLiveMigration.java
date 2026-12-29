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
package com.cloud.hypervisor.kvm.resource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.Callable;

import org.libvirt.Connect;
import org.libvirt.Domain;
import org.libvirt.DomainInfo;
import com.cloud.vm.VirtualMachine.PowerState;

import com.cloud.agent.api.to.VirtualMachineTO;
import com.cloud.vm.KvmTpmConfig;

/** Native QEMU swtpm migration, restricted to the qualified transient-domain stack. */
public final class TpmLiveMigration {
    public static final String KEY = "host.tpm.live";
    private static final Path ROOT = Path.of("/var/lib/libvirt/swtpm");

    private TpmLiveMigration() { }

    public static String capability(LibvirtComputingResource resource) {
        try {
            String caps = resource.runTpmCommand("/usr/bin/swtpm", "socket", "--print-capabilities");
            String versions = resource.runTpmCommand("/usr/bin/virsh", "-c", "qemu:///system", "version", "--daemon");
            return compatible(caps, versions) && Files.isDirectory(ROOT, LinkOption.NOFOLLOW_LINKS)
                    && Files.isWritable(ROOT) && Files.isReadable(Path.of("/etc/pki/libvirt/clientcert.pem"))
                    && Files.isReadable(Path.of("/etc/pki/libvirt/servercert.pem")) ? "tls-p2p-v1" : "";
        } catch (Exception unavailable) {
            return "";
        }
    }

    static boolean compatible(String caps, String versions) {
        return caps.contains("cmdarg-migration") && caps.contains("tpm-2.0")
                && caps.contains("\"0.8.0\"") && versions.lines().anyMatch(s -> s.endsWith("QEMU 11.1.4"))
                && versions.lines().filter(s -> s.endsWith("11.10.0")).count() >= 2;
    }

    private static Path directory(String uuid) throws IOException {
        if (uuid == null || !uuid.matches("[0-9a-f-]{36}") || !UUID.fromString(uuid).toString().equals(uuid)) {
            throw new IOException("vTPM: invalid domain UUID");
        }
        return ROOT.resolve(uuid);
    }

    public static void preflight(LibvirtComputingResource resource, VirtualMachineTO vm, boolean incoming) throws IOException {
        KvmTpmConfig tpm = KvmTpmConfig.resolve(vm.getDetails(), false);
        if (!tpm.isEnabled()) { return; }
        if (!"2.0".equals(tpm.getVersion()) || capability(resource).isEmpty()) {
            throw new IOException("vTPM: need TPM 2.0, QEMU 11.1.4, libvirt 11.10.0, swtpm 0.8.0, TLS and local state storage");
        }
        Path dir = directory(vm.getUuid());
        if (incoming && !Files.notExists(dir, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("vTPM: destination already has state for this UUID; reconcile ownership first");
        }
        if (!incoming) {
            Path state = dir.resolve("tpm2/tpm2-00.permall");
            if (!privateState(state)) {
                throw new IOException("vTPM: missing or unsafe source state");
            }
        }
    }

    // Failed enumeration, incoming, paused and migrating domains are never negative evidence.
    public static PowerState ownership(Connect conn, String name, String uuid) throws Exception {
        return ownership(conn, name, uuid, true);
    }

    private static PowerState ownership(Connect conn, String name, String uuid, boolean local) throws Exception {
        Path state = directory(uuid).resolve("tpm2/tpm2-00.permall");
        for (int id : conn.listDomains()) {
            Domain vm = conn.domainLookupByID(id);
            try {
                boolean named = name.equals(vm.getName());
                boolean identified = uuid.equals(vm.getUUIDString());
                if (!named && !identified) { continue; }
                if (!named || !identified || vm.getInfo().state != DomainInfo.DomainState.VIR_DOMAIN_RUNNING
                        || vm.getJobInfo().getType() != 0
                        || (local && !privateState(state))
                        || !vm.getXMLDesc(0).contains("<backend type='emulator' version='2.0' persistent_state='yes'")) {
                    return PowerState.PowerUnknown;
                }
                return PowerState.PowerOn;
            } finally {
                vm.free();
            }
        }
        return PowerState.PowerOff;
    }

    static boolean privateState(Path state) throws IOException {
        return Files.isRegularFile(state, LinkOption.NOFOLLOW_LINKS) && state.toRealPath().equals(state)
                && Files.size(state) > 0 && (((int) Files.getAttribute(state, "unix:mode")) & 0077) == 0;
    }

    private static Path intentPath(String uuid) throws IOException {
        return Path.of("/run", "mold-vtpm-" + directory(uuid).getFileName() + ".intent");
    }

    public static void recordIntent(String uuid, String token, String uri) throws IOException {
        Files.writeString(intentPath(uuid), UUID.fromString(token) + " " + uri,
                java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE);
    }

    public static void finishIntent(String uuid, String token) throws IOException {
        Path file = intentPath(uuid);
        if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                && Files.readString(file).startsWith(UUID.fromString(token) + " ")) {
            Files.deleteIfExists(file);
        }
    }

    // Recheck the running peer over TLS before retiring state after a lost response.
    public static synchronized PowerState reconcile(Connect local, String name, String uuid,
            String token, String peer) throws Exception {
        PowerState src = ownership(local, name, uuid);
        Path file = intentPath(uuid);
        if (Files.notExists(file)) {
            return src == PowerState.PowerOff && !Files.notExists(directory(uuid)) ? PowerState.PowerUnknown : src;
        }
        String uri = "qemu+tls://" + peer + "/system";
        if (!peer.matches("[a-zA-Z0-9.:-]+") || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                || !Files.readString(file).equals(UUID.fromString(token) + " " + uri)) {
            return PowerState.PowerUnknown;
        }
        Connect remote = new Connect(uri, false);
        try {
            PowerState dst = ownership(remote, name, uuid, false);
            if (src == PowerState.PowerOff && dst == PowerState.PowerOn) {
                Domain owner = remote.domainLookupByUUIDString(uuid);
                try {
                    retireSource(local, owner, uuid);
                } finally {
                    owner.free();
                }
                if (!Files.notExists(directory(uuid))) { return PowerState.PowerUnknown; }
            } else if (src != PowerState.PowerOn || dst != PowerState.PowerOff) {
                return PowerState.PowerUnknown;
            }
            finishIntent(uuid, token);
            return src;
        } finally {
            remote.close();
        }
    }

    public static Callable<Domain> worker(Domain source, Connect destination, String uri, String xml,
            String uuid, int speed) {
        return () -> {
            if (!uri.matches("qemu\\+tls://[a-zA-Z0-9.\\[\\]:-]+/system") || source.isPersistent() != 0
                    || !uuid.equals(source.getUUIDString()) || !xml.contains("<tpm model=")
                    || !xml.contains("<backend type='emulator' version='2.0' persistent_state='yes'")) {
                throw new IOException("vTPM: unsupported transport, identity or TPM backend");
            }
            // Use libvirt's authenticated P2P tunnel for the entire stream. Never put XML in argv or a file.
            ProcessBuilder builder = new ProcessBuilder("/usr/bin/virsh", "-c", "qemu:///system", "migrate",
                    "--live", "--p2p", "--tunnelled", "--change-protection", "--abort-on-error",
                    "--xml", "/dev/stdin", uuid, uri);
            if (speed > 0) {
                builder.command().add("--bandwidth");
                builder.command().add(Integer.toString(speed));
            }
            Process process = builder.redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            try {
                try (var input = process.getOutputStream()) {
                    input.write(xml.getBytes(StandardCharsets.UTF_8));
                }
                String error = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
                if (process.waitFor() != 0) {
                    throw new IOException("vTPM: encrypted live migration failed (" + failure(error) + ")");
                }
                Domain target = destination.domainLookupByUUIDString(uuid);
                if (target.isActive() != 1 || !uuid.equals(target.getUUIDString())) {
                    target.free();
                    throw new IOException("vTPM: destination ownership unconfirmed");
                }
                return target;
            } finally {
                if (process.isAlive()) { process.destroy(); }
            }
        };
    }

    static String failure(String error) {
        for (String hint : new String[]{"TLS", "certificate", "cancel", "aborted", "TPM", "NVRAM",
                "unsupported", "invalid argument", "Permission denied", "cannot read", "timed out"}) {
            if (error.contains(hint)) { return hint; }
        }
        return "check libvirt migration job";
    }

    public static void retireSource(Connect local, Domain target, String uuid) throws Exception {
        if (target.isActive() != 1 || !uuid.equals(target.getUUIDString())) { return; }
        for (int id : local.listDomains()) {
            Domain running = local.domainLookupByID(id);
            try {
                if (uuid.equals(running.getUUIDString())) { return; }
            } finally {
                running.free();
            }
        }
        Path dir = directory(uuid);
        Path state = dir.resolve("tpm2");
        if (Files.notExists(dir) || !state.toRealPath().equals(state)) { return; }
        // Never recursively remove unknown files or another guest's directory.
        Files.deleteIfExists(state.resolve("tpm2-00.permall"));
        Files.deleteIfExists(state.resolve(".lock"));
        Files.delete(state);
        Files.delete(dir);
    }
}
