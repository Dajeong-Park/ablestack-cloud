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

import VmOperationVolumes from '@/views/compute/VmOperationVolumes.vue'

test('shows clone and migration volumes in device order without changing the API result', () => {
  const volumes = [
    { id: 'archive', type: 'DATADISK' },
    { id: 'backup', type: 'DATADISK', deviceid: '10' },
    { id: 'boot', type: 'ROOT' },
    { id: 'data', type: 'DATADISK', deviceid: 2 }
  ]
  const ordered = VmOperationVolumes.computed.orderedVolumes.call({ volumes })
  expect(ordered.map(volume => volume.id)).toEqual(['boot', 'data', 'backup', 'archive'])
  expect(volumes[0].id).toBe('archive')
})

test.each([
  [{}, 'label.vm.storage.operation.keep'],
  [{ unresolvedTarget: 'label.auto.assign' }, 'label.auto.assign'],
  [{ pool: { id: 'current', name: 'Current' } }, 'label.vm.storage.operation.keep'],
  [{ pool: { id: 'other', name: 'Destination' } }, 'Destination'],
  [{ mappings: [{ volume: 'boot', pool: 'mapped', poolName: 'Mapped' }] }, 'Mapped'],
  [{ mappings: [{ volume: 'another', pool: 'other' }], unresolvedTarget: 'label.auto.assign' }, 'label.auto.assign']
])('matches volume destinations to the intended action', (input, expected) => {
  const context = {
    $t: key => key,
    pool: null,
    mappings: [],
    unresolvedTarget: 'label.vm.storage.operation.keep',
    ...input
  }
  expect(VmOperationVolumes.methods.destination.call(context, { id: 'boot', storageid: 'current' })).toBe(expected)
})
