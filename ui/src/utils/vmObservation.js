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

import { vmReadApi } from '@/utils/vmRead'

// Never send an unknown detail selector to older management servers.
export function supportsVmObservation (getters) {
  return getters?.features?.vmobservationenabled === true && !!vmReadApi(getters.apis)
}

export function vmObservationDetails (details, getters) {
  if (!supportsVmObservation(getters)) return details
  const fields = (details || '').split(',').filter(Boolean)
  return [...new Set([...fields, 'observation'])].join(',')
}

const availability = {
  STALE: 'stale',
  UNAVAILABLE: 'unavailable',
  PENDING: 'pending',
  DISABLED: 'disabled',
  NOT_APPLICABLE: 'na',
  UNSUPPORTED: 'unsupported'
}
const decisions = {
  HEALTHY: 'healthy',
  QMP_DEGRADED: 'delayed',
  GUEST_UNRESPONSIVE: 'guest',
  PROTECTED: 'protected',
  HOST_DEGRADED: 'host',
  STORAGE_DEGRADED: 'storage',
  IO_STALLED: 'io',
  SUSPECT: 'suspect',
  HANG_CONFIRMED: 'detected',
  RECOVERING: 'recovering',
  RECOVERED: 'recovered'
}

function decisionKey (data) {
  if (data.decision === 'PROTECTED' || data.worker === 'PROTECTED') return 'protected'
  if (['HOST_DEGRADED', 'STORAGE_DEGRADED', 'IO_STALLED'].includes(data.shared)) return decisions[data.shared]
  return Object.prototype.hasOwnProperty.call(decisions, data.decision) ? decisions[data.decision] : 'unknown'
}

export function observationKey (vm, readFailed = false) {
  if (vm?.hypervisor && vm.hypervisor !== 'KVM') return 'unsupported'
  if (['Stopped', 'Destroyed', 'Expunging', 'Expunged'].includes(vm?.state)) return 'na'
  const data = vm?.observation
  if (readFailed) return 'stale'
  if (!data) return 'pending'
  if (data.availability === 'AVAILABLE') return decisionKey(data)
  return Object.prototype.hasOwnProperty.call(availability, data.availability) ? availability[data.availability] : 'unknown'
}

export function observationTone (key) {
  if (['healthy', 'recovered'].includes(key)) return 'success'
  if (['detected', 'unavailable'].includes(key)) return 'error'
  if (['pending', 'protected', 'disabled', 'unsupported', 'na', 'recovering'].includes(key)) return 'info'
  return 'warning'
}

const signalLabels = new Set(['OK', 'ALIVE', 'ABSENT', 'SKIPPED', 'DENIED', 'ERROR', 'TIMEOUT', 'UNKNOWN',
  'PROGRESS', 'NO_PROGRESS', 'UNSUPPORTED', 'STALE', 'PROTECTED', 'IDLE', 'STOPPED', 'STALLED',
  'HOST_DEGRADED', 'STORAGE_DEGRADED', 'IO_STALLED', 'NOT_CONFIGURED', 'UNAVAILABLE', 'BASELINE',
  'PARTIAL', 'INVALID_SAMPLE', 'COLLECTOR_FAILED'])
const diagnosticKeys = new Set(['vmstat_partial', 'vmstat', 'memory_psi', 'wchan', 'thread_budget', 'qemu_thread',
  'host_thread', 'thread_directory', 'history', 'tap', 'disk', 'qmp', 'sample_gap'])
const reasons = new Set(['guest_rx', 'partial_rx', 'partial_io', 'inconclusive', 'no_device', 'renewed',
  'vcpu_executed', 'pool_stalls', 'ceph_health', 'multiple_qmp', 'pending_without_completion', 'storage_unverified',
  'ceph_unverified', 'no_common_delay', 'unchanged', 'completed_io', 'sample_failed', 'sleeping', 'all_stopped', 'shared',
  'baseline', 'sample_gap', 'mapping_changed', 'generation_changed', 'thread_change',
  'counter_reset', 'access_denied', 'api_unavailable', 'api_timeout', 'network_unavailable', 'not_found',
  'identity_changed', 'provider_stale', 'awaiting_renewal', 'lease_changed', 'ready_unknown', 'renewal_lost',
  'maintenance', 'drain', 'not_configured', 'invalid_response', 'out_of_order', 'bad_clock', 'renewal_rollback',
  'observation_invalid', 'duplicate', 'ready_changed', 'blocked_or_traced', 'mapping_or_read_error'])

export const observationNumber = value => Number.isSafeInteger(value) && value >= 0

export function observationGroups (data, t, date, admin) {
  const missing = t('vm.obs.missing')
  const number = n => observationNumber(n) ? n.toLocaleString() : missing
  const seconds = n => observationNumber(n) ? t('vm.obs.seconds', [number(n)]) : missing
  const millis = n => observationNumber(n) ? t('vm.obs.ms', [number(n)]) : missing
  const time = value => value && Number.isFinite(Date.parse(value)) ? date(value) : missing
  const signal = (value, reason) => {
    if (reasons.has(reason)) return t('vm.obs.reason.' + reason)
    return signalLabels.has(value) ? t('vm.obs.signal.' + value) : missing
  }
  const qmp = [124, 137, 143].includes(data.qmp_rc) ? t('vm.obs.signal.TIMEOUT')
    : data.qmp_rc === 0 ? millis(data.qmp_ms) : observationNumber(data.qmp_rc) ? t('vm.obs.signal.ERROR') : missing
  const groups = [
    ['time', [
      ['received', time(data.receivedat)], ['lasthealthy', time(data.lasthealthyat)],
      ['age', seconds(data.agesec)], ['interval', millis(data.sample_ms)]
    ]],
    ['control', [
      ['qmp', qmp], ['failures', number(data.failures)], ['qmpage', seconds(data.qmp_age)],
      ['stopped', seconds(data.stopped_age)], ['window', seconds(data.window)], ['checks', number(data.confirmations)]
    ]],
    ['activity', [
      ['cpu', signal(data.cpu, data.cpu_reason)], ['vcpu', number(data.vcpu_ran)],
      ['net', data.net_tx_packets > 0 && data.net_rx_packets === 0 ? t('vm.obs.inbound') : signal(data.net_state, data.net_reason)],
      ['sent', number(data.net_rx_packets)], ['receivedpackets', number(data.net_tx_packets)],
      ['senddrops', number(data.net_rx_dropped)], ['receivedrops', number(data.net_tx_dropped)],
      ['disk', data.disk_reason === 'buffered_write' || Number(data.disk_aux) === 1 ? t('vm.obs.buffered') : signal(data.disk_state, data.disk_reason)],
      ['reads', number(data.disk_read_ops)], ['writes', number(data.disk_write_ops)], ['inflight', number(data.disk_inflight)],
      ['diskwait', millis(data.disk_await_ms)]
    ]]
  ]
  const guest = [['qga', signal(data.qga)]]
  if (data.worker && data.worker !== 'UNSUPPORTED' && data.worker_reason !== 'not_required') {
    guest.push(['worker', signal(data.worker, data.worker_reason)])
    const ready = String(data.worker_ready).toLowerCase()
    guest.push(['ready', ['true', 'false', 'unknown'].includes(ready) ? t('vm.obs.ready.' + ready) : missing])
    guest.push(['workerage', millis(data.worker_age_ms)])
    if (!data.gap && data.availability === 'AVAILABLE' && ['PROGRESS', 'STALE'].includes(data.worker) &&
        observationNumber(data.lease_renewals) && observationNumber(data.sample_count) &&
        data.sample_count > 0 && data.lease_renewals <= data.sample_count) {
      guest.push(['renewals', t('vm.obs.ratio', [number(data.lease_renewals), number(data.sample_count)])])
    }
  }
  groups.push(['guest', guest])
  groups.push(['protection', [
    ['shared', signal(data.shared, admin && data.shared_reason)],
    ['mode', ['observe', 'manual', 'auto'].includes(data.effectivemode) ? t('vm.obs.mode.' + data.effectivemode) : missing]
  ]])
  if (admin) {
    const details = String(data.diag_missing || '').split(',').filter(key => diagnosticKeys.has(key))
      .map(key => t('vm.obs.diagnostics.' + key))
    groups.push(['diagnostics', [
      ['status', signal(String(data.diag_status || '').toUpperCase())],
      ['missing', details.length ? details.join(', ') : t(data.diag_status === 'ok' ? 'vm.obs.diagnostics.available' : 'vm.obs.diagnostics.unavailable')]
    ]])
  }
  return groups
}
