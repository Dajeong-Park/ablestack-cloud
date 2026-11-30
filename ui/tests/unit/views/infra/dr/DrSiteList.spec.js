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

import DrSiteList from '@/views/infra/dr/DrSiteList.vue'
import { drSiteListQuery } from '@/utils/dr/siteListNavigation'
import { createI18n } from 'vue-i18n'
import en from '@public/locales/en.json'
import koKR from '@public/locales/ko_KR.json'

describe('DrSiteList create form contract', () => {
  test('offers only ABLESTACK and VMware Direct for new sites', () => {
    expect(DrSiteList.computed.siteTypeOptions()).toEqual([
      { value: 'MOLD_KVM', label: 'label.dr.site.type.mold.kvm' },
      { value: 'VMWARE_DIRECT', label: 'label.dr.site.type.vmware.direct' }
    ])
  })

  test('keeps an explicit VMware Direct username control in the render output', () => {
    const renderOutput = DrSiteList.render.toString()
    expect(renderOutput).toContain('vcenter-username')
    expect(renderOutput).toContain('dr-site-vcenter-username')
  })

  test.each([
    ['en', en],
    ['ko_KR', koKR]
  ])('compiles the vCenter username placeholder for %s', (locale, messages) => {
    const i18n = createI18n({
      locale,
      messages: { [locale]: messages }
    })

    expect(i18n.global.t('message.dr.site.vcenter.username.placeholder')).toBe('administrator@vsphere.local')
  })
})


describe('DR site list and health history', () => {
  test('preserves the list position and filters on detail return', () => {
    expect(drSiteListQuery({
      tab: 'healthChecks',
      page: '2',
      pagesize: '10',
      healthstate: 'CONNECTED',
      sitetype: 'MOLD_KVM',
      keyword: ' lab '
    })).toEqual({
      page: '2',
      pagesize: '10',
      healthstate: 'CONNECTED',
      sitetype: 'MOLD_KVM',
      keyword: 'lab'
    })
    expect(drSiteListQuery({ page: '-1', pagesize: '500', healthstate: 'ALL', keyword: ['duplicate', 'parameter'] })).toEqual({})
  })

  test('honors the saved health history tab only with its API permission', () => {
    const normalize = DrSiteList.methods.normalizeDetailTab
    expect(normalize.call({ $store: { getters: { apis: { listDrSiteHealthChecks: {} } } } }, 'healthChecks')).toBe('healthChecks')
    expect(normalize.call({ $store: { getters: { apis: {} } } }, 'healthChecks')).toBe('details')
  })

  test.each([
    ['en', en, 'Manual', 'Scheduled', 'Invalid credentials'],
    ['ko_KR', koKR, '수동', '정기', '자격증명이 유효하지 않습니다']
  ])('localizes check details for %s and preserves unknown diagnostics', (locale, messages, manual, scheduled, invalid) => {
    const i18n = createI18n({ locale, messages: { [locale]: messages } })
    const context = { $t: i18n.global.t, $te: i18n.global.te }
    expect(DrSiteList.methods.healthTriggerLabel.call(context, 'MANUAL')).toBe(manual)
    expect(DrSiteList.methods.healthTriggerLabel.call(context, 'SCHEDULED')).toBe(scheduled)
    expect(DrSiteList.methods.healthReasonLabel.call(context, 'CREDENTIAL_INVALID')).toBe(invalid)
    expect(DrSiteList.methods.healthReasonLabel.call(context, 'NEW_REASON')).toBe('NEW_REASON')
  })
})
