// Licensed to the Apache Software Foundation (ASF) under one
// or more contributor license agreements. See the NOTICE file
// distributed with this work for additional information
// regarding copyright ownership. The ASF licenses this file
// to you under the Apache License, Version 2.0 (the
// "License"); you may not use this file except in compliance
// with the License. You may obtain a copy of the License at
//
// http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing,
// software distributed under the License is distributed on an
// "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
// KIND, either express or implied. See the License for the
// specific language governing permissions and limitations
// under the License.

import { shallowMount } from '@vue/test-utils'
import BackupCopyStatus from '@/components/view/BackupCopyStatus.vue'
import ko from '@public/locales/ko_KR.json'

function mount (status, compact = false) {
  return shallowMount(BackupCopyStatus, {
    props: { status, compact },
    global: {
      stubs: {
        ATooltip: { template: '<span><slot /></span>' },
        ATag: { template: '<span><slot /></span>' },
        ADescriptions: { template: '<div><slot /></div>' },
        ADescriptionsItem: { props: ['label'], template: '<div>{{ label }}<slot /></div>' },
        ATable: { props: ['columns', 'dataSource'], template: '<table><tr v-for="record in dataSource" :key="record.imageid + record.number"><td v-for="column in columns" :key="column.key"><slot name="bodyCell" :record="record" :column="column" /></td></tr></table>' }
      },
      mocks: { $t: key => ko[key] || key, $toLocaleDate: value => value }
    }
  })
}

test.each(['PENDING', 'RETRYING', 'COMPLETED', 'FAILED', 'CANCELED', 'PAUSED', 'UNKNOWN'])('the list shows the independent native offsite state %s in English', state => {
  const w = mount({ offsiteconfigured: true, offsitestate: state, primarystate: 'VERIFIED' }, true)
  expect(w.text()).toBe('소산 · ' + state)
  w.unmount()
})

test('no offsite configuration adds no list warning', () => {
  const w = mount({ offsiteconfigured: false, offsitestate: 'NOT_CONFIGURED' }, true)
  expect(w.text()).toBe('')
  w.unmount()
})

test('a planned expiration never presents an actual completed copy or a verified restore', () => {
  const w = mount({
    offsiteconfigured: true,
    primarystate: 'UNAVAILABLE',
    offsitestate: 'PENDING',
    restoreavailable: false,
    copy: [{ imageid: 'host_123', number: 2, role: 'OFFSITE', owned: true, state: 'PENDING', plannedexpiration: '2030-01-01T00:00:00Z' }]
  })
  expect(w.text()).toContain('현재 만료일: —')
  expect(w.text()).toContain('SLP 예정 만료일: 2030-01-01T00:00:00Z')
  expect(w.text()).toContain(ko['message.backup.copy.recovery.unconfirmed'])
  expect(w.text()).not.toContain('COMPLETED')
  w.unmount()
})

test('offsite-only verified recovery retains native states and exact copy diagnostics', () => {
  const future = new Date(Date.now() + 3600000).toISOString()
  const w = mount({
    offsiteconfigured: true,
    primarystate: 'EXPIRED',
    offsitestate: 'COMPLETED',
    restoreavailable: true,
    verifieduntil: future,
    copy: [{ imageid: 'host_123', backupid: 'parent', number: 2, role: 'OFFSITE', owned: false, available: true, state: 'COMPLETED', expiration: future, storage: 'nas-offsite', jobid: '91', jobstatus: 0, retrycount: 2 }]
  })
  expect(w.vm.recoveryAvailable).toBe(true)
  for (const text of ['EXPIRED', 'COMPLETED', 'parent', 'host_123', 'nas-offsite', '91', 'NetBackup 재시도 횟수: 2']) expect(w.text()).toContain(text)
  expect(w.text()).toContain(ko['message.backup.copy.recovery.verified'])
  w.unmount()
})

test('an elapsed copy proof is not described as verified recovery', () => {
  const w = mount({ restoreavailable: true, verifieduntil: '2000-01-01T00:00:00Z' })
  expect(w.vm.recoveryAvailable).toBe(false)
  expect(w.text()).toContain(ko['message.backup.copy.recovery.unconfirmed'])
  w.unmount()
})
