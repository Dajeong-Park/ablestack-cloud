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

package com.cloud.hypervisor.kvm.resource.wrapper;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import javax.xml.parsers.ParserConfigurationException;

import org.apache.cloudstack.utils.security.ParserUtils;
import org.libvirt.Connect;
import org.libvirt.Domain;
import org.libvirt.DomainInfo.DomainState;
import org.libvirt.Error.ErrorNumber;
import org.libvirt.LibvirtException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

import com.cloud.exception.InternalErrorException;

final class LibvirtUnmanagedDomainHandoff {
    private static final int XML_SECURE = 1;
    private static final int UNDEFINE_KEEP_NVRAM = 8;
    private static final Path NVRAM_DIRECTORY = Path.of("/var/lib/libvirt/qemu/nvram");

    private LibvirtUnmanagedDomainHandoff() {
    }

    static void start(Connect connection, String name, String sourceUuid, String targetUuid, String targetXml)
            throws LibvirtException, InternalErrorException {
        Document target = parse(targetXml);
        if (!name.equals(text(target, "name")) || !targetUuid.equals(text(target, "uuid"))) {
            throw new InternalErrorException("The generated KVM definition does not match the registered instance");
        }
        Domain source = connection.domainLookupByName(name);
        try {
            if (targetUuid.equals(source.getUUIDString()) && source.isActive() == 1) {
                // A lost start answer can be retried on the original host.
                requireMatchingDisks(parse(source.getXMLDesc(XML_SECURE)), target);
                return;
            }
            requireStoppedSource(source, name, sourceUuid);
            String sourceXml = source.getXMLDesc(XML_SECURE);
            Document original = parse(sourceXml);
            requireMatchingDisks(original, target);
            if (original.getElementsByTagName("tpm").getLength() != 0) {
                throw new InternalErrorException("Stopped KVM registration cannot transfer a TPM state");
            }
            String variableStore = text(original, "nvram");
            Path sourceNvram = variableStore == null ? null : checkedNvramPath(variableStore, sourceUuid);
            Path targetNvram = sourceNvram == null ? null : NVRAM_DIRECTORY.resolve(UUID.fromString(targetUuid) + ".fd");
            String specifiedTargetNvram = text(target, "nvram");
            if (sourceNvram != null && (text(target, "loader") == null
                    || specifiedTargetNvram != null && !targetNvram.toString().equals(specifiedTargetNvram)
                    || Files.exists(targetNvram, LinkOption.NOFOLLOW_LINKS))) {
                throw new InternalErrorException("Cannot transfer the original KVM EFI variables to the registered instance");
            }

            requireStoppedSource(source, name, sourceUuid);
            source.undefine(sourceNvram == null ? 0 : UNDEFINE_KEEP_NVRAM);
            boolean movedNvram = false;
            try {
                if (sourceNvram != null && Files.exists(sourceNvram, LinkOption.NOFOLLOW_LINKS)) {
                    Files.move(sourceNvram, targetNvram);
                    movedNvram = true;
                }
                Domain started = connection.domainCreateXML(targetXml, 0);
                try {
                    started.free();
                } catch (LibvirtException ignored) {
                    // The domain is running and owns the variable store.
                }
            } catch (IOException | LibvirtException failure) {
                try {
                    if (targetAlreadyRunning(connection, targetUuid, target)) {
                        return;
                    }
                    if (movedNvram) {
                        Files.move(targetNvram, sourceNvram);
                    }
                    connection.domainDefineXML(sourceXml).free();
                } catch (IOException | LibvirtException rollbackFailure) {
                    failure.addSuppressed(rollbackFailure);
                    throw new InternalErrorException("KVM start and original domain recovery failed: " + failure.getMessage()
                            + "; " + rollbackFailure.getMessage());
                }
                if (failure instanceof LibvirtException) {
                    throw (LibvirtException) failure;
                }
                throw new InternalErrorException("Unable to transfer the original KVM EFI variables: " + failure.getMessage());
            }
        } finally {
            try {
                source.free();
            } catch (LibvirtException ignored) {
                // Releasing a handle must not change the outcome of the handoff.
            }
        }
    }

    private static boolean targetAlreadyRunning(Connect connection, String targetUuid, Document target)
            throws LibvirtException, InternalErrorException {
        Domain domain;
        try {
            domain = connection.domainLookupByUUIDString(targetUuid);
        } catch (LibvirtException e) {
            if (e.getError() != null && e.getError().getCode() == ErrorNumber.VIR_ERR_NO_DOMAIN) {
                return false;
            }
            throw e;
        }
        if (domain == null) {
            return false;
        }
        try {
            if (domain.isActive() != 1) {
                throw new InternalErrorException("The target KVM definition exists after a failed start");
            }
            requireMatchingDisks(parse(domain.getXMLDesc(XML_SECURE)), target);
            return true;
        } finally {
            domain.free();
        }
    }

    private static void requireStoppedSource(Domain domain, String name, String sourceUuid)
            throws LibvirtException, InternalErrorException {
        if (!name.equals(domain.getName()) || !sourceUuid.equals(domain.getUUIDString()) || domain.isPersistent() != 1
                || domain.isActive() != 0 || domain.getInfo().state != DomainState.VIR_DOMAIN_SHUTOFF) {
            throw new InternalErrorException("The named KVM domain is not the original stopped persistent instance");
        }
    }

    private static Path checkedNvramPath(String nvram, String sourceUuid) throws InternalErrorException {
        Path expected = NVRAM_DIRECTORY.resolve(UUID.fromString(sourceUuid) + ".fd");
        if (!expected.toString().equals(nvram) || Files.exists(expected, LinkOption.NOFOLLOW_LINKS)
                && !Files.isRegularFile(expected, LinkOption.NOFOLLOW_LINKS)) {
            throw new InternalErrorException("Unsupported NVRAM path for the original stopped KVM instance");
        }
        return expected;
    }

    static void requireMatchingDisks(Document original, Document target) throws InternalErrorException {
        List<String> sourceDisks = disks(original);
        if (sourceDisks.isEmpty() || !sourceDisks.equals(disks(target))) {
            throw new InternalErrorException("The registered KVM disk sources differ from the stopped domain");
        }
    }

    private static List<String> disks(Document xml) throws InternalErrorException {
        NodeList disks = xml.getElementsByTagName("disk");
        List<String> result = new ArrayList<>();
        for (int index = 0; index < disks.getLength(); index++) {
            Element disk = (Element) disks.item(index);
            if (!"disk".equals(disk.getAttribute("device"))) {
                continue;
            }
            String type = disk.getAttribute("type");
            String attribute;
            if ("file".equals(type)) {
                attribute = "file";
            } else if ("block".equals(type)) {
                attribute = "dev";
            } else {
                throw new InternalErrorException("Unsupported disk type for stopped KVM registration");
            }
            NodeList sources = disk.getElementsByTagName("source");
            NodeList drivers = disk.getElementsByTagName("driver");
            if (sources.getLength() == 0 || drivers.getLength() == 0) {
                throw new InternalErrorException("Missing disk source or format for stopped KVM registration");
            }
            String path = ((Element) sources.item(0)).getAttribute(attribute);
            String format = ((Element) drivers.item(0)).getAttribute("type");
            if (!path.startsWith("/") || format.isBlank()) {
                throw new InternalErrorException("Invalid disk source or format for stopped KVM registration");
            }
            result.add(type + ":" + format + ":" + path);
        }
        return result;
    }

    static Document parse(String xml) throws InternalErrorException {
        try {
            return ParserUtils.getSaferDocumentBuilderFactory().newDocumentBuilder()
                    .parse(new InputSource(new StringReader(xml)));
        } catch (SAXException | ParserConfigurationException | IOException e) {
            throw new InternalErrorException("Unable to read the KVM domain definition: " + e.getMessage());
        }
    }

    private static String text(Document document, String tag) {
        NodeList nodes = document.getElementsByTagName(tag);
        if (nodes.getLength() == 0) {
            return null;
        }
        String value = nodes.item(0).getTextContent().trim();
        return value.isEmpty() ? null : value;
    }
}
