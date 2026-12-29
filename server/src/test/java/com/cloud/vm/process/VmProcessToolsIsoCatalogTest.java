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
package com.cloud.vm.process;

import static org.junit.Assert.assertEquals;

import java.util.HashMap;
import java.util.Map;

import org.junit.Test;

public class VmProcessToolsIsoCatalogTest {
    private static final String ZONE = "11111111-1111-4111-8111-111111111111";
    private static final String ROCKY = "22222222-2222-4222-8222-222222222222";
    private static final String UBUNTU = "33333333-3333-4333-8333-333333333333";
    private static final String DEBIAN = "44444444-4444-4444-8444-444444444444";
    private static final String WINDOWS = "55555555-5555-4555-8555-555555555555";
    private static final String OTHER_ROCKY = "66666666-6666-4666-8666-666666666666";
    private static final String CHECKSUM = "b".repeat(128);
    private static final String ALL = "[\"" + ROCKY + "\",\"" + UBUNTU + "\",\"" + DEBIAN + "\",\"" + WINDOWS + "\"]";

    private static VmProcessToolsIsoCatalog.IsoMetadata iso(String name, boolean inZone) {
        return new VmProcessToolsIsoCatalog.IsoMetadata(name, "x86_64", CHECKSUM, true, true, false, inZone);
    }

    private static Map<String, VmProcessToolsIsoCatalog.IsoMetadata> media() {
        Map<String, VmProcessToolsIsoCatalog.IsoMetadata> entries = new HashMap<>();
        entries.put(ROCKY, iso("ABLESTACK-Tools-Process-rocky-89806b1", true));
        entries.put(UBUNTU, iso("ABLESTACK-Tools-ubuntu-process-9-89806b1.iso", true));
        entries.put(DEBIAN, iso("ABLESTACK-Tools-Process-debian-89806b1", true));
        entries.put(WINDOWS, iso("ABLESTACK-Tools-Process-windows-89806b1", true));
        return entries;
    }

    private static Map<String, String> os(String id, String version, String product) {
        return Map.of("family", "mswindows".equals(id) ? "windows" : "unixware".equals(id) || "openserver".equals(id) ? id : "solaris".equals(id) ? "solaris" : "omnios".equals(id) ? "omnios" : "netbsd".equals(id) ? "netbsd" : "openbsd".equals(id) ? "openbsd" : "freebsd".equals(id) ? "freebsd" : "linux", "id", id,
                "version", version, "productType", product, "arch", "x86_64");
    }

    private static Map<String, String> resolve(String catalog, String id, String version, String product,
            String registered, Map<String, VmProcessToolsIsoCatalog.IsoMetadata> media) {
        return VmProcessToolsIsoCatalog.resolve(catalog, ZONE, os(id, version, product), registered, media::get);
    }

    private static String status(String catalog, String id, String version, String product, String registered,
            Map<String, VmProcessToolsIsoCatalog.IsoMetadata> media) {
        return resolve(catalog, id, version, product, registered, media).get("status");
    }

    @Test public void uuidOnlyCatalogUsesCloudIsoFamilyForAllSupportedVersions() {
        Map<String, VmProcessToolsIsoCatalog.IsoMetadata> media = media();
        for (String version : new String[] {"8.10", "9.7", "9.8", "10.2"}) {
            assertEquals(ROCKY, resolve(ALL, "rocky", version, "none",
                    "Rocky Linux " + version.split("\\.")[0], media).get("isoId"));
        }
        assertEquals(UBUNTU, resolve(ALL, "ubuntu", "26.04", "none", "Ubuntu 26.04 LTS", media).get("isoId"));
        assertEquals(DEBIAN, resolve(ALL, "debian", "13", "none", "Debian GNU/Linux 13 (64-bit)", media).get("isoId"));
        assertEquals(WINDOWS, resolve(ALL, "mswindows", "11", "client", "Windows 11 (64-bit)", media).get("isoId"));
        assertEquals(WINDOWS, resolve(ALL, "mswindows", "2025", "server", "Windows Server 2025 (64-bit)", media).get("isoId"));
        assertEquals("NO_MATCH", status(ALL, "rhel", "9.6", "none", "Red Hat Enterprise Linux 9", media));
        assertEquals(CHECKSUM, resolve(ALL, "rocky", "9.8", "none", "Rocky Linux 9", media).get("checksum"));
        assertEquals("ABLESTACK-Tools-Process-rocky-89806b1",
                resolve(ALL, "rocky", "9.8", "none", "Rocky Linux 9", media).get("name"));
    }

    @Test public void unknownStaleAndUnsupportedGuestsDoNotRecommend() {
        Map<String, VmProcessToolsIsoCatalog.IsoMetadata> media = media();
        assertEquals("NOT_CONFIGURED", status("[]", "rocky", "9.8", "none", "Rocky Linux 9", media));
        assertEquals("OS_MISMATCH", status(ALL, "rocky", "9.8", "none", "Rocky Linux 8", media));
        assertEquals("OS_MISMATCH", status(ALL, "rocky", "9.8", "none", null, media));
        assertEquals("UNSUPPORTED_OS", status(ALL, "rocky", "11.1", "none", "Rocky Linux 11", media));
        assertEquals("UNSUPPORTED_OS", status(ALL, "debian", "11", "none", "Debian GNU/Linux 11", media));
        assertEquals("OS_UNKNOWN", VmProcessToolsIsoCatalog.resolve(ALL, ZONE,
                Map.of("family", "unknown", "id", "unknown", "version", "unknown", "arch", "unsupported"),
                "Windows 11", media::get).get("status"));
    }

    @Test public void unreachableQgaCanOfferExplicitRegisteredOsInstallationHint() {
        Map<String, VmProcessToolsIsoCatalog.IsoMetadata> media = media();
        Map<String, String> selected = VmProcessToolsIsoCatalog.resolveForInstallation(ALL, ZONE, Map.of(),
                "Windows Server 2022", "x86_64", "QGA_UNREACHABLE", media::get);
        assertEquals(WINDOWS, selected.get("isoId"));
        assertEquals("REGISTERED_OS", selected.get("selectionSource"));
        assertEquals("Windows Server 2022", selected.get("registeredOsName"));
        assertEquals(UBUNTU, VmProcessToolsIsoCatalog.resolveForInstallation(ALL, ZONE, null,
                "Ubuntu 24.04", "x86_64", "QGA_UNREACHABLE", media::get).get("isoId"));
    }

    @Test public void installationHintNeverMasksObservedMismatchOrHostFailure() {
        Map<String, VmProcessToolsIsoCatalog.IsoMetadata> media = media();
        assertEquals("OS_MISMATCH", VmProcessToolsIsoCatalog.resolveForInstallation(ALL, ZONE,
                os("ubuntu", "22.04", "none"), "Ubuntu 24.04", "x86_64", "QGA_UNREACHABLE", media::get).get("status"));
        assertEquals("OS_UNKNOWN", VmProcessToolsIsoCatalog.resolveForInstallation(ALL, ZONE, null,
                "Ubuntu 24.04", "x86_64", "CHECK_FAILED", media::get).get("status"));
        assertEquals("OS_UNKNOWN", VmProcessToolsIsoCatalog.resolveForInstallation(ALL, ZONE, null,
                "Ubuntu 24.04", "aarch64", "QGA_UNREACHABLE", media::get).get("status"));
        assertEquals("UNSUPPORTED_OS", VmProcessToolsIsoCatalog.resolveForInstallation(ALL, ZONE, null,
                "Debian 11", "x86_64", "QGA_UNREACHABLE", media::get).get("status"));
        assertEquals("OS_UNKNOWN", VmProcessToolsIsoCatalog.resolveForInstallation(ALL, ZONE, null,
                "Other Linux", "x86_64", "QGA_UNREACHABLE", media::get).get("status"));
    }

    @Test public void onlyIsosInTheVmZoneCanMatch() {
        Map<String, VmProcessToolsIsoCatalog.IsoMetadata> media = media();
        media.put(ROCKY, iso("ABLESTACK-Tools-Process-rocky-89806b1", false));
        assertEquals("OUT_OF_ZONE", status(ALL, "rocky", "9.8", "none", "Rocky Linux 9", media));
        media.put(OTHER_ROCKY, iso("ABLESTACK-Tools-Process-rocky-89806b1", true));
        assertEquals(OTHER_ROCKY, resolve(ALL.substring(0, ALL.length() - 1) + ",\"" + OTHER_ROCKY + "\"]",
                "rocky", "9.8", "none", "Rocky Linux 9", media).get("isoId"));
    }

    @Test public void legacyEntriesMigrateByIsoUuid() {
        Map<String, VmProcessToolsIsoCatalog.IsoMetadata> media = media();
        String old = "[{\"isoId\":\"" + ROCKY + "\",\"osVersion\":\"9.8\"},"
                + "{\"isoId\":\"" + ROCKY + "\",\"osVersion\":\"10.2\"}]";
        assertEquals(ROCKY, resolve(old, "rocky", "8.10", "none", "Rocky Linux 8", media).get("isoId"));
        assertEquals("INVALID_CONFIG", status("[{\"isoId\":\"" + ROCKY + "\"},\"" + UBUNTU + "\"]",
                "rocky", "9.8", "none", "Rocky Linux 9", media));
    }

    @Test public void invalidOrAmbiguousCloudMediaFailsClosed() {
        Map<String, VmProcessToolsIsoCatalog.IsoMetadata> media = media();
        assertEquals("INVALID_CONFIG", status("bad", "rocky", "9.8", "none", "Rocky Linux 9", media));
        assertEquals("INVALID_CONFIG", status("[{}]", "rocky", "9.8", "none", "Rocky Linux 9", media));
        assertEquals("MATCHED", status("[\"" + ROCKY + "\",\"" + ROCKY + "\"]",
                "rocky", "9.8", "none", "Rocky Linux 9", media));
        assertEquals("INVALID_CONFIG", status("[\"not-a-uuid\"]", "rocky", "9.8", "none", "Rocky Linux 9", media));
        media.put(OTHER_ROCKY, iso("ABLESTACK-Tools-Process-rocky-89806b1", true));
        assertEquals("AMBIGUOUS", status(ALL.substring(0, ALL.length() - 1) + ",\"" + OTHER_ROCKY + "\"]",
                "rocky", "9.8", "none", "Rocky Linux 9", media));
        media.put(ROCKY, iso("Untrusted ISO", true));
        assertEquals("NO_MATCH", status(ALL, "rocky", "9.8", "none", "Rocky Linux 9", media));
        media.put(ROCKY, new VmProcessToolsIsoCatalog.IsoMetadata(
                "ABLESTACK-Tools-Process-rocky-89806b1", "x86_64", null, true, true, true, true));
        assertEquals("INVALID_MEDIA", status(ALL, "rocky", "9.8", "none", "Rocky Linux 9", media));
        media.put(ROCKY, new VmProcessToolsIsoCatalog.IsoMetadata(
                "ABLESTACK-Tools-Process-rocky-89806b1", "aarch64", null, true, true, false, true));
        assertEquals("INVALID_MEDIA", status(ALL, "rocky", "9.8", "none", "Rocky Linux 9", media));
    }

    @Test public void deletedRockyReferenceDoesNotBlockWindowsOrAnotherZone() {
        Map<String, VmProcessToolsIsoCatalog.IsoMetadata> media = media();
        media.put(ROCKY, new VmProcessToolsIsoCatalog.IsoMetadata(
                "ABLESTACK-Tools-Process-rocky-89806b1", "x86_64", CHECKSUM, true, false, false, false));
        assertEquals("DELETED", status(ALL, "rocky", "10.2", "none", "Rocky Linux 10", media));
        assertEquals(WINDOWS, resolve(ALL, "mswindows", "2022", "server", "Windows Server 2022", media).get("isoId"));
        media.put(OTHER_ROCKY, iso("ABLESTACK-Tools-Process-rocky-89806b1", true));
        assertEquals(OTHER_ROCKY, resolve(ALL.substring(0, ALL.length() - 1) + ",\"" + OTHER_ROCKY + "\"]",
                "rocky", "10.2", "none", "Rocky Linux 10", media).get("isoId"));
    }

    @Test public void verifiedManagedMediaUsesManifestSupportAndDoesNotDependOnDisplayName() {
        Map<String, VmProcessToolsIsoCatalog.IsoMetadata> media = media();
        media.put(ROCKY, iso("Friendly display name", true));
        String sha = "a".repeat(64);
        String manifest = "{\"schemaVersion\":1,\"sourceCommit\":\"" + "c".repeat(40)
                + "\",\"workflowRunId\":\"123\",\"artifacts\":[{\"family\":\"rocky\",\"arch\":\"x86_64\","
                + "\"versions\":[\"10.x\"],\"path\":\"test.iso\",\"sha256\":\"" + sha + "\",\"bytes\":42}]}";
        var release = VmProcessToolsIsoRegistry.fromManifest(ROCKY, "rocky", manifest, sha + "  test.iso\n").activated();
        assertEquals(release.revision(), VmProcessToolsIsoCatalog.resolveForInstallation(ALL, ZONE, os("rocky", "10.2", "none"),
                "Rocky Linux 10", "x86_64", "RPC_DISABLED", media::get, family -> release).get("revision"));
        assertEquals("UNSUPPORTED_OS", VmProcessToolsIsoCatalog.resolveForInstallation(ALL, ZONE, os("rocky", "9.8", "none"),
                "Rocky Linux 9", "x86_64", "RPC_DISABLED", media::get, family -> release).get("status"));
        org.junit.Assert.assertThrows(com.cloud.exception.InvalidParameterValueException.class,
                () -> VmProcessToolsIsoRegistry.fromManifest(ROCKY, "rocky", manifest, CHECKSUM + "  test.iso"));
    }

    @Test public void secondaryStorageSha256AnswerUsesCloudDigestSyntax() {
        String sha256 = "a".repeat(64);
        org.junit.Assert.assertTrue(VmProcessToolsIsoRegistry.matchesSha256(sha256, "{SHA-256}" + sha256));
        org.junit.Assert.assertFalse(VmProcessToolsIsoRegistry.matchesSha256(sha256, "{SHA-512}" + sha256));
        org.junit.Assert.assertFalse(VmProcessToolsIsoRegistry.matchesSha256(sha256, "{SHA-256}" + "b".repeat(64)));
    }

    @Test public void almaLinuxUsesItsOwnMediaAndMajorVersion() {
        String alma = "77777777-7777-4777-8777-777777777777";
        String catalog = "[\"" + alma + "\",\"" + ROCKY + "\"]";
        Map<String, VmProcessToolsIsoCatalog.IsoMetadata> entries = media();
        entries.put(alma, iso("ABLESTACK-Tools-almalinux-process-315-89806b1.iso", true));
        for (String version : new String[]{"8.10", "9.9", "10.3"}) {
            String label = "AlmaLinux " + version.split("\\.")[0];
            assertEquals(alma, resolve(catalog, "almalinux", version, "none", label, entries).get("isoId"));
            assertEquals(alma, VmProcessToolsIsoCatalog.resolveForInstallation(catalog, ZONE, Map.of(), label,
                    "x86_64", "QGA_UNREACHABLE", entries::get).get("isoId"));
        }
        assertEquals("OS_MISMATCH", status(catalog, "almalinux", "10.3", "none", "Rocky Linux 10", entries));
        assertEquals("OS_MISMATCH", status(catalog, "almalinux", "10.3", "none", "AlmaLinux 9", entries));
        assertEquals("OS_MISMATCH", status(catalog, "rocky", "9.9", "none", "AlmaLinux 9", entries));
    }

    @Test public void openbsdUsesItsOwnMediaAndExactVersion() {
        String openbsd = "77777777-7777-4777-8777-777777777777";
        String catalog = "[\"" + openbsd + "\",\"" + ROCKY + "\"]";
        Map<String, VmProcessToolsIsoCatalog.IsoMetadata> entries = media();
        entries.put(openbsd, iso("ABLESTACK-Tools-openbsd-process-315-89806b1.iso", true));
        for (String version : new String[]{"8.0", "7.9"}) {
            String label = "OpenBSD " + version + " (64-bit)";
            assertEquals(openbsd, resolve(catalog, "openbsd", version, "none", label, entries).get("isoId"));
            assertEquals(openbsd, VmProcessToolsIsoCatalog.resolveForInstallation(catalog, ZONE, Map.of(), label,
                    "x86_64", "QGA_UNREACHABLE", entries::get).get("isoId"));
        }
        assertEquals("OS_MISMATCH", status(catalog, "openbsd", "8.0", "none", "OpenBSD 7.9 (64-bit)", entries));
    }
    @Test public void netbsdUsesItsOwnMediaAndExactVersion() {
        String netbsd = "77777777-7777-4777-8777-777777777777";
        String catalog = "[\"" + netbsd + "\",\"" + ROCKY + "\"]";
        Map<String, VmProcessToolsIsoCatalog.IsoMetadata> entries = media();
        entries.put(netbsd, iso("ABLESTACK-Tools-netbsd-process-315-89806b1.iso", true));
        for (String version : new String[]{"11.1", "10.2"}) {
            String label = "NetBSD " + version + " (64-bit)";
            assertEquals(netbsd, resolve(catalog, "netbsd", version, "none", label, entries).get("isoId"));
            assertEquals(netbsd, VmProcessToolsIsoCatalog.resolveForInstallation(catalog, ZONE, Map.of(), label,
                    "x86_64", "QGA_UNREACHABLE", entries::get).get("isoId"));
        }
        assertEquals("OS_MISMATCH", status(catalog, "netbsd", "11.1", "none", "NetBSD 10.2 (64-bit)", entries));
    }

    @Test public void omniosUsesItsOwnMediaAndExactVersion() {
        String omnios = "77777777-7777-4777-8777-777777777777";
        String catalog = "[\"" + omnios + "\",\"" + ROCKY + "\"]";
        Map<String, VmProcessToolsIsoCatalog.IsoMetadata> entries = media();
        entries.put(omnios, iso("ABLESTACK-Tools-omnios-process-315-89806b1.iso", true));
        for (String version : new String[]{"r151054r", "r151060", "r151058"}) {
            String label = "OmniOS " + version + " (64-bit)";
            assertEquals(omnios, resolve(catalog, "omnios", version, "none", label, entries).get("isoId"));
            assertEquals(omnios, VmProcessToolsIsoCatalog.resolveForInstallation(catalog, ZONE, Map.of(), label,
                    "x86_64", "QGA_UNREACHABLE", entries::get).get("isoId"));
        }
        assertEquals("OS_MISMATCH", status(catalog, "omnios", "r151054r", "none", "OmniOS r151060 (64-bit)", entries));
    }
    @Test public void xinuosMediaAreNotInterchangeable() {
        Map<String, VmProcessToolsIsoCatalog.IsoMetadata> entries = media();
        entries.put(ROCKY, iso("ABLESTACK-Tools-unixware-process-315-89806b1.iso", true));
        entries.put(DEBIAN, iso("ABLESTACK-Tools-openserver-process-315-89806b1.iso", true));
        String uw = "UnixWare 7 (32-bit)";
        String os = "OpenServer 6 (32-bit)";
        assertEquals(ROCKY, resolve(ALL, "unixware", "7.1.4", "none", uw, entries).get("isoId"));
        assertEquals(DEBIAN, resolve(ALL, "openserver", "6.0.0", "none", os, entries).get("isoId"));
        assertEquals(ROCKY, resolve(ALL, "unixware", "7", "none", uw, entries).get("isoId"));
        assertEquals(DEBIAN, resolve(ALL, "openserver", "6", "none", os, entries).get("isoId"));
        assertEquals("OS_MISMATCH", status(ALL, "unixware", "7", "none", os, entries));
        assertEquals("OS_MISMATCH", status(ALL, "openserver", "6", "none", "OpenServer 5 (32-bit)", entries));
    }

    @Test public void solarisUsesItsOwnMediaAndExactVersion() {
        String solaris = "77777777-7777-4777-8777-777777777777";
        String catalog = "[\"" + solaris + "\",\"" + ROCKY + "\"]";
        Map<String, VmProcessToolsIsoCatalog.IsoMetadata> entries = media();
        entries.put(solaris, iso("ABLESTACK-Tools-solaris-process-315-89806b1.iso", true));
        for (String version : new String[]{"11.4.90", "10"}) {
            String label = "Solaris " + version + ("10".equals(version) ? " 1/13 (64-bit)" : " CBE (64-bit)");
            assertEquals(solaris, resolve(catalog, "solaris", version, "none", label, entries).get("isoId"));
            assertEquals(solaris, VmProcessToolsIsoCatalog.resolveForInstallation(catalog, ZONE, Map.of(), label,
                    "x86_64", "QGA_UNREACHABLE", entries::get).get("isoId"));
        }
        assertEquals("OS_MISMATCH", status(catalog, "solaris", "11.4.90", "none", "Solaris 11.4.89 CBE (64-bit)", entries));
    }

    @Test public void freebsdUsesItsOwnMediaAndMajorVersion() {
        String freebsd = "77777777-7777-4777-8777-777777777777";
        String catalog = "[\"" + freebsd + "\",\"" + ROCKY + "\"]";
        Map<String, VmProcessToolsIsoCatalog.IsoMetadata> entries = media();
        entries.put(freebsd, iso("ABLESTACK-Tools-freebsd-process-315-89806b1.iso", true));
        for (String version : new String[]{"14.5", "15.2"}) {
            String label = "FreeBSD " + version.split("\\.")[0] + " (64-bit)";
            assertEquals(freebsd, resolve(catalog, "freebsd", version, "none", label, entries).get("isoId"));
            assertEquals(freebsd, VmProcessToolsIsoCatalog.resolveForInstallation(catalog, ZONE, Map.of(), label,
                    "x86_64", "QGA_UNREACHABLE", entries::get).get("isoId"));
        }
        assertEquals("OS_MISMATCH", status(catalog, "freebsd", "15", "none", "Rocky Linux 10", entries));
        assertEquals("OS_MISMATCH", status(catalog, "freebsd", "15", "none", "FreeBSD 14 (64-bit)", entries));
        assertEquals("OS_MISMATCH", status(catalog, "rocky", "9.9", "none", "FreeBSD 14 (64-bit)", entries));
        assertEquals("OS_MISMATCH", status(catalog, "freebsd", "15", "none", "FreeBSD 15 (preview)", entries));
    }

    @Test public void fedoraUsesItsOwnMediaAndMajorVersion() {
        String fedora = "77777777-7777-4777-8777-777777777777";
        String catalog = "[\"" + fedora + "\",\"" + ROCKY + "\"]";
        Map<String, VmProcessToolsIsoCatalog.IsoMetadata> entries = media();
        entries.put(fedora, iso("ABLESTACK-Tools-fedora-process-315-89806b1.iso", true));
        for (String version : new String[]{"44", "45"}) {
            String label = "Fedora Linux " + version.split("\\.")[0];
            assertEquals(fedora, resolve(catalog, "fedora", version, "none", label, entries).get("isoId"));
            assertEquals(fedora, VmProcessToolsIsoCatalog.resolveForInstallation(catalog, ZONE, Map.of(), label,
                    "x86_64", "QGA_UNREACHABLE", entries::get).get("isoId"));
        }
        assertEquals("OS_MISMATCH", status(catalog, "fedora", "45", "none", "Rocky Linux 10", entries));
        assertEquals("OS_MISMATCH", status(catalog, "fedora", "45", "none", "Fedora Linux 44", entries));
        assertEquals("OS_MISMATCH", status(catalog, "rocky", "9.9", "none", "Fedora Linux 44", entries));
        assertEquals("OS_MISMATCH", status(catalog, "fedora", "45", "none", "Fedora Linux 45 (preview)", entries));
    }

    @Test public void centosStreamUsesItsOwnMediaAndMajorVersion() {
        String oracle = "77777777-7777-4777-8777-777777777777";
        String catalog = "[\"" + oracle + "\",\"" + ROCKY + "\"]";
        Map<String, VmProcessToolsIsoCatalog.IsoMetadata> entries = media();
        entries.put(oracle, iso("ABLESTACK-Tools-centosstream-process-315-89806b1.iso", true));
        for (String version : new String[]{"9", "10"}) {
            String label = "CentOS Stream " + version.split("\\.")[0];
            assertEquals(oracle, resolve(catalog, "centos", version, "none", label, entries).get("isoId"));
            assertEquals(oracle, VmProcessToolsIsoCatalog.resolveForInstallation(catalog, ZONE, Map.of(), label,
                    "x86_64", "QGA_UNREACHABLE", entries::get).get("isoId"));
        }
        assertEquals("OS_MISMATCH", status(catalog, "centos", "10", "none", "Rocky Linux 10", entries));
        assertEquals("OS_MISMATCH", status(catalog, "centos", "10", "none", "CentOS Stream 9", entries));
        assertEquals("OS_MISMATCH", status(catalog, "rocky", "9.9", "none", "CentOS Stream 9", entries));
        assertEquals("OS_MISMATCH", status(catalog, "centos", "10", "none", "CentOS Stream 10 (preview)", entries));
    }

    @Test public void oracleLinuxUsesItsOwnMediaAndMajorVersion() {
        String oracle = "77777777-7777-4777-8777-777777777777";
        String catalog = "[\"" + oracle + "\",\"" + ROCKY + "\"]";
        Map<String, VmProcessToolsIsoCatalog.IsoMetadata> entries = media();
        entries.put(oracle, iso("ABLESTACK-Tools-oraclelinux-process-315-89806b1.iso", true));
        for (String version : new String[]{"8.10", "9.9", "10.3"}) {
            String label = "Oracle Linux " + version.split("\\.")[0];
            assertEquals(oracle, resolve(catalog, "ol", version, "none", label, entries).get("isoId"));
            assertEquals(oracle, VmProcessToolsIsoCatalog.resolveForInstallation(catalog, ZONE, Map.of(), label,
                    "x86_64", "QGA_UNREACHABLE", entries::get).get("isoId"));
        }
        assertEquals("OS_MISMATCH", status(catalog, "ol", "10.3", "none", "Rocky Linux 10", entries));
        assertEquals("OS_MISMATCH", status(catalog, "ol", "10.3", "none", "Oracle Linux 9", entries));
        assertEquals("OS_MISMATCH", status(catalog, "rocky", "9.9", "none", "Oracle Linux 9", entries));
    }

    @Test public void omniOsManifestAcceptsOnlySupportedReleaseNames() {
        String sha = "a".repeat(64);
        String manifest = "{\"schemaVersion\":1,\"sourceCommit\":\"" + "c".repeat(40)
                + "\",\"workflowRunId\":\"123\",\"artifacts\":[{\"family\":\"omnios\",\"arch\":\"x86_64\","
                + "\"versions\":[\"r151054r\",\"r151060\",\"r151058\"],\"path\":\"test.iso\",\"sha256\":\"" + sha + "\",\"bytes\":42}]}";
        String sums = sha + "  test.iso\n";
        var release = VmProcessToolsIsoRegistry.fromManifest(ROCKY, "omnios", manifest, sums);
        assertEquals(java.util.List.of("r151054r", "r151060", "r151058"), release.versions());
        for (String invalid : java.util.List.of("r151054", "r151061", "10.x")) {
            org.junit.Assert.assertThrows(com.cloud.exception.InvalidParameterValueException.class,
                    () -> VmProcessToolsIsoRegistry.fromManifest(ROCKY, "omnios", manifest.replace("r151054r", invalid), sums));
        }
        org.junit.Assert.assertThrows(com.cloud.exception.InvalidParameterValueException.class,
                () -> VmProcessToolsIsoRegistry.fromManifest(ROCKY, "rocky", manifest.replace("omnios", "rocky"), sums));
    }

    @Test public void enterpriseMediaMatchOnlyTheRegisteredVendorAndMajor() {
        Map<String, VmProcessToolsIsoCatalog.IsoMetadata> entries = media();
        entries.put(DEBIAN, iso("ABLESTACK-Tools-rhel-process-357-89806b1.iso", true));
        entries.put(UBUNTU, iso("ABLESTACK-Tools-sles-process-357-89806b1.iso", true));
        for (String version : java.util.List.of("8.10", "9.9", "10.3", "15.7", "16.0", "16.1")) {
            String major = version.substring(0, version.indexOf('.'));
            boolean suse = Integer.parseInt(major) >= 15;
            String id = suse ? "sles" : "rhel";
            String label = suse ? "SUSE Linux Enterprise Server " + major + " (64-bit)"
                    : "Red Hat Enterprise Linux " + major + ".0";
            String expected = suse ? UBUNTU : DEBIAN;
            assertEquals(expected, resolve(ALL, id, version, "none", label, entries).get("isoId"));
            assertEquals(expected, VmProcessToolsIsoCatalog.resolveForInstallation(ALL, ZONE, Map.of(), label,
                    "x86_64", "QGA_UNREACHABLE", entries::get).get("isoId"));
            assertEquals("OS_MISMATCH", status(ALL, id, version, "none", "Rocky Linux 10", entries));
        }
        assertEquals("OS_MISMATCH", status(ALL, "sles", "16.1", "none", "SUSE Linux Enterprise Server 15 (64-bit)", entries));
        assertEquals("UNSUPPORTED_OS", status(ALL, "sles", "15.6", "none", "SUSE Linux Enterprise Server 15 (64-bit)", entries));
    }
}
