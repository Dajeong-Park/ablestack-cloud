// Licensed to the Apache Software Foundation (ASF) under one
// or more contributor license agreements. See the NOTICE file
// distributed with this work for additional information
// regarding copyright ownership. The ASF licenses this file
// to you under the Apache License, Version 2.0 (the
// "License"); you may not use this file except in compliance
// with the License. You may obtain a copy of the License at
//
//   http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing,
// software distributed under the License is distributed on an
// "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
// KIND, either express or implied. See the License for the
// specific language governing permissions and limitations
// under the License.

import { mount } from '@vue/test-utils'
import HostBackupIntegrationTab from '@/views/infra/HostBackupIntegrationTab.vue'

const opened = jest.fn()
const configure = jest.fn()
const NetBackupStub = {
  props: ['resource'],
  data () { return { policy: '' } },
  mounted () { opened(this.resource.id) },
  methods: { apply () { configure(this.resource.id, this.policy) } },
  template: '<section data-provider="netbackup"><input v-model="policy" /><button @click="apply">Apply NetBackup</button></section>'
}
let wrapper
async function open (resource = {}, apis = { getNetBackupHostConfiguration: {} }) {
  wrapper = mount(HostBackupIntegrationTab, {
    props: { resource: { id: 'host-1', zoneid: 'zone-1', clusterid: 'cluster-1', hypervisor: 'KVM', type: 'Routing', backupintegrationproviders: ['ablestack-netbackup', 'ablestack-veeam'], ...resource } },
    global: {
      stubs: { NetBackupHostConfiguration: NetBackupStub },
      mocks: { $store: { getters: { apis } } }
    }
  })
  return wrapper
}
beforeEach(() => jest.clearAllMocks())
afterEach(() => {
  if (wrapper) wrapper.unmount()
})

test('NetBackup opens directly without provider tabs, a selector or a Veeam notice', async () => {
  const w = await open()
  expect(w.findAll('[role="tab"]')).toHaveLength(0)
  expect(w.find('select').exists()).toBe(false)
  expect(w.text()).not.toContain('Veeam')
  expect(w.find('[data-provider="netbackup"]').exists()).toBe(true)
  expect(opened).toHaveBeenCalledWith('host-1')
  expect(configure).not.toHaveBeenCalled()
})

test('refreshing the same Host preserves unsaved NetBackup input', async () => {
  const w = await open()
  await w.find('input').setValue('host-one-policy')
  await w.setProps({ resource: { ...w.props('resource'), name: 'Updated host' } })
  expect(w.find('input').element.value).toBe('host-one-policy')
  await w.find('button').trigger('click')
  expect(configure).toHaveBeenCalledWith('host-1', 'host-one-policy')
  expect(opened).toHaveBeenCalledTimes(1)
})

test('changing Hosts discards the previous Host form and binds actions to the new Host', async () => {
  const w = await open()
  await w.find('input').setValue('host-one-policy')
  await w.setProps({ resource: { ...w.props('resource'), id: 'host-2', zoneid: 'zone-2', clusterid: 'cluster-2' } })
  expect(w.find('input').element.value).toBe('')
  expect(opened).toHaveBeenLastCalledWith('host-2')
  await w.find('button').trigger('click')
  expect(configure).toHaveBeenCalledWith('host-2', '')
})

test.each([[], undefined, ['ablestack-veeam'], ['bx'], ['ablestack-nas'], ['netbackup'], ['veeam'], ['other-ablestack-netbackup']])('providers %p never mount a host integration form', async providers => {
  const w = await open({ backupintegrationproviders: providers })
  expect(w.find('[data-provider="netbackup"]').exists()).toBe(false)
  expect(w.text()).toBe('')
  expect(opened).not.toHaveBeenCalled()
})

test('a NetBackup-only Zone opens its integration form', async () => {
  const w = await open({ backupintegrationproviders: ['ablestack-netbackup'] })
  expect(w.find('[data-provider="netbackup"]').exists()).toBe(true)
})

test('NetBackup read permission is required to mount its form', async () => {
  const w = await open({}, {})
  expect(w.find('[data-provider="netbackup"]').exists()).toBe(false)
  expect(opened).not.toHaveBeenCalled()
})

test('removing NetBackup hides its form and clears input before it is enabled again', async () => {
  const w = await open()
  await w.find('input').setValue('old-policy')
  await w.setProps({ resource: { ...w.props('resource'), backupintegrationproviders: ['ablestack-veeam'] } })
  expect(w.find('[data-provider="netbackup"]').exists()).toBe(false)
  expect(w.text()).toBe('')
  await w.setProps({ resource: { ...w.props('resource'), backupintegrationproviders: ['ablestack-netbackup'] } })
  expect(w.find('input').element.value).toBe('')
  expect(opened).toHaveBeenCalledTimes(2)
})
