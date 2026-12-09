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

import { nextTick } from 'vue'
import { flushPromises, shallowMount } from '@vue/test-utils'
import { message } from 'ant-design-vue'
import { getAPI, postAPI } from '@/api'
import RackDiagramTab from '@/views/infra/zone/RackDiagramTab.vue'

jest.mock('@/api', () => ({ getAPI: jest.fn(), postAPI: jest.fn() }))
jest.mock('ant-design-vue/lib/message', () => ({ success: jest.fn(), error: jest.fn() }))
jest.mock('vue-router', () => ({ useRouter: () => ({}) }))
jest.mock('vuex', () => ({ useStore: () => ({ getters: { darkMode: false } }) }))

const original = [{ name: '기존 랙', totalHeight: 42, items: [{ type: 'gap', height: 42 }] }]
let wrapper

beforeEach(async () => {
  jest.clearAllMocks()
  getAPI.mockImplementation(async command => {
    if (command === 'listZones') return { listzonesresponse: { zone: [{ id: 'zone-1', type: 'Core' }] } }
    if (command === 'listRackLayouts') return { listracklayoutsresponse: { racklayout: [{ content: JSON.stringify(original) }] } }
    throw new Error(`Unexpected GET ${command}`)
  })
  wrapper = shallowMount(RackDiagramTab, { global: { mocks: { $t: key => key }, stubs: { 'a-empty': true } } })
  await flushPromises()
})

afterEach(() => wrapper?.unmount())

test('sends the full edited layout through POST and clears the pending change after success', async () => {
  const view = wrapper.vm.$.setupState
  view.parsedRacks[0].name = '수정된 랙'
  await nextTick()
  postAPI.mockResolvedValueOnce({})

  expect(await view.saveRackData()).toBe(true)
  expect(postAPI).toHaveBeenCalledWith('updateRackLayout', {
    zoneid: 'zone-1',
    name: 'default',
    content: JSON.stringify([{ ...original[0], name: '수정된 랙' }])
  }, { preserveOnFailure: true })
  expect(getAPI.mock.calls.map(([command]) => command)).toEqual(['listZones', 'listRackLayouts'])
  expect(view.isDirty).toBe(false)
})

test('keeps edits available for retry when the POST fails', async () => {
  const view = wrapper.vm.$.setupState
  view.parsedRacks[0].name = '저장 전 랙'
  await nextTick()
  postAPI.mockRejectedValueOnce(new Error('Save rejected'))
  const consoleError = jest.spyOn(console, 'error').mockImplementation(() => {})

  try {
    expect(await view.saveRackData()).toBe(false)
    expect(message.error).toHaveBeenCalledWith('rackDiagram.msg.rackSaveFailed')
    expect(view.parsedRacks[0].name).toBe('저장 전 랙')
    expect(view.isDirty).toBe(true)
    expect(view.saving).toBe(false)
  } finally {
    consoleError.mockRestore()
  }
})
