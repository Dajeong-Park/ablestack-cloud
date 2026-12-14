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

import { isVmPowerAction, reviewVmPower, vmPowerTargets } from '@/utils/vmPowerReview'
import { observationRows } from '../../fixtures/vmObservation'

const api = 'stopVirtualMachine'
const vm = { ...observationRows[0], account: 'sample', domainid: 'domain', projectid: 'project' }
const second = { ...vm, id: 'other', name: 'VM 2' }
const base = {
  features: { vmobservationenabled: true },
  project: { id: 'project' },
  apis: { listVirtualMachines: {}, [api]: {} },
  userInfo: { roletype: 'User' }
}
const allowed = name => ({ listapisresponse: { api: [{ name, params: [{ name: 'forced' }] }] } })
const response = rows => ({ listvirtualmachinesresponse: { count: rows.length, virtualmachine: rows } })
const reader = rows => jest.fn(async (name, params) => name === 'listApis' ? allowed(params.name) : response(rows))
const check = (read, rows = [vm], options = {}) => reviewVmPower(read, options.api || api, vmPowerTargets(rows),
  options.ids || rows.map(row => row.id), options.getters || base, options.form || {})
const error = key => expect.objectContaining({ error: 'vm.obs.power.' + key })

test('approval binds to the displayed snapshot, reloads project access and issues one read for a same-project batch', async () => {
  const mutable = { ...vm, observation: { ...vm.observation } }
  const captured = vmPowerTargets([mutable])
  mutable.observation.decision = 'SUSPECT'
  mutable.name = 'different'
  expect(captured[0].observation.decision).toBe('QMP_DEGRADED')
  expect(captured[0].name).toBe(vm.name)
  const read = reader([second, vm])
  expect(await check(read, [vm, second])).toEqual({})
  expect(read.mock.calls).toHaveLength(2)
  expect(read.mock.calls[0].slice(0, 2)).toEqual(['listApis', { name: api, projectid: 'project' }])
  expect(read.mock.calls[1][1]).toMatchObject({ projectid: 'project', ids: vm.id + ',other', details: 'all,observation' })
  expect(isVmPowerAction('destroyVirtualMachine')).toBe(false)
})

test.each([
  { state: 'Stopped' },
  { ftctlprotected: true },
  { clonefastphase: 'flattening' },
  { observation: { availability: 'AVAILABLE', decision: 'PROTECTED' } }
])('one blocked row prevents the whole batch %o', async change => {
  expect(await check(reader([vm, { ...second, ...change }]), [vm, second])).toEqual(error('blocked'))
})

test.each([
  ['startVirtualMachine', 'Stopped', 'start'],
  ['stopVirtualMachine', 'Running', 'stop'],
  ['rebootVirtualMachine', 'Running', 'reboot']
])('DR restrictions that appeared after confirmation block the entire %s batch', async (api, state, operation) => {
  const getters = { ...base, apis: { ...base.apis, [api]: {} } }
  const rows = [vm, second].map(row => ({ ...row, state }))
  const blocked = { ...rows[1], drvmoperationrestrictions: { [operation]: 'OPERATION_BLOCKED' } }
  expect(await check(reader([rows[0], blocked]), rows, { getters, api })).toEqual(error('blocked'))
  const other = { ...rows[1], drvmoperationrestrictions: { migrate: 'OPERATION_BLOCKED' } }
  expect(await check(reader([rows[0], other]), rows, { getters, api })).toEqual({})
})

test('an unexpected, missing, duplicate or cross-tenant target never replaces the approved identity', async () => {
  for (const rows of [[], [second], [vm, vm], [{ ...vm, projectid: 'other' }], [{ ...vm, account: 'other' }]]) {
    expect(await check(reader(rows))).toEqual({ error: 'vm.obs.power.changed' })
  }
  const read = reader([vm])
  expect(await check(read, [vm], { ids: [second.id] })).toEqual(error('changed'))
  expect(await check(read, [vm], { getters: { ...base, project: { id: 'other' } } })).toEqual(error('changed'))
  expect(read).not.toHaveBeenCalled()
})

test('a changed decision or host requires new consent, refreshing timestamps alone does not', async () => {
  const fresh = { ...vm, observation: { ...vm.observation, decision: 'SUSPECT' } }
  const result = await check(reader([fresh]))
  expect(result).toEqual(error('reconfirm'))
  expect(result.targets[0].observation.decision).toBe('SUSPECT')
  expect(await check(reader([fresh]), result.targets)).toEqual({})
  expect(await check(reader([{ ...vm, hostid: 'new' }]))).toEqual(error('reconfirm'))
  expect(await check(reader([{ ...vm, observation: { ...vm.observation, agesec: 5, observedat: '2026-12-14T03:24:57Z' } }]))).toEqual({})
})

test('forced stop requires the API parameter and current role or fresh user capability', async () => {
  const form = { forced: true }
  const read = reader([vm])
  expect(await check(read, [vm], { form })).toEqual(error('blocked'))
  expect(read).not.toHaveBeenCalled()
  expect(await check(read, [vm], { form, getters: { ...base, userInfo: { roletype: 'Admin' } } })).toEqual({})
  const getters = { ...base, features: { ...base.features, allowuserforcestopvm: true } }
  const caps = allow => reader([vm]).mockResolvedValueOnce(allowed(api)).mockResolvedValueOnce({ listcapabilitiesresponse: { capability: { allowuserforcestopvm: allow } } })
  expect(await check(caps(false), [vm], { getters, form })).toEqual(error('blocked'))
  expect(await check(caps(true), [vm], { getters, form })).toEqual({})
  expect(await check(reader([vm]).mockResolvedValueOnce({ listapisresponse: { api: [{ name: api }] } }), [vm], { getters, form })).toEqual(error('blocked'))
})

test('no grant, revoked grant and unavailable read are distinct safe exits', async () => {
  expect(await check(reader([vm]), [vm], { getters: { ...base, apis: {} } })).toEqual(error('blocked'))
  expect(await check(reader([vm]).mockResolvedValueOnce(allowed('startVirtualMachine')))).toEqual(error('blocked'))
  expect(await check(jest.fn().mockRejectedValue({ response: { status: 403 } }))).toEqual(error('blocked'))
  expect(await check(jest.fn().mockRejectedValue({ response: { status: 503 } }))).toEqual(error('failed'))
})

test('existing reboot/offline and start/fast clone rules remain in force for metric-only and older servers', async () => {
  for (const [api, state, conflict] of [
    ['rebootVirtualMachine', 'Running', { hostcontrolstate: 'Offline' }],
    ['startVirtualMachine', 'Stopped', { clonefastphase: 'flattening' }]
  ]) {
    const getters = { ...base, apis: { listVirtualMachinesMetrics: {}, [api]: {} }, features: {} }
    const row = { ...vm, state, observation: undefined }
    const read = reader([row])
    expect(await check(read, [row], { getters, api })).toEqual({})
    expect(read.mock.calls[1][0]).toBe('listVirtualMachinesMetrics')
    expect(read.mock.calls[1][1].details).toBe('all')
    expect(await check(reader([{ ...row, ...conflict }]), [row], { getters, api })).toEqual(error('blocked'))
  }
})
