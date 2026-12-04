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

import { mount } from '@vue/test-utils'
import { ref } from 'vue'
import { getAPI } from '@/api'
import { classifyRackHost, getRackHostId, listRackHosts, RACK_HOST_REFRESH_MS, useRackHostStatus } from '@/views/infra/zone/rackHostStatus'

jest.mock('@/api', () => ({ getAPI: jest.fn() }))

const id = 'a1234567-ab12-cd34-ef56-ab0123456789'
const missingId = 'b1234567-ab12-cd34-ef56-ab0123456789'
const server = { type: 'server', sourceRef: `host:${id}` }
const host = { id, state: 'Up', resourcestate: 'Enabled' }
const response = (rows, count = rows.length) => ({ listhostsresponse: { host: rows, count } })
const flush = async () => {
  for (let i = 0; i < 8; i++) await Promise.resolve()
}

beforeEach(() => getAPI.mockReset())

test.each([
  ['Up', 'Enabled', 'normal'], ['Up', 'Maintenance', 'maintenance'],
  ['Up', 'PrepareForMaintenance', 'preparing'], ['Up', 'Disabled', 'disabled'],
  ['Up', 'Degraded', 'degraded'], ['Up', 'ErrorInMaintenance', 'error'],
  ['Up', 'ErrorInPrepareForMaintenance', 'error'], ['Up', 'Error', 'error'],
  ['Disconnected', 'Maintenance', 'disconnected'], ['Down', 'Maintenance', 'error'],
  ['Alert', 'Enabled', 'error'], ['Error', 'Disabled', 'error'],
  ['Removed', 'Enabled', 'error'], ['Connecting', 'Enabled', 'connecting'],
  ['Rebalancing', 'Enabled', 'connecting'], ['Creating', 'Creating', 'connecting'],
  ['Unknown', 'Enabled', 'unknown'], ['Up', undefined, 'unknown']
])('%s / %s uses %s status', (state, resourcestate, status) => {
  expect(classifyRackHost({ state, resourcestate })).toBe(status)
})

test('accepts server UUID mappings only', () => {
  expect(getRackHostId({ ...server, sourceRef: `host:${id.toUpperCase()}` })).toBe(id)
  expect(getRackHostId({ ...server, type: 'switch' })).toBeUndefined()
  expect(getRackHostId({ ...server, sourceRef: 'host:matching-label' })).toBeUndefined()
  expect(getRackHostId({ type: 'server' })).toBeUndefined()
})

test('continues to later pages and matches UUIDs only', async () => {
  const first = Array.from({ length: 200 }, (_, index) => ({ id: String(index) }))
  getAPI.mockResolvedValueOnce(response(first, 201)).mockResolvedValueOnce(response([host], 201))
  const result = await listRackHosts([id, missingId], new AbortController().signal)
  expect(result.get(id)).toEqual(host)
  expect(result.has(missingId)).toBe(false)
  expect(getAPI.mock.calls.map(([command, params]) => [command, params.page])).toEqual([['listHosts', 1], ['listHosts', 2]])
})

test('deduplicates racks, recovers after a failed poll and pauses on hide or unmount', async () => {
  jest.useFakeTimers()
  let hidden = false
  const visibility = jest.spyOn(document, 'hidden', 'get').mockImplementation(() => hidden)
  getAPI.mockResolvedValueOnce(response([host]))
    .mockRejectedValueOnce(new Error('Request failed'))
    .mockResolvedValueOnce(response([{ ...host, state: 'Disconnected' }]))
    .mockResolvedValue(response([]))
  const racks = ref([{ items: [server] }, { items: [server, { ...server, sourceRef: `host:${missingId}` }] }])
  let result
  const wrapper = mount({ setup () { result = useRackHostStatus(racks); return () => null } })

  try {
    jest.advanceTimersByTime(0)
    await flush()
    expect(getAPI).toHaveBeenCalledTimes(1)
    expect(result.statuses.get(id).kind).toBe('normal')
    expect(result.statuses.has(missingId)).toBe(false)
    jest.advanceTimersByTime(RACK_HOST_REFRESH_MS)
    await flush()
    expect(result.statuses.get(id).kind).toBe('unavailable')
    expect(result.hosts.get(id).checkedAt).toBeTruthy()
    jest.advanceTimersByTime(RACK_HOST_REFRESH_MS)
    await flush()
    expect(result.statuses.get(id).kind).toBe('disconnected')

    hidden = true
    document.dispatchEvent(new Event('visibilitychange'))
    jest.advanceTimersByTime(4 * RACK_HOST_REFRESH_MS)
    await flush()
    expect(getAPI).toHaveBeenCalledTimes(3)
    expect(result.statuses.get(id).kind).toBe('unavailable')
  } finally {
    wrapper.unmount()
    jest.advanceTimersByTime(4 * RACK_HOST_REFRESH_MS)
    visibility.mockRestore()
    jest.useRealTimers()
  }
  expect(getAPI).toHaveBeenCalledTimes(3)
})
