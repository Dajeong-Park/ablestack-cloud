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

import { createI18n } from 'vue-i18n'
import en from '../../../public/locales/en.json'
import ko from '../../../public/locales/ko_KR.json'

const i18n = createI18n({ locale: 'ko_KR', messages: { en, ko_KR: ko } }).global

test.each([
  ['label.dashboard.view.alerts', '경보 보기', 'View alerts'],
  ['label.dashboard.view.events', '이벤트 보기', 'View events'],
  ['label.dashboard.view.project', '프로젝트 보기', 'View project'],
  ['label.dashboard.configure.limits', '프로젝트 한도 설정', 'Configure project limits'],
  ['label.dashboard.stopped.instances', '정지된 가상머신', 'Stopped instances'],
  ['label.copy.api.key', 'API 키 복사', 'Copy API key'],
  ['label.copy.secret.key', '비밀 키 복사', 'Copy secret key'],
  ['message.schedule.confirm.delete', '이 스케줄을 삭제하시겠습니까?', 'Delete this schedule?'],
  ['message.ssl.confirm.delete', '이 인증서를 삭제하시겠습니까?', 'Delete this certificate?'],
  ['label.bucket.percent.used', '10.50% 사용됨', '10.50% used'],
  ['alert.wall.rule', 'Wall 경보 규칙', 'Wall alert rule']
])('switches %s without reusing the previous language', (key, korean, english) => {
  for (const locale of ['ko_KR', 'en', 'ko_KR']) {
    i18n.locale = locale
    expect(i18n.t(key, { percent: '10.50' })).toBe(locale === 'en' ? english : korean)
  }
})

test.each(['검토', 'test', 'VM01'])('keeps the target in Korean sentence order for %s', name => {
  i18n.locale = 'ko_KR'
  for (const key of [
    'message.saml.enabled.user', 'message.saml.disabled.user', 'message.domain.operation.running',
    'message.ip.release.running', 'message.backup.offering.clone.running',
    'message.backup.offering.import.running', 'message.vm.generated.password'
  ]) {
    const text = i18n.t(key, { name, username: name, action: '도메인 수정' })
    expect(text.startsWith(name) || text.startsWith('‘' + name + '’')).toBe(true)
    expect(text).not.toMatch(/ for |[{}]/)
  }
})

test('distinguishes the two staging fields and the two IP endpoints', () => {
  for (const lang of [en, ko]) {
    expect(lang['label.s3.nfs.server']).not.toBe(lang['label.s3.nfs.path'])
    const prefix = 'message.installwizard.tooltip.addpod.reservedsystem'
    expect(lang[prefix + 'startip']).not.toBe(lang[prefix + 'endip'])
  }
})
