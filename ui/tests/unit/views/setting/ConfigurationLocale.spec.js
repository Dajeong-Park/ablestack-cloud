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

import translations from '@/locales/global-settings/ko_KR.json'
import english from '../../../../public/locales/en.json'
import korean from '../../../../public/locales/ko_KR.json'
import { configurationText } from '@/views/setting/configurationLocale'

const record = { name: 'api.agent.limit', displaytext: 'API limit', description: 'Limit in seconds' }
const catalog = {
  'api.agent.limit': {
    displaytext: [{ enSource: 'API limit', ko: 'API 한도' }],
    description: [
      { enSource: 'Limit in seconds', ko: '제한 시간(초)' },
      { enSource: 'Limit in milliseconds', ko: '제한 시간(밀리초)' }
    ]
  }
}

test('uses the API original in English and the literal setting key in Korean', () => {
  expect(configurationText(record, 'displaytext', 'ko_KR', catalog)).toBe('API 한도')
  expect(configurationText(record, 'description', 'ko_KR', catalog)).toBe('제한 시간(초)')
  expect(configurationText(record, 'description', 'en', catalog)).toBe('Limit in seconds')
})

test('selects a reviewed source variant independently for each field', () => {
  const variant = { ...record, description: ' Limit in milliseconds\r\n' }
  expect(configurationText(variant, 'description', 'ko_KR', catalog)).toBe('제한 시간(밀리초)')
  expect(configurationText(variant, 'displaytext', 'ko_KR', catalog)).toBe('API 한도')
})

test('falls back to current metadata when text or the catalog is unavailable', () => {
  const changed = { ...record, description: 'New API description', displaytext: '' }
  expect(configurationText(changed, 'description', 'ko_KR', catalog)).toBe('New API description')
  expect(configurationText(changed, 'displaytext', 'ko_KR', catalog)).toBe(record.name)
  expect(configurationText(record, 'description', 'ko_KR', null)).toBe(record.description)
  expect(configurationText({ ...record, name: 'unknown.key' }, 'description', 'ko_KR', catalog)).toBe(record.description)
})

// Escaped literals such as {'{algorithm}'} are examples, not interpolation parameters.
test('English and Korean use the same keys and interpolation parameters', () => {
  const params = text => (text.replace(/\{'[^']*'\}/g, '').match(/\{[\w.]+\}/g) || []).sort()
  expect(Object.keys(korean).sort()).toEqual(Object.keys(english).sort())
  expect(Object.keys(english).filter(key =>
    JSON.stringify(params(english[key])) !== JSON.stringify(params(korean[key])))).toEqual([])
})

test.each([
  'backup.plugin.ablestack-veeam.vm.schedule.enabled',
  'backup.plugin.ablestack-veeam.vm.schedule.retry.delay',
  'backup.plugin.ablestack-veeam.vm.schedule.retry.max',
  'consoleproxy.http.port',
  'consoleproxy.https.port',
  'consoleproxy.ws.port',
  'consoleproxy.wss.port',
  'gpu.kvm.live.migration.enabled',
  'kubernetes.csi.sharedfs.approved.sources',
  'kvm.ha.activity.check.failure.threshold',
  'kvm.ha.activity.check.interval',
  'kvm.ha.activity.check.success.threshold',
  'kvm.ha.degraded.max.period',
  'kvm.ha.fence.power.off.confirmations',
  'kvm.ha.pcs.fence.cluster',
  'kvm.ha.pcs.fence.node.map',
  'kvm.ha.power.check.interval',
  'kvm.ha.power.check.timeout',
  'kvm.ha.power.off.check.enabled',
  'kvm.ha.power.off.confirmations',
  'kvm.ha.power.off.max.interval',
  's3.singleupload.max.size',
  'storage.max.volume.upload.size',
  'vm.process.tools.iso.catalog',
  'cloud.ftctl.mirror.review.seconds',
  'cloud.ftctl.mirror.stall.seconds',
  'cloud.ftctl.mirror.unreachable.seconds'
])('maps both fields and every known source for %s without guessing', name => {
  for (const field of ['displaytext', 'description']) {
    const entries = translations[name][field]
    expect(entries.length).toBeGreaterThan(0)
    for (const { enSource, ko } of entries) {
      expect(ko.trim()).not.toBe('')
      expect(configurationText({ name, [field]: enSource }, field, 'ko_KR', translations)).toBe(ko)
    }
    const unknown = { name, [field]: 'New source text' }
    expect(configurationText(unknown, field, 'ko_KR', translations)).toBe(unknown[field])
  }
})

test.each(['s3.singleupload.max.size', 'storage.max.volume.upload.size'])('uses GiB for legacy and current %s', name => {
  const entries = translations[name].description
  expect(entries.length).toBeGreaterThan(1)
  for (const { enSource } of entries) {
    for (const locale of ['en', 'ko_KR']) {
      expect(configurationText({ name, description: enSource }, 'description', locale, translations)).toContain('GiB')
    }
  }
})
