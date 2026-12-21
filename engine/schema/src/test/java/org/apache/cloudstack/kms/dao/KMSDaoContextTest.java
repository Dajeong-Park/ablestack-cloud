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

package org.apache.cloudstack.kms.dao;

import static org.junit.Assert.assertArrayEquals;

import org.junit.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.beans.factory.xml.XmlBeanDefinitionReader;

public class KMSDaoContextTest {
    private static final String CORE = "classpath:META-INF/cloudstack/core/spring-engine-schema-core-";

    @Test
    public void usageCommonContextProvidesWrappedKeyDependencies() {
        assertKmsDaos("common-daos-between-management-and-usage-context.xml");
    }

    @Test
    public void managementImportsKmsDaosOnce() {
        assertKmsDaos("daos-context.xml");
    }

    private void assertKmsDaos(String context) {
        DefaultListableBeanFactory factory = new DefaultListableBeanFactory();
        factory.setAllowBeanDefinitionOverriding(false);
        new XmlBeanDefinitionReader(factory).loadBeanDefinitions(CORE + context);
        assertArrayEquals(new String[] {"kmsWrappedKeyDaoImpl"}, factory.getBeanNamesForType(KMSWrappedKeyDao.class, true, false));
        assertArrayEquals(new String[] {"kmsKekVersionDaoImpl"}, factory.getBeanNamesForType(KMSKekVersionDao.class, true, false));
    }
}
