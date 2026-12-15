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

import { reactive } from 'vue'
import { shallowMount } from '@vue/test-utils'
import { backupColumnVisible, backupMenuVisible, configuredBackupProviders, loadBackupProvidersByZone } from '@/utils/backupProviderVisibility'
import offerings from '@/config/section/offering'
import repository from '@/config/section/infra/backupRepositories'
import ListView from '@/components/view/ListView.vue'
import SMenu from '@/components/menu/SMenu.vue'
import CreateOffering from '@/views/offering/CreateBackupOffering.vue'
import ImportOffering from '@/views/offering/ImportBackupOffering.vue'
import store from '@/store'
import { getAPI, postAPI } from '@/api'

jest.mock('@/store', () => ({ getters: { features: {}, apis: {}, userInfo: {} } }))
jest.mock('@/api', () => ({ getAPI: jest.fn(), postAPI: jest.fn() }))

const actions = offerings.children.find(section => section.name === 'backupoffering').actions
const action = api => actions.find(action => action.api === api)
const configure = zones => { store.getters.features = { backupProvidersByZone: zones } }
const providerResponse = names => ({ listbackupprovidersforzoneresponse: { providers: names.map(name => ({ name })) } })
const route = zoneid => ({ path: '/backup', name: 'backup', meta: { name: 'backup' }, params: {}, query: zoneid ? { zoneid } : {} })

beforeEach(() => { jest.clearAllMocks(); configure({}) })

test('discovers configured providers per Zone and hides a disabled or failed Zone', async () => {
  const discover = jest.fn((apis, api, { zoneid }) => Promise.resolve({
    a: providerResponse([' KBOSS ', 'kboss', 'ablestack-nas']),
    b: providerResponse(['ablestack-netbackup']),
    disabled: undefined,
    failed: { listbackupprovidersforzoneresponse: { errorcode: 530, providers: [{ name: 'kboss' }] } }
  }[zoneid]))
  const zones = await loadBackupProvidersByZone(discover, { listBackupProvidersForZone: {} }, ['a', 'b', 'disabled', 'failed'].map(id => ({ id })))
  expect(zones).toEqual({ a: ['kboss', 'ablestack-nas'], b: ['ablestack-netbackup'], disabled: [], failed: [] })
  configure(zones)
  expect(configuredBackupProviders(store.getters)).toEqual(['kboss', 'ablestack-nas', 'ablestack-netbackup'])
  expect(configuredBackupProviders(store.getters, 'b')).toEqual(['ablestack-netbackup'])
  expect(discover.mock.calls.every(([, api]) => api === 'listBackupProvidersForZone')).toBe(true)
})

test('does not discover providers without permission or trust an inherited API grant', async () => {
  const discover = jest.fn()
  await expect(loadBackupProvidersByZone(discover, {}, [{ id: 'a' }])).resolves.toBeUndefined()
  await expect(loadBackupProvidersByZone(discover, Object.create({ listBackupProvidersForZone: {} }), [{ id: 'a' }])).resolves.toBeUndefined()
  expect(discover).not.toHaveBeenCalled()
})

test.each([
  [[], false, false, false],
  [['kboss'], true, false, false],
  [['ablestack-nas'], false, true, true],
  [['ablestack-commvault'], false, true, false],
  [['ablestack-netbackup'], false, true, false],
  [['ablestack-veeam'], false, true, false],
  [['veeam', 'networker'], false, true, false],
  [['kboss', 'ablestack-nas'], true, true, true]
])('shows the supported offering and repository actions for %j', (providers, create, importOffering, addRepository) => {
  configure({ zone: providers })
  expect(action('createBackupOffering').show()).toBe(create)
  expect(action('importBackupOffering').show()).toBe(importOffering)
  expect(repository.actions.find(action => action.api === 'addBackupRepository').show()).toBe(addRepository)
  expect(action('cloneBackupOffering').show({ provider: 'kboss' })).toBe(false)
  expect(action('cloneBackupOffering').show({ provider: 'ablestack-commvault' })).toBe(false)
})

test('a global provider setting alone cannot reveal actions before Zone discovery', () => {
  store.getters.features = { backupProviderPlugins: 'kboss,ablestack-nas' }
  expect(action('createBackupOffering').show()).toBe(false)
  expect(action('importBackupOffering').show()).toBe(false)
})

test('repository creation offers only Zones configured for its ABLESTACK NAS provider', () => {
  configure({ nas: ['ablestack-nas'], kboss: ['kboss'], thirdparty: ['ablestack-netbackup'], disabled: [] })
  const filter = repository.actions.find(action => action.api === 'addBackupRepository').mapping.zoneid.filter
  expect(['nas', 'kboss', 'thirdparty', 'disabled'].filter(id => filter({ id }))).toEqual(['nas'])
  expect(repository.actions.find(action => action.api === 'addBackupRepository').mapping.zoneid.params()).toEqual({ available: true, pagesize: -1 })
})

test('KBOSS status columns follow the filtered Zone; users can see their own KBOSS backups', () => {
  configure({ a: ['kboss'], b: ['ablestack-nas'] })
  for (const key of ['compressionstatus', 'validationstatus']) {
    expect(backupColumnVisible(key, store.getters, route())).toBe(true)
    expect(backupColumnVisible(key, store.getters, route('a'))).toBe(true)
    expect(backupColumnVisible(key, store.getters, route('b'), [{ provider: 'kboss' }])).toBe(false)
    expect(backupColumnVisible(key, { features: {} }, route(), [{ provider: 'kboss' }])).toBe(true)
    expect(backupColumnVisible(key, { features: {} }, route(), [{ provider: 'ablestack-nas' }])).toBe(false)
    expect(backupColumnVisible(key, store.getters, { meta: { name: 'runtimebundle' } })).toBe(true)
  }
})

test('the table and column picker hide saved KBOSS columns and react to provider changes', async () => {
  const getters = reactive({ features: { backupProvidersByZone: { a: ['ablestack-nas'] } }, apis: {}, userInfo: {} })
  const keys = ['name', 'compressionstatus', 'validationstatus']
  const wrapper = shallowMount(ListView, {
    props: { columns: keys.map(key => ({ key, dataIndex: key })), columnKeys: keys, selectedColumns: keys, items: [] },
    global: { mocks: { $route: route('a'), $store: { getters }, $t: key => key }, stubs: { RouterLink: true } }
  })
  expect(wrapper.vm.displayColumns.map(column => column.key)).toEqual(['name'])
  expect(wrapper.vm.visibleColumnKeys).toEqual(['name'])
  getters.features.backupProvidersByZone.a = ['kboss', 'ablestack-nas']
  await wrapper.vm.$nextTick()
  expect(wrapper.vm.displayColumns.map(column => column.key)).toEqual(keys)
  expect(wrapper.vm.visibleColumnKeys).toEqual(keys)
  wrapper.unmount()
})

test('the repository menu follows provider changes without regenerating routes', () => {
  const menu = [{ name: 'infra', children: [{ name: 'host' }, { name: 'backuprepository' }] }]
  configure({ zone: ['kboss'] })
  const ctx = { menu, $store: store }
  expect(SMenu.computed.menuData.call(ctx)[0].children.map(child => child.name)).toEqual(['host'])
  configure({ zone: ['ablestack-nas'] })
  expect(SMenu.computed.menuData.call(ctx)[0].children.map(child => child.name)).toEqual(['host', 'backuprepository'])
  expect(backupMenuVisible('backuprepository', store.getters)).toBe(true)
})

function createContext () {
  const ctx = {
    ...CreateOffering.data(),
    form: { zoneid: 'nas', name: 'Daily', description: 'Daily backup', ispublic: true, validationsteps: [] },
    formRef: { value: { validate: jest.fn().mockResolvedValue() } },
    $notifyError: jest.fn(),
    $emit: jest.fn()
  }
  for (const [name, method] of Object.entries(CreateOffering.methods)) ctx[name] = method.bind(ctx)
  return ctx
}

test('offering creation accepts only KBOSS Zones and submits the Zone ID even with duplicate names', async () => {
  const ctx = createContext()
  getAPI.mockImplementation((api, params) => {
    if (api === 'listZones') return Promise.resolve({ listzonesresponse: { zone: ['nas', 'kboss', 'disabled'].map(id => ({ id, name: 'Same name' })) } })
    if (params.zoneid === 'disabled') return Promise.reject(new Error('Disabled'))
    return Promise.resolve(providerResponse([params.zoneid === 'kboss' ? 'kboss' : 'ablestack-nas']))
  })
  await ctx.fetchZone()
  expect(ctx.zones.opts).toEqual([{ id: 'kboss', name: 'Same name' }])
  expect(ctx.form.zoneid).toBeUndefined()
  ctx.form.zoneid = 'nas'
  await ctx.handleSubmit()
  expect(postAPI).not.toHaveBeenCalled()
  ctx.form.zoneid = 'kboss'
  postAPI.mockResolvedValue({ createbackupofferingresponse: {} })
  await ctx.handleSubmit()
  expect(postAPI).toHaveBeenCalledWith('createBackupOffering', expect.objectContaining({ zoneid: 'kboss' }))
  expect(ctx.$notifyError).not.toHaveBeenCalled()
})

test('the import provider selector excludes KBOSS in a mixed Zone', async () => {
  const ctx = { ...ImportOffering.data(), selectedZoneId: 'zone', $notifyError: jest.fn() }
  getAPI.mockResolvedValue(providerResponse(['kboss', 'ablestack-nas', 'ablestack-netbackup']))
  await ImportOffering.methods.fetchProvider.call(ctx, 'zone')
  expect(ctx.providers.opts.map(provider => provider.name)).toEqual(['ablestack-nas', 'ablestack-netbackup'])
})
