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
import MoldDialog from '@/components/view/MoldDialog.vue'
import ResourceCreateWizard from '@/views/compute/wizard/ResourceCreateWizard.vue'
import RackDiagramTab from '@/views/infra/zone/RackDiagramTab.vue'

jest.mock('@/api', () => ({ getAPI: jest.fn(), postAPI: jest.fn() }))
jest.mock('ant-design-vue/lib/message', () => ({ success: jest.fn(), error: jest.fn(), warning: jest.fn() }))
jest.mock('vue-router', () => ({ useRouter: () => ({}) }))
jest.mock('vuex', () => ({ useStore: () => ({ getters: { darkMode: false } }) }))

const original = [{ name: '기존 랙', totalHeight: 42, items: [{ type: 'gap', height: 42 }] }]
let wrapper

beforeEach(async () => {
  jest.clearAllMocks()
  getAPI.mockImplementation(async command => {
    if (command === 'listZones') return { listzonesresponse: { zone: [{ id: 'zone-1', type: 'Core' }] } }
    if (command === 'listHosts') return { listhostsresponse: { host: [] } }
    if (command === 'listRackLayouts') return { listracklayoutsresponse: { racklayout: [{ content: JSON.stringify(original) }] } }
    throw new Error(`Unexpected GET ${command}`)
  })
  wrapper = shallowMount(RackDiagramTab, { global: { mocks: { $t: (key, params) => params?.racks ? key + ':' + params.racks : key }, stubs: { 'a-empty': true } } })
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

test('uses the grouped Europa wizard to add equipment and preserves rack placement rules', async () => {
  const view = wrapper.vm.$.setupState
  view.openDeviceModal(0, 0)
  await flushPromises()

  const wizard = wrapper.getComponent(ResourceCreateWizard)
  expect(wizard.props()).toMatchObject({ title: 'rackDiagram.addDevice', step: 0, splitScroll: true, grouped: true })
  expect(wizard.props('validateStep')(0)).toBe('rackDiagram.msg.checkDeviceSetup')
  expect(view.parsedRacks[0].items).toEqual([{ type: 'gap', height: 42 }])

  view.deviceForm.label = 'New rack server'
  wizard.vm.$emit('update:step', 1)
  await nextTick()
  expect(wizard.props('step')).toBe(1)
  expect(wizard.props('validateStep')(0)).toBe('')
  view.submitDeviceModal()
  await nextTick()

  expect(view.deviceModalVisible).toBe(false)
  expect(view.parsedRacks[0].items).toEqual([
    expect.objectContaining({ type: 'server', label: 'New rack server', height: 2 }),
    { type: 'gap', height: 40 }
  ])
  expect(view.isDirty).toBe(true)
  expect(postAPI).not.toHaveBeenCalled()

  view.openDeviceModal(0, 0)
  await nextTick()
  expect(wrapper.findComponent(ResourceCreateWizard).exists()).toBe(false)
  expect(wrapper.getComponent(MoldDialog).props()).toMatchObject({ title: 'rackDiagram.deviceConfig', size: 'lg', formActions: true })
  expect(view.deviceForm.label).toBe('New rack server')
})

const rackHostRef = 'host:12345678-1234-1234-1234-123456789abc'
const otherHostRef = 'host:abcdef12-1234-1234-1234-123456789abc'
const equipment = { type: 'server', label: 'Host A', height: 2, sourceRef: rackHostRef, specs: [{ key: 'cpu', value: '4' }] }

test('shows the connected rack and blocks new manual host links in both dialogs', async () => {
  const view = wrapper.vm.$.setupState
  view.parsedRacks = [
    { name: 'Rack A', totalHeight: 4, items: [equipment, { type: 'gap', height: 2 }] },
    { name: 'Rack B', totalHeight: 4, items: [{ ...equipment, label: 'Host B', sourceRef: otherHostRef }, { type: 'gap', height: 2 }] }
  ]
  view.inventoryOptions = [{ value: rackHostRef, label: 'Host A' }, { value: otherHostRef, label: 'Host B' }]
  view.openDeviceModal(1, 1)
  expect(view.deviceLinkOptions[0]).toMatchObject({ disabled: true, label: expect.stringContaining('Rack A') })

  view.deviceForm.label = 'New device'
  view.deviceForm.sourceRef = rackHostRef
  view.submitDeviceModal()
  expect(view.deviceModalVisible).toBe(true)
  expect(view.deviceFormErrors.sourceRef).toContain('Rack A')
  expect(view.parsedRacks[1].items[1].type).toBe('gap')
  view.closeDeviceModal()

  view.selectedDeviceRackIndex = 1
  view.selectedDeviceItemIndex = 0
  view.openAssetLinkModal()
  expect(view.assetLinkOptions[0]).toMatchObject({ disabled: true, label: expect.stringContaining('Rack A') })
  expect(view.assetLinkOptions[1].disabled).toBeUndefined()
  view.assetLinkDraft = rackHostRef
  view.submitAssetLinkModal()
  expect(view.assetLinkModalVisible).toBe(true)
  expect(message.warning).toHaveBeenCalledWith(expect.stringContaining('Rack A'))
  expect(view.parsedRacks[1].items[0].sourceRef).toBe(otherHostRef)
})

test('clears just host links when cloning equipment or a rack', async () => {
  const view = wrapper.vm.$.setupState
  const storage = { type: 'storage', label: 'Storage', height: 2, sourceRef: 'storage:volume-1' }
  view.parsedRacks = [{ name: 'Rack A', totalHeight: 6, items: [equipment, storage, { type: 'gap', height: 2 }] }]
  view.cloneRack(0)
  expect(view.parsedRacks[1].items).toEqual([{ ...equipment, sourceRef: null }, storage, { type: 'gap', height: 2 }])

  view.cloneItem(0, 0)
  expect(view.parsedRacks[0].items).toEqual([equipment, storage, { ...equipment, sourceRef: null }])
  expect(view.duplicateHostLinks).toHaveLength(0)
})

test('warns about imported duplicates and still saves their original links', async () => {
  const view = wrapper.vm.$.setupState
  const layout = [
    { name: 'Rack A', totalHeight: 2, items: [equipment] },
    { name: 'Rack B', totalHeight: 2, items: [{ ...equipment, sourceRef: rackHostRef.toUpperCase() }] }
  ]
  const reader = jest.spyOn(FileReader.prototype, 'readAsText').mockImplementation(function () {
    this.onload({ target: { result: JSON.stringify(layout) } })
  })

  try {
    view.handleImport({ target: { files: [new File([], 'racks.json')], value: 'racks.json' } })
  } finally {
    reader.mockRestore()
  }
  await nextTick()
  expect(view.duplicateHostLinks).toEqual([{
    hostId: rackHostRef.slice(5),
    name: 'Host A',
    racks: ['Rack A', 'Rack B']
  }])
  view.openDeviceModal(0, 0)
  expect(view.getHostLinkConflict(rackHostRef, view.deviceModalItem)).toBe('')
  view.closeDeviceModal()

  postAPI.mockResolvedValueOnce({})
  expect(await view.saveRackData()).toBe(true)
  expect(postAPI.mock.calls[0][1].content).toBe(JSON.stringify(layout))
})
