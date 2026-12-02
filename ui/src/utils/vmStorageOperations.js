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

import { getAPI } from '@/api'

export const VM_STORAGE_OPERATIONS_API = 'listVmStorageOperations'
export const VM_STORAGE_CANCEL_API = 'cancelVmStorageOperation'

export const terminalOperationPhase = phase => ['SUCCEEDED', 'FAILED', 'PARTIAL', 'CANCELLED'].includes(phase)

export const storageOperationPhaseLabel = phase => 'label.vm.operation.phase.' + String(phase || '').toLowerCase()

export function cloneTargetPhaseLabel (phase, translate) {
  if (phase === 'CAPTURING_SOURCE' || phase === 'COPYING') {
    return translate('label.clone.batch.phase.' + phase.toLowerCase())
  }
  return phase
}

export function storageOperationLabel (operation, translate) {
  const phase = translate(storageOperationPhaseLabel(operation.phase))
  return Number.isFinite(operation.progress) ? phase + ' · ' + operation.progress + '%' : phase
}

export async function listVmStorageOperations ({ eventIds = [], alertIds = [], active = false, projectId } = {}) {
  if (!eventIds.length && !alertIds.length && !active) return []
  const parameters = { listall: true }
  if (eventIds.length) parameters.eventids = eventIds.join(',')
  if (alertIds.length) parameters.alertids = alertIds.join(',')
  if (active) parameters.active = true
  if (projectId && projectId !== '0') parameters.projectid = projectId
  if (projectId === '0') parameters.ignoreproject = true
  const response = await getAPI(VM_STORAGE_OPERATIONS_API, parameters, { preserveOnFailure: true })
  return response?.listvmstorageoperationsresponse?.vmstorageoperation || []
}

export function wireEventOperations (events, operations, includeActive = false) {
  const rows = new Map(events.map(event => [event.id, { ...event }]))
  for (const operation of operations) {
    const id = operation.event?.id
    if (!id) continue
    const row = rows.get(id)
    if (!row && (!includeActive || terminalOperationPhase(operation.phase) || operation.event.archived)) continue
    if (!row || !row.vmStorageOperation || new Date(operation.updated) > new Date(row.vmStorageOperation.updated)) {
      rows.set(id, { ...(row || operation.event), vmStorageOperation: operation })
    }
  }
  return [...rows.values()]
}
