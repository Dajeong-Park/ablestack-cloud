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

import static org.junit.Assert.assertThrows;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.Before;
import org.junit.Test;
import org.libvirt.Connect;
import org.libvirt.Domain;
import org.libvirt.DomainInfo;
import org.libvirt.DomainInfo.DomainState;
import org.libvirt.LibvirtException;
import org.mockito.InOrder;

import com.cloud.exception.InternalErrorException;

public class LibvirtUnmanagedDomainHandoffTest {
    private static final String NAME = "i-2-42-VM";
    private static final String SOURCE_ID = "d2b53011-c1ad-4893-80aa-353e45afd1e6";
    private static final String TARGET_ID = "09a3d299-b0c3-4775-8575-513592fd92f6";
    private static final String ORIGINAL_PATH = "/mnt/glue-gfs/root-disk";
    private static final String SOURCE_XML = definition(SOURCE_ID, ORIGINAL_PATH);
    private static final String TARGET_XML = definition(TARGET_ID, ORIGINAL_PATH);

    private Connect connection;
    private Domain source;

    @Before
    public void setUp() throws LibvirtException {
        connection = mock(Connect.class);
        source = mock(Domain.class);
        when(connection.domainLookupByName(NAME)).thenReturn(source);
        when(source.getName()).thenReturn(NAME);
        when(source.getUUIDString()).thenReturn(SOURCE_ID);
        when(source.isPersistent()).thenReturn(1);
        DomainInfo info = new DomainInfo();
        info.state = DomainState.VIR_DOMAIN_SHUTOFF;
        when(source.getInfo()).thenReturn(info);
        when(source.getXMLDesc(1)).thenReturn(SOURCE_XML);
    }

    @Test
    public void startsRegisteredInstanceAsTransientUsingOriginalDisks() throws Exception {
        Domain target = mock(Domain.class);
        when(connection.domainCreateXML(TARGET_XML, 0)).thenReturn(target);

        LibvirtUnmanagedDomainHandoff.start(connection, NAME, SOURCE_ID, TARGET_ID, TARGET_XML);

        InOrder order = inOrder(source, connection, target);
        order.verify(source).undefine(0);
        order.verify(connection).domainCreateXML(TARGET_XML, 0);
        order.verify(target).free();
    }

    @Test
    public void restoresOriginalDefinitionWhenStartFailsAndAllowsRetry() throws Exception {
        Domain restored = mock(Domain.class);
        LibvirtException failure = mock(LibvirtException.class);
        when(connection.domainCreateXML(TARGET_XML, 0)).thenThrow(failure).thenReturn(mock(Domain.class));
        when(connection.domainDefineXML(SOURCE_XML)).thenReturn(restored);

        assertThrows(LibvirtException.class, () -> LibvirtUnmanagedDomainHandoff.start(connection, NAME, SOURCE_ID, TARGET_ID, TARGET_XML));
        LibvirtUnmanagedDomainHandoff.start(connection, NAME, SOURCE_ID, TARGET_ID, TARGET_XML);

        InOrder order = inOrder(source, connection);
        order.verify(source).undefine(0);
        order.verify(connection).domainCreateXML(TARGET_XML, 0);
        order.verify(connection).domainDefineXML(SOURCE_XML);
        order.verify(source).undefine(0);
        order.verify(connection).domainCreateXML(TARGET_XML, 0);
    }

    @Test
    public void leavesTheTargetRunningIfLibvirtLostTheStartAnswer() throws Exception {
        Domain target = mock(Domain.class);
        when(connection.domainCreateXML(TARGET_XML, 0)).thenThrow(mock(LibvirtException.class));
        when(connection.domainLookupByUUIDString(TARGET_ID)).thenReturn(target);
        when(target.isActive()).thenReturn(1);
        when(target.getXMLDesc(1)).thenReturn(TARGET_XML);

        LibvirtUnmanagedDomainHandoff.start(connection, NAME, SOURCE_ID, TARGET_ID, TARGET_XML);

        verify(connection, never()).domainDefineXML(SOURCE_XML);
    }

    @Test
    public void acceptsTheRegisteredUuidAsAnExplicitEfiVariablePath() throws Exception {
        String os = "<os><loader>/firmware.fd</loader><nvram>/var/lib/libvirt/qemu/nvram/%s.fd</nvram></os>";
        String original = SOURCE_XML.replace("<devices>", String.format(os, SOURCE_ID) + "<devices>");
        String target = TARGET_XML.replace("<devices>", String.format(os, TARGET_ID) + "<devices>");
        when(source.getXMLDesc(1)).thenReturn(original);
        when(connection.domainCreateXML(target, 0)).thenReturn(mock(Domain.class));

        LibvirtUnmanagedDomainHandoff.start(connection, NAME, SOURCE_ID, TARGET_ID, target);

        verify(source).undefine(8);
    }

    @Test
    public void rejectsAnActiveOriginalDomain() throws Exception {
        when(source.isActive()).thenReturn(1);
        assertThrows(InternalErrorException.class, () -> LibvirtUnmanagedDomainHandoff.start(connection, NAME, SOURCE_ID, TARGET_ID, TARGET_XML));
        verify(source, never()).undefine(0);
    }

    @Test
    public void rejectsAnUnrelatedDomainWithTheSameName() throws Exception {
        when(source.getUUIDString()).thenReturn("a74ed41a-bc66-4264-82ae-ab183b11c422");
        assertThrows(InternalErrorException.class, () -> LibvirtUnmanagedDomainHandoff.start(connection, NAME, SOURCE_ID, TARGET_ID, TARGET_XML));
        verify(source, never()).undefine(0);
    }

    @Test
    public void rejectsAChangedRootImage() throws Exception {
        String replacement = definition(TARGET_ID, "/mnt/glue-gfs/another-disk");
        assertThrows(InternalErrorException.class, () -> LibvirtUnmanagedDomainHandoff.start(connection, NAME, SOURCE_ID, TARGET_ID, replacement));
        verify(source, never()).undefine(0);
    }

    private static String definition(String uuid, String path) {
        return "<domain><name>" + NAME + "</name><uuid>" + uuid + "</uuid><devices>"
                + "<disk type='file' device='disk'><driver type='qcow2'/><source file='" + path + "'/></disk>"
                + "</devices></domain>";
    }
}
