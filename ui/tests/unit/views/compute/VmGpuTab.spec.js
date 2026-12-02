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

import { flushPromises, shallowMount } from '@vue/test-utils'
import { getAPI } from '@/api'
import VmGpuTab from '@/views/compute/VmGpuTab.vue'

jest.mock('@/api', () => ({ getAPI: jest.fn() }))

const source = { id: 'vm', hostid: 'source', state: 'Running', gpucount: 1 }
const destination = { ...source, hostid: 'destination' }
const device = id => ({
  id,
  gpucardid: 'card',
  gpucardname: 'GPU card',
  vgpuprofileid: 'profile',
  vgpuprofilename: 'Compute profile',
  gpudevicetype: 'MDEV'
})

function mountTab (initialCards) {
  let cards = initialCards
  getAPI.mockImplementation(command => {
    if (command === 'listGpuDevices') {
      return Promise.resolve({ listgpudevicesresponse: { gpudevice: cards } })
    }
    const devices = Object.fromEntries(cards.map(({ id }) => [id, {
      status: 'available',
      metrics: { utilizationPercent: id === 'source-a' ? 16 : 37 }
    }]))
    return Promise.resolve({
      getvirtualmachinegpuusageresponse: { virtualmachinegpuusage: { usage: JSON.stringify({ devices }) } }
    })
  })
  const wrapper = shallowMount(VmGpuTab, {
    props: { resource: source, active: true },
    global: {
      stubs: {
        'detail-tab-table': true,
        'router-link': true,
        'a-button': true,
        'a-alert': true
      },
      mocks: {
        $t: key => key,
        $store: { getters: { apis: { listGpuDevices: {}, getVirtualMachineGpuUsage: {} }, userInfo: {} } }
      }
    }
  })
  return { wrapper, setCards: updated => { cards = updated } }
}

test('keeps the monitor open and collects the uniquely matching vGPU on the destination', async () => {
  const { wrapper, setCards } = mountTab([device('source-a')])
  await flushPromises()
  wrapper.vm.selectUsage('source-a')
  await flushPromises()
  expect(wrapper.vm.selectedReading.metrics.utilizationPercent).toBe(16)

  setCards([])
  await wrapper.setProps({ resource: { ...source, state: 'Migrating' } })
  await flushPromises()
  expect(wrapper.find('.vm-gpu-monitor').exists()).toBe(true)
  expect(wrapper.vm.selectedReading).toBeUndefined()

  setCards([device('destination-a')])
  await wrapper.setProps({ resource: destination })
  await flushPromises()
  expect(wrapper.find('.vm-gpu-monitor').exists()).toBe(true)
  expect(wrapper.vm.selectedId).toBe('destination-a')
  expect(wrapper.vm.selectedReading.metrics.utilizationPercent).toBe(37)
  expect(getAPI).toHaveBeenLastCalledWith('getVirtualMachineGpuUsage', {
    virtualmachineid: 'vm', includeusage: true
  }, { preserveOnFailure: true })
  wrapper.unmount()
})

test.each([
  [[device('source-a'), device('source-b')], [device('destination-a')]],
  [[device('source-a')], [device('destination-a'), device('destination-b')]]
])('does not guess between duplicate profiles', async (sourceDevices, destinationDevices) => {
  const { wrapper, setCards } = mountTab(sourceDevices)
  await flushPromises()
  wrapper.vm.selectUsage('source-a')
  await flushPromises()

  setCards(destinationDevices)
  await wrapper.setProps({ resource: destination })
  await flushPromises()
  expect(wrapper.find('.vm-gpu-monitor').exists()).toBe(false)
  expect(wrapper.vm.selectedId).toBeUndefined()
  wrapper.unmount()
})

test('clears monitoring on navigation to another VM with the same profile', async () => {
  const { wrapper, setCards } = mountTab([device('source-a')])
  await flushPromises()
  wrapper.vm.selectUsage('source-a')
  await flushPromises()

  setCards([device('destination-a')])
  await wrapper.setProps({ resource: { ...destination, id: 'other-vm' } })
  await flushPromises()
  expect(wrapper.find('.vm-gpu-monitor').exists()).toBe(false)
  expect(wrapper.vm.selectedId).toBeUndefined()
  wrapper.unmount()
})
