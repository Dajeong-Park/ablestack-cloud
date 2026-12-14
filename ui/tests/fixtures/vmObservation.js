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

export const workerObservation = {
  availability: 'AVAILABLE',
  observedat: '2026-12-14T03:24:47Z',
  receivedat: '2026-12-14T03:24:49Z',
  lasthealthyat: '2026-12-14T03:22:37Z',
  agesec: 2,
  decision: 'QMP_DEGRADED',
  reason: 'guest_activity',
  effectivemode: 'observe',
  incidentref: 'OBS-A17',
  qmp_rc: 143,
  qmp_ms: 5000,
  failures: 14,
  qmp_age: 130,
  stopped_age: 0,
  window: 300,
  confirmations: 0,
  qga: 'ALIVE',
  cpu: 'PROGRESS',
  net_state: 'PROGRESS',
  disk_state: 'PROGRESS',
  worker: 'PROGRESS',
  worker_ready: 'True',
  worker_age_ms: 1200,
  sample_count: 14,
  lease_renewals: 13,
  net_rx_packets: 115426,
  net_tx_packets: 104360,
  net_tx_dropped: 2474,
  net_rx_dropped: 0,
  disk_read_ops: 0,
  disk_write_ops: 687,
  disk_inflight: 0,
  disk_aux: 1,
  disk_reason: 'buffered_write',
  shared: 'OK'
}

const variations = [
  workerObservation,
  { availability: 'AVAILABLE', decision: 'HEALTHY', qga: 'SKIPPED', qmp_ms: 0, qmp_rc: 0 },
  { availability: 'AVAILABLE', decision: 'PROTECTED' },
  { availability: 'AVAILABLE', decision: 'HOST_DEGRADED' },
  { availability: 'AVAILABLE', decision: 'UNKNOWN' },
  { ...workerObservation, availability: 'STALE' },
  { availability: 'PENDING' },
  { availability: 'UNAVAILABLE' },
  { availability: 'UNSUPPORTED' },
  { availability: 'DISABLED' },
  { availability: 'AVAILABLE', decision: 'HANG_CONFIRMED' },
  { availability: 'AVAILABLE', decision: 'SUSPECT' },
  { availability: 'AVAILABLE', decision: 'IO_STALLED' },
  { availability: 'AVAILABLE', decision: 'STORAGE_DEGRADED' },
  { availability: 'AVAILABLE', decision: 'GUEST_UNRESPONSIVE' },
  { availability: 'AVAILABLE', decision: 'RECOVERING' },
  { availability: 'AVAILABLE', decision: 'RECOVERED' },
  { availability: 'AVAILABLE', decision: 'UNKNOWN', worker: 'UNKNOWN', worker_reason: 'access_denied' },
  null,
  { availability: 'NOT_APPLICABLE' }
]

export const observationRows = variations.map((observation, index) => ({
  id: '00000000-0000-4000-8000-' + String(index + 1).padStart(12, '0'),
  name: 'sample-' + index,
  displayname: index === 0 ? '예시 워커 A' : (index === 1 ? '가상머신'.repeat(25) : 'Sample worker ' + index),
  hypervisor: 'KVM',
  state: index === 19 ? 'Stopped' : 'Running',
  observation
}))
