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

import DeployVM from '@/views/compute/DeployVM.vue'
jest.mock('@/api', () => ({ getAPI: jest.fn(), postAPI: jest.fn() }))
jest.mock('@/store', () => ({ getters: {} }))

const checksum = 'a'.repeat(64)
const template = { id: 't', hypervisor: 'KVM', checksum, details: { consoleprofile: 'ubuntu:' + checksum } }
const ctx = () => ({
  imageType: 'templateid',
  template,
  form: { networkids: ['n'] },
  options: { networks: [{ id: 'n', service: [{ name: 'UserData', provider: [{ name: 'ConfigDrive' }] }] }] }
})

test.each([{ imageType: 'isoid' }, { isCreationSource: true }, { template: { ...template, userdatapolicy: 'DENYOVERRIDE' } },
  { template: { ...template, passwordenabled: true } }, { template: { ...template, details: {} } }])('normal creation is independent of password setup %j', changes => {
  const c = { ...ctx(), ...changes }
  c.consoleAccount = DeployVM.computed.consoleAccount.call(c)
  expect(c.consoleAccount).toBe('')
  expect(DeployVM.computed.consoleError.call({ ...c, consoleMode: 'custom' })).toBe('')
})

test('one supported network is required only for the Mold path', () => {
  const c = ctx()
  expect(DeployVM.computed.consoleAccount.call(c)).toBe('ubuntu')
  expect(DeployVM.computed.consoleProvider.call(c)).toBe('ConfigDrive')
  c.form.networkids.push('n2')
  expect(DeployVM.computed.consoleProvider.call(c)).toBe('')
  c.form.networkids = ['n2']
  expect(DeployVM.computed.consoleProvider.call(c)).toBe('')
})

test('changing networks even with the same provider clears secrets and confirmation', () => {
  const c = { ...ctx(), consoleAccount: 'ubuntu', consoleProvider: 'ConfigDrive', consoleMode: 'custom', consoleConfirmed: true, consoleSecret: 'test-only' }
  const before = DeployVM.computed.consoleContext.call(c)
  c.form.networkids = ['n2']
  expect(DeployVM.computed.consoleContext.call(c)).not.toBe(before)
  DeployVM.watch.consoleContext.call(c)
  expect(c).toMatchObject({ consoleMode: 'userdata', consoleSecret: '', consoleConfirmed: false })
})
