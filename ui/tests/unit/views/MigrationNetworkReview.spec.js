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

/** @jest-environment jsdom */

import { flushPromises, shallowMount } from '@vue/test-utils'
import { getAPI } from '@/api'
import MultiNetworkSelection from '@/views/compute/wizard/MultiNetworkSelection.vue'
import CheckBoxInputPair from '@/components/CheckBoxInputPair.vue'

jest.mock('@/api', () => ({ getAPI: jest.fn() }))

const response = {
  listnetworksresponse: {
    network: [
      { id: 'default', type: 'Isolated' },
      { id: 'demo', type: 'Isolated' },
      { id: 'l2', type: 'L2' }
    ]
  }
}

function mountNetworks (items) {
  return shallowMount({ ...MultiNetworkSelection, render: () => null }, {
    props: { items, zoneId: 'zone', hypervisor: 'KVM', selectionEnabled: false, filterMatchKey: 'broadcasturi' },
    global: { mocks: { $t: key => key } }
  })
}

const latest = wrapper => wrapper.emitted('select-multi-network').slice(-1)[0][0]

beforeEach(() => {
  getAPI.mockReset().mockResolvedValue(response)
})

it.each(['4000', 'nutanix-nic'])('keeps network and immediate IP edits on review and back for %s', async id => {
  const nic = { id, vlanid: -1 }
  const wrapper = mountNetworks([nic])
  await flushPromises()
  wrapper.vm.handleNetworkChange(nic, 'demo')
  wrapper.vm.setIpAddress(id, false, '192.0.2.11')
  expect(latest(wrapper)[id]).toEqual({ network: 'demo', ipAddress: '192.0.2.11' })
  await wrapper.setProps({ items: [{ ...nic }] })
  await flushPromises()
  expect(getAPI).toHaveBeenCalledTimes(1)
  expect(latest(wrapper)[id]).toEqual({ network: 'demo', ipAddress: '192.0.2.11' })
  wrapper.vm.setIpAddress(id, true, '')
  expect(latest(wrapper)[id].ipAddress).toBe('auto')
  wrapper.vm.handleNetworkChange(nic, 'l2')
  expect(latest(wrapper)[id]).toEqual({ network: 'l2' })
})

it('ignores stale responses when the target zone changes', async () => {
  let finishRequest
  getAPI.mockReturnValueOnce(new Promise(resolve => { finishRequest = resolve }))
  const wrapper = mountNetworks([{ id: 'a' }, { id: 'b' }])
  await wrapper.setProps({ zoneId: 'other' })
  await flushPromises()
  wrapper.vm.handleNetworkChange({ id: 'b' }, 'demo')
  wrapper.vm.setIpAddress('b', false, '192.0.2.12')
  finishRequest(response)
  await flushPromises()
  expect(latest(wrapper)).toEqual({
    a: { network: 'default', ipAddress: 'auto' },
    b: { network: 'demo', ipAddress: '192.0.2.12' }
  })
})

it('emits the last typed address without waiting for a timer', () => {
  const wrapper = shallowMount({ ...CheckBoxInputPair, render: () => null }, {
    props: { resourceKey: 'nic', checkBoxLabel: 'Auto' }
  })
  wrapper.vm.handleInputChange({ target: { value: '192.0.2.1' } })
  expect(wrapper.emitted('handle-checkinputpair-change')[0]).toEqual(['nic', false, '192.0.2.1'])
})
