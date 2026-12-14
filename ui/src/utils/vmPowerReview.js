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

import { drVmOperationReason } from '@/utils/dr/vmOperationPolicy'
import { isFastClonePowerOperationBlocked } from '@/utils/fastClone'
import { isFtProtected } from '@/utils/ftctlOperationPolicy'
import { vmReadApi } from '@/utils/vmRead'
import { observationKey, vmObservationDetails } from '@/utils/vmObservation'

export const isVmPowerAction = api => ['startVirtualMachine', 'stopVirtualMachine', 'rebootVirtualMachine'].includes(api)

// Bind consent to a copy of the displayed targets, independent of subsequent list refreshes.
export function vmPowerTargets (rows) {
  return Object.freeze(rows.map(row => Object.freeze({
    ...row,
    observation: row?.observation && Object.freeze({ ...row.observation })
  })))
}

const owner = row => JSON.stringify([row.id, row.domainid, row.account, row.projectid])
const impact = row => JSON.stringify([row.name, row.displayname, row.state, row.hostid, row.hostcontrolstate,
  row.hypervisor, row.ftctlprotected, row.clonefastphase, row.clonefastpowerallowed, row.clonefastsourcepowerallowed,
  observationKey(row), row.observation?.decision, row.observation?.effectivemode, row.observation?.incidentref])

const blocked = { error: 'vm.obs.power.blocked' }
const changed = { error: 'vm.obs.power.changed' }
const failed = { error: 'vm.obs.power.failed' }
const options = { preserveOnFailure: true, timeout: 15000 }

function permitted (api, row) {
  const starting = api === 'startVirtualMachine'
  if (!row.id || row.removed || row.state !== (starting ? 'Stopped' : 'Running')) return false
  if (drVmOperationReason(row, api) || isFastClonePowerOperationBlocked(row, [], starting)) return false
  if (api === 'stopVirtualMachine' && isFtProtected(row)) return false
  if (api === 'rebootVirtualMachine' && row.hostcontrolstate === 'Offline') return false
  return observationKey(row) !== 'protected'
}

// A fresh read narrows the confirmation race. The server still owns authorization and locking.
export async function reviewVmPower (read, api, targets, selectedIds, getters, form, current = () => true) {
  const ids = targets.map(row => row.id)
  const reader = vmReadApi(getters.apis)
  if (!current() || !reader || !getters.apis?.[api] || !isVmPowerAction(api) || !ids.length) return blocked
  if (new Set(ids).size !== ids.length || ids.length !== selectedIds.length || !ids.every(id => id && selectedIds.includes(id))) return changed
  const project = getters.project?.id
  if (project && project !== '-1' && targets.some(row => row.projectid !== project)) return changed
  const force = form.forced === true
  if (form.forced && !force) return blocked
  const checkForce = force && api === 'stopVirtualMachine' && getters.userInfo?.roletype !== 'Admin'
  if (checkForce && getters.features?.allowuserforcestopvm !== true) return blocked
  const projects = [...new Set(targets.map(row => row.projectid || ''))]
  try {
    const grants = await Promise.all(projects.map(async projectid => {
      const context = projectid ? { projectid } : { ignoreproject: true }
      const params = { ...context, name: api }
      const result = await read('listApis', params, options)
      const grant = result?.listapisresponse?.api?.find(item => item.name === api)
      if (!current() || !grant || (force && !grant.params?.some(field => field.name === 'forced'))) return false
      if (!checkForce) return true
      const caps = await read('listCapabilities', context, options)
      return caps?.listcapabilitiesresponse?.capability?.allowuserforcestopvm === true
    }))
    if (!current()) return changed
    if (grants.some(value => !value)) return blocked
    const contexts = await Promise.all(projects.map(async projectid => {
      const scoped = targets.filter(row => (row.projectid || '') === projectid).map(row => row.id)
      const params = {
        ...(projectid ? { projectid } : { ignoreproject: true }),
        ...(scoped.length === 1 ? { id: scoped[0] } : { ids: scoped.join(','), pagesize: scoped.length, page: 1 }),
        listall: true,
        details: vmObservationDetails('all', getters)
      }
      const result = await read(reader, params, options)
      const page = result?.[reader.toLowerCase() + 'response'] || result?.listvirtualmachinesresponse
      const rows = page?.virtualmachine
      if (!Array.isArray(rows) || rows.length !== scoped.length || Number(page.count ?? rows.length) !== rows.length ||
          !rows.every(row => row?.id && scoped.includes(row.id))) return []
      return rows
    }))
    if (!current()) return changed
    const fresh = new Map(contexts.flat().map(row => [row.id, row]))
    if (fresh.size !== ids.length || !targets.every(row => fresh.has(row.id) && owner(row) === owner(fresh.get(row.id)))) return changed
    const ordered = ids.map(id => fresh.get(id))
    if (ordered.some(row => !permitted(api, row))) return { ...blocked, targets: vmPowerTargets(ordered) }
    if (ordered.some((row, i) => impact(row) !== impact(targets[i]))) return { error: 'vm.obs.power.reconfirm', targets: vmPowerTargets(ordered) }
    return {}
  } catch (error) {
    return [401, 403, 431, 432, 531].includes(error.response?.status) ? blocked : failed
  }
}
