// Licensed to the Apache Software Foundation (ASF) under one or more
// contributor license agreements. See the NOTICE file distributed with this
// work for additional information regarding copyright ownership. The ASF
// licenses this file to you under the Apache License, Version 2.0 (the
// "License"); you may not use this file except in compliance with the License.
// You may obtain a copy at http://www.apache.org/licenses/LICENSE-2.0 .
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS, WITHOUT
// WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the
// License for the specific language governing permissions and limitations.

import { h } from 'vue'
import { mount, flushPromises } from '@vue/test-utils'
import MoldDialog from '@/components/view/MoldDialog'
import CreateSchedule from '@/views/compute/backup/CreateBackupSchedule'
import ScheduleWizard from '@/views/compute/BackupScheduleWizard'
import FormSchedule from '@/views/compute/backup/FormSchedule'
import Autogen from '@/views/AutogenView'
import { backupDialogSize } from '@/utils/backupDialog'
import { getAPI, postAPI } from '@/api'

jest.mock('@/api', () => ({ getAPI: jest.fn(), postAPI: jest.fn() }))
jest.mock('@/store', () => ({ getters: { apis: {}, userInfo: {} } }))
jest.mock('@/utils/timezone', () => ({ timeZone: () => Promise.resolve([]), timeZoneName: value => value }))

const modal = {
  name: 'AModal',
  props: ['width', 'closable', 'keyboard'],
  emits: ['cancel'],
  template: '<section class="ant-modal"><header><slot name="title" /></header><main><slot /></main><footer><slot name="footer" /></footer></section>'
}
const vm = { id: 'vm-bx', name: 'BX VM', account: 'admin', state: 'Running', backupofferingid: 'offering', backupoffering: { provider: 'bx' } }
let wrapper
beforeEach(() => {
  jest.clearAllMocks()
  getAPI.mockImplementation(api => Promise.resolve({
    listVirtualMachines: { listvirtualmachinesresponse: { virtualmachine: [vm] } },
    listBackupSchedule: { listbackupscheduleresponse: { backupschedule: [] } },
    listConfigurations: { listconfigurationsresponse: { configuration: [] } },
    listBackupOfferings: { listbackupofferingsresponse: { backupoffering: [{ provider: 'bx' }] } }
  }[api] || {}))
})
afterEach(() => { if (wrapper) wrapper.unmount(); wrapper = null })

async function open () {
  wrapper = mount(MoldDialog, {
    attachTo: document.body,
    props: { size: backupDialogSize('createBackupSchedule'), formActions: true, title: 'Backup schedule' },
    slots: { default: () => h(CreateSchedule) },
    global: {
      stubs: { AModal: modal, RouterLink: true },
      mocks: {
        $t: key => key,
        $route: { path: '/backupschedule', query: {}, meta: { name: 'backupschedule' } },
        $store: { getters: { apis: {}, userInfo: { roletype: 'Admin' } } },
        $getApiParams: () => new Proxy({}, { get: () => ({ description: '' }) }),
        $isBackupProviderSupportsQuiesceVm: () => false,
        $notifyError: jest.fn(),
        $notification: { success: jest.fn() }
      }
    }
  })
  await flushPromises()
  return wrapper.findComponent(CreateSchedule)
}

test('the VM selector has the same large dialog before and after selection, with one fixed footer', async () => {
  const create = await open()
  expect(wrapper.findComponent(modal).props('width')).toBe(960)
  expect(wrapper.find('#backup-schedule-vm').exists()).toBe(true)
  expect(wrapper.findAll('footer button').map(button => button.text())).toEqual(['label.cancel'])
  await create.vm.onVMChange(vm.id)
  await flushPromises()
  expect(wrapper.findComponent(modal).props('width')).toBe(960)
  expect(wrapper.find('main .action-button').exists()).toBe(false)
  expect(wrapper.findAll('footer button').map(button => button.text())).toEqual(['label.cancel', 'label.ok'])
  const form = wrapper.findComponent(FormSchedule)
  form.vm.form.time = 15
  const wizard = wrapper.findComponent(ScheduleWizard)
  wizard.vm.activeTab = '2'
  await flushPromises()
  expect(wrapper.findAll('footer button').map(button => button.text())).toEqual(['label.close'])
  wizard.vm.activeTab = '1'
  await flushPromises()
  expect(wrapper.findComponent(FormSchedule).vm.form.time).toBe(15)
  expect(wrapper.findAll('footer button').map(button => button.text())).toEqual(['label.cancel', 'label.ok'])
})

test('the teleported schedule submit still sends BX fields and blocks close and VM changes while saving', async () => {
  const create = await open()
  await create.vm.onVMChange(vm.id)
  await flushPromises()
  const form = wrapper.findComponent(FormSchedule)
  Object.assign(form.vm.form, { intervaltype: 'hourly', time: 15, maxbackups: 2, timezone: 'Asia/Seoul' })
  let rejectSave
  postAPI.mockImplementation(() => new Promise((resolve, reject) => { rejectSave = reject }))
  await wrapper.findAll('footer button').find(button => button.text() === 'label.ok').trigger('click')
  await flushPromises()
  expect(postAPI).toHaveBeenCalledWith('createBackupSchedule', expect.objectContaining({ virtualmachineid: vm.id, intervaltype: 'HOURLY', schedule: 15, maxbackups: 2, timezone: 'Asia/Seoul' }))
  expect(wrapper.findComponent(modal).props('closable')).toBe(false)
  expect(wrapper.findComponent(modal).props('keyboard')).toBe(false)
  expect(create.vm.scheduleBusy).toBe(true)
  wrapper.findComponent(modal).vm.$emit('cancel')
  expect(wrapper.emitted('cancel')).toBeUndefined()
  rejectSave(new Error('Rejected'))
  await flushPromises()
  expect(wrapper.findComponent(modal).props('closable')).toBe(true)
  expect(create.vm.scheduleBusy).toBe(false)
  expect(form.vm.form.time).toBe(15)
})

test.each(['createBackupSchedule', 'importBackupOffering', 'restoreBackup', 'deleteBackup', 'addBackupRepository'])('%s uses the common dialog on every resource route', api => {
  expect(Autogen.computed.backupStandardDialog.call({ currentAction: { api } })).toBe(true)
  expect(Autogen.computed.standardActionDialog.call({ backupStandardDialog: true })).toBe(true)
})

test('host backup integration remains outside this dialog migration', () => {
  expect(backupDialogSize('getNetBackupHostConfiguration')).toBe('')
  expect(backupDialogSize('configureNetBackupHost')).toBe('')
})
