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

import { computed, onActivated, onBeforeUnmount, onDeactivated, onMounted, reactive, watch } from 'vue'
import { getAPI } from '@/api'

export const RACK_HOST_REFRESH_MS = 10000
export const rackHostStatusesKey = Symbol('rackHostStatuses')
const hostPageSize = 200
const maxStatusAge = 2 * RACK_HOST_REFRESH_MS
const hostSourcePattern = /^host:([\da-f]{8}-(?:[\da-f]{4}-){3}[\da-f]{12})$/i

export function getRackHostId (item) {
  return item?.type === 'server' && typeof item.sourceRef === 'string'
    ? hostSourcePattern.exec(item.sourceRef)?.[1].toLowerCase()
    : undefined
}

export function classifyRackHost ({ state, resourcestate: resourceState }) {
  if (['Down', 'Alert', 'Error', 'Removed'].includes(state) ||
    ['Error', 'ErrorInMaintenance', 'ErrorInPrepareForMaintenance'].includes(resourceState)) return 'error'
  if (state === 'Disconnected') return 'disconnected'
  if (resourceState === 'Maintenance') return 'maintenance'
  if (resourceState === 'PrepareForMaintenance') return 'preparing'
  if (resourceState === 'Degraded') return 'degraded'
  if (['Connecting', 'Rebalancing', 'Creating'].includes(state) || resourceState === 'Creating') return 'connecting'
  if (['Disabled', 'Unmanaged'].includes(resourceState)) return 'disabled'
  if (state === 'Up' && resourceState === 'Enabled') return 'normal'
  return 'unknown'
}

export async function listRackHosts (ids, signal) {
  const remaining = new Set(ids)
  const hosts = new Map()
  for (let page = 1; remaining.size && !signal.aborted; page++) {
    const json = await getAPI('listHosts', {
      type: 'Routing',
      listall: true,
      details: 'min',
      page,
      pagesize: hostPageSize
    }, { preserveOnFailure: true, timeout: 8000, signal })
    const result = json?.listhostsresponse
    if (!result || (result.host != null && !Array.isArray(result.host))) throw new Error('Invalid listHosts response')
    const rows = result.host || []
    for (const host of rows) {
      const id = String(host?.id || '').toLowerCase()
      if (remaining.delete(id)) hosts.set(id, host)
    }
    const count = Number(result.count)
    const offset = (page - 1) * hostPageSize
    if (Number.isFinite(count) && offset + rows.length < count && rows.length < hostPageSize) {
      throw new Error('Incomplete listHosts page')
    }
    if (rows.length < hostPageSize || (Number.isFinite(count) && offset + rows.length >= count)) break
  }
  return hosts
}

export function useRackHostStatus (racks) {
  const hosts = reactive(new Map())
  // The equipment faces depend on this map only. Updating timestamps or unchanged
  // status values does not invalidate the rack canvas or the other LEDs.
  const statuses = reactive(new Map())
  const hostIds = computed(() => [...new Set(racks.value.flatMap(rack =>
    Array.isArray(rack?.items) ? rack.items.map(getRackHostId).filter(Boolean) : []))].sort().join(','))

  let active = false
  let timer
  let expiryTimer
  let pending
  let refreshRequested = false
  let lastChecked = 0

  const setLedStatus = (id, kind, host) => {
    const entry = statuses.get(id)
    const { state, resourcestate } = host || {}
    if (entry?.kind !== kind || entry.state !== state || entry.resourcestate !== resourcestate) {
      statuses.set(id, { kind, state, resourcestate })
    }
  }

  const markUnavailable = () => {
    for (const [id, entry] of hosts) {
      if (entry.status === 'unavailable') continue
      hosts.set(id, { ...entry, status: 'unavailable' })
      setLedStatus(id, 'unavailable')
    }
  }

  const schedule = (delay) => {
    clearTimeout(timer)
    if (active && !document.hidden && hostIds.value) timer = setTimeout(refresh, delay)
  }

  async function refresh () {
    const scope = hostIds.value
    if (!active || document.hidden || !scope) return
    if (pending) {
      refreshRequested = true
      return
    }

    const controller = new AbortController()
    pending = controller
    try {
      const found = await listRackHosts(scope.split(','), controller.signal)
      if (controller.signal.aborted || scope !== hostIds.value) return

      lastChecked = Date.now()
      for (const id of scope.split(',')) {
        const host = found.get(id)
        if (!host) {
          hosts.delete(id)
          statuses.delete(id)
          continue
        }
        const status = classifyRackHost(host)
        hosts.set(id, { host, status, checkedAt: lastChecked })
        setLedStatus(id, status, host)
      }
      clearTimeout(expiryTimer)
      expiryTimer = setTimeout(markUnavailable, maxStatusAge)
    } catch (e) {
      if (!controller.signal.aborted) markUnavailable()
    } finally {
      pending = undefined
      schedule(refreshRequested ? 0 : RACK_HOST_REFRESH_MS)
      refreshRequested = false
    }
  }

  const onVisibilityChange = () => {
    if (document.hidden) {
      clearTimeout(timer)
      if (pending) pending.abort()
    } else {
      const age = Date.now() - lastChecked
      if (age >= maxStatusAge) markUnavailable()
      schedule(Math.max(0, RACK_HOST_REFRESH_MS - age))
    }
  }

  watch(hostIds, scope => {
    const current = new Set(scope.split(','))
    for (const id of hosts.keys()) {
      if (current.has(id)) continue
      hosts.delete(id)
      statuses.delete(id)
    }
    lastChecked = 0
    if (pending) pending.abort()
    schedule(0)
  })

  const start = () => {
    if (active) return
    active = true
    document.addEventListener('visibilitychange', onVisibilityChange)
    const remaining = maxStatusAge - (Date.now() - lastChecked)
    if (remaining > 0) expiryTimer = setTimeout(markUnavailable, remaining)
    onVisibilityChange()
  }
  const stop = () => {
    active = false
    refreshRequested = false
    clearTimeout(timer)
    clearTimeout(expiryTimer)
    if (pending) pending.abort()
    document.removeEventListener('visibilitychange', onVisibilityChange)
  }
  onMounted(start)
  onActivated(start)
  onDeactivated(stop)
  onBeforeUnmount(stop)

  return { hosts, statuses }
}
