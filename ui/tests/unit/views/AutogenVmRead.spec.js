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

import Autogen from '@/views/AutogenView'
import InstanceTab from '@/views/compute/InstanceTab'
import { vmReadApi } from '@/utils/vmRead'
import { hasAccessToRoute } from '@/store/modules/permission'
import store from '@/store'
import { getAPI, callAPI } from '@/api'
jest.mock('@/api', () => ({ getAPI: jest.fn(), postAPI: jest.fn(), callAPI: jest.fn() }))
jest.mock('@/store', () => ({ getters: {}, state: { user: { token: 'session' } } }))
jest.mock('@/config/router', () => ({ asyncRouterMap: () => [], constantRouterMap: [] }))
const id = '12345678-1234-1234-1234-123456789abc'
const caps = { listVirtualMachines: {}, listVirtualMachinesMetrics: {} }
function context (apis, detail = false, metrics = false) {
  store.getters = { apis, metrics, defaultListViewPageSize: 20, userInfo: { id: 'u', roleid: 'r', roletype: 'User' }, project: {}, customColumns: {}, listAllProjects: false }
  const c = { $store: store, $route: { name: 'vm', path: detail ? '/vm/' + id : '/vm', fullPath: detail ? '/vm/' + id : '/vm', params: detail ? { id } : {}, query: {}, meta: { name: 'vm', permission: ['listVirtualMachinesMetrics'], permissionAny: Object.keys(caps), params: { details: 'iso,volume' }, columns: ['displayname', 'state'], details: ['name', 'id'], actions: [], filters: [] } }, $router: { replace: jest.fn(), push: jest.fn() }, $refs: { listview: { resetSelection: jest.fn() } }, $emit: jest.fn(), $t: k => k, $showIcon: () => false, $i18n: { locale: 'ko_KR' }, $nextTick: cb => cb(), $notifyError: jest.fn() }
  Object.assign(c, Autogen.data.call(c)); Object.entries(Autogen.methods).forEach(([k, f]) => { c[k] = f.bind(c) }); c.updateSelectedColumns = jest.fn(); return c
}
function readCalls () { return [...getAPI.mock.calls, ...callAPI.mock.calls] }
beforeEach(() => { jest.clearAllMocks(); const respond = async api => ({ [api.toLowerCase() + 'response']: { virtualmachine: [{ id, name: 'VM', isos: [{ id: 'media' }] }], count: 1 } }); callAPI.mockImplementation(respond); getAPI.mockImplementation(respond) })
test.each([[{}, false], [{ listVirtualMachines: {} }, true], [{ listVirtualMachinesMetrics: {} }, true], [caps, true]])('VM list/detail routes use explicit alternative read grants %o', (apis, allowed) => {
  for (const path of ['/vm', '/vm/' + id])expect(hasAccessToRoute(Object.keys(apis), { path, meta: { permission: ['listVirtualMachinesMetrics'], permissionAny: Object.keys(caps) } })).toBe(allowed)
})
test('other multi-permission routes retain all-required behavior', () => { expect(hasAccessToRoute(['a'], { meta: { permission: ['a', 'b'] } })).toBe(false); expect(hasAccessToRoute(['a', 'b'], { meta: { permission: ['a', 'b'] } })).toBe(true) })
test.each([false, true])('basic-only VM read works with saved metrics preference %s', async metrics => {
  const c = context({ listVirtualMachines: {} }, false, metrics); await c.fetchData(); expect(readCalls()).toHaveLength(1); expect(readCalls()[0][0]).toBe('listVirtualMachines'); expect(readCalls()[0][1]).toEqual(expect.objectContaining({ details: 'iso,volume' })); expect(c.items[0].id).toBe(id)
})
test('basic-only direct detail uses allowed API and preserves ISO metadata', async () => { const c = context({ listVirtualMachines: {} }, true, true); await c.fetchData(); expect(readCalls()).toHaveLength(1); expect(readCalls()[0][0]).toBe('listVirtualMachines'); expect(c.resource.isos).toEqual([{ id: 'media' }]) })
test('neither grant sends no broad/empty command or stale selection', async () => { const c = context({}); c.items = [{ id }]; c.selectedRowKeys = [id]; await c.fetchData(); expect(callAPI).not.toHaveBeenCalled(); expect(getAPI).not.toHaveBeenCalled(); expect(c.items).toEqual([]); expect(c.selectedRowKeys).toEqual([]); expect(c.listRefreshError).toBe(true) })
test('metrics-only roles retain their previous allowed query', () => { expect(vmReadApi({ listVirtualMachinesMetrics: {} }, { metrics: false })).toBe('listVirtualMachinesMetrics'); expect(vmReadApi(caps, { metrics: false })).toBe('listVirtualMachines'); expect(vmReadApi(caps, { dataView: true })).toBe('listVirtualMachinesMetrics') })
test('usage history deep link is not an unauthorized graph request', () => { const c = { $route: { query: { tab: 'stats' }, path: '/vm/' + id }, $store: { getters: { apis: { listVirtualMachines: {} } } } }; expect(InstanceTab.methods.resolveCurrentTabFromRoute.call(c)).toBe('details') })

test.each([[false, false], [true, false], [false, true], [true, true]])('supported VM page uses one observation request (metrics=%s detail=%s)', async (metrics, detail) => {
  const c = context(caps, detail, metrics)
  c.isVmUi = true
  c.$store.getters.features = { vmobservationenabled: true }
  c.vmObservationEnabled = true
  await c.fetchData()
  expect(readCalls()).toHaveLength(1)
  const [api, params] = readCalls()[0]
  expect(api).toBe(detail || metrics ? 'listVirtualMachinesMetrics' : 'listVirtualMachines')
  expect(params.details.split(',').filter(v => v === 'observation')).toHaveLength(1)
  if (detail) expect(params.id).toBe(id)
})

test.each([403, 404, 503])('same VM keeps historical information only for transient failure %s', async status => {
  const c = context(caps, true)
  c.isVmUi = true
  c.vmObservationEnabled = true
  c.$store.getters.features = { vmobservationenabled: true }
  await c.fetchData()
  expect(c.resource.id).toBe(id)
  c.resource.observation = { availability: 'AVAILABLE', decision: 'HEALTHY' }
  const fail = async () => { throw Object.assign(new Error('failed'), { response: { status } }) }
  callAPI.mockImplementation(fail)
  getAPI.mockImplementation(fail)
  await c.fetchData({ irefresh: true })
  expect(c.listRefreshError).toBe(true)
  if (status === 503) {
    expect(c.resource.observation.decision).toBe('HEALTHY')
  } else {
    expect(c.resource).toEqual({})
    expect(c.items).toEqual([])
    expect(c.$emit).toHaveBeenCalledWith('change-resource', {})
  }
})

test.each(['events', 'comments'])('unauthorized %s deep links return to the details tab', tab => {
  const c = { $route: { query: { tab }, path: '/vm/' + id }, $store: { getters: { apis: { listVirtualMachines: {} } } } }
  expect(InstanceTab.methods.resolveCurrentTabFromRoute.call(c)).toBe('details')
})

test('late capability discovery updates VM defaults without writing a preference or overriding an explicit hidden column', async () => {
  const c = context(caps)
  c.isVmUi = true
  c.$store.dispatch = jest.fn()
  c.vmObservationEnabled = false
  c.$store.getters.features = {}
  c.$route.meta.columns = () => c.vmObservationEnabled ? ['displayname', 'state', 'observation'] : ['displayname', 'state']
  c.updateSelectedColumns = Autogen.methods.updateSelectedColumns.bind(c)
  await c.fetchData()
  expect(c.selectedColumns).toEqual(['displayname', 'state'])
  c.listSchemaScope = null
  c.vmObservationEnabled = true
  c.$store.getters.features.vmobservationenabled = true
  await c.fetchData({ irefresh: true })
  expect(c.columns.map(column => column.key)).toEqual(['displayname', 'state', 'observation', 'filtercolumn'])
  expect(c.$store.dispatch).not.toHaveBeenCalledWith('SetCustomColumns', expect.anything())
  c.updateSelectedColumns('observation')
  const stored = c.$store.getters.customColumns.u['/vm']
  expect(stored).toEqual(['displayname', 'state'])
  c.listSchemaScope = null
  await c.fetchData({ irefresh: true })
  expect(c.columns.map(column => column.key)).toEqual(['displayname', 'state', 'filtercolumn'])
  c.updateSelectedColumns('observation')
  expect(c.selectedColumns).toContain('observation')
  expect(stored).toEqual(['displayname', 'state'])
})

test('concurrent refresh coalesces requests and a late response cannot populate a different project', async () => {
  const c = context(caps)
  c.isVmUi = true
  c.vmObservationEnabled = true
  c.$store.getters.features = { vmobservationenabled: true }
  const pending = []
  const wait = api => new Promise(resolve => pending.push(rows => resolve({ [api.toLowerCase() + 'response']: { virtualmachine: rows, count: rows.length } })))
  callAPI.mockImplementation(wait)
  getAPI.mockImplementation(wait)
  const original = c.fetchData()
  const repeat = c.fetchData({ irefresh: true })
  expect(pending).toHaveLength(1)
  c.$store.getters.project = { id: 'another-project' }
  const newer = c.fetchData()
  expect(pending).toHaveLength(2)
  pending[1]([{ id: 'new', projectid: 'another-project', observation: { availability: 'PENDING' } }])
  await newer
  pending[0]([{ id, observation: { availability: 'AVAILABLE', decision: 'HEALTHY' } }])
  await Promise.all([original, repeat])
  expect(c.items.map(row => row.id)).toEqual(['new'])
  expect(c.items[0].observation.availability).toBe('PENDING')
})
