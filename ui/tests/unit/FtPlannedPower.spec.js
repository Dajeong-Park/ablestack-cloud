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

import Power from '@/views/compute/FtPlannedPower.vue'
import { postAPI } from '@/api'

jest.mock('@/api', () => ({ postAPI: jest.fn(), getAPI: jest.fn() }))
jest.mock('@/components/view/MoldDialogActions', () => ({}))

function setup (phase) {
  const model = {
    ...Power.data(),
    resource: { id: 'original', name: 'server' },
    pair: {
      primaryvirtualmachineuuid: 'original',
      protectionrole: 'primary',
      activeside: 'primary',
      mode: 'ft',
      adminstate: 'active',
      transportstate: 'mirroring',
      powergeneration: 'old-generation',
      powerphase: phase
    },
    $store: { getters: { apis: {} } }
  }
  for (const [key, getter] of Object.entries(Power.computed)) {
    Object.defineProperty(model, key, { get: getter.bind(model) })
  }
  return model
}

test('normal shutdown never requests force, including when retrying', () => {
  for (const phase of [undefined, 'shutdown', 'preparing']) {
    expect(setup(phase).choices).not.toContain('force')
  }
})

test('forced stop needs acknowledgement after timeout and carries the expected generation', async () => {
  const model = setup('timeout')
  expect(model.choices).toContain('force')
  model.choice = 'force'
  await Power.methods.submit.call(model)
  expect(postAPI).not.toHaveBeenCalled()
  model.ack = true
  postAPI.mockImplementationOnce(async () => {
    model.epoch++
    return { jobid: 'job' }
  })
  await Power.methods.submit.call(model)
  expect(postAPI).toHaveBeenCalledWith('plannedStopFtctlProtection', {
    virtualmachineid: 'original', poweroperation: 'force', confirmedloss: true, powergeneration: 'old-generation'
  })
})

test('replica cannot initiate a stop and an unrelated VM has no role', () => {
  const model = setup('timeout')
  model.choice = 'force'
  model.ack = true
  model.resource.id = 'other'
  expect(model.role).toBe('')
  model.pair.protectionrole = 'standby'
  model.pair.secondaryvirtualmachineuuid = 'other'
  expect(model.role).toBe('replica')
  expect(model.valid).toBe(false)
})

test('a stopped primary never offers shutdown or force, even with an expired shutdown request', () => {
  for (const phase of [undefined, 'timeout', 'shutdown', 'stopped']) {
    const model = setup(phase)
    model.pair.primaryvirtualmachinestate = 'Stopped'
    expect(model.choices).toEqual([])
    expect(model.verifying).toBe(['timeout', 'shutdown'].includes(phase))
    expect(model.starting).toBe(phase === 'stopped')
    if (!phase) expect(model.available).toBe(false)
  }
})

test.each(['pending', 'stalled', 'unknown', 'review', 'mismatch', 'confirming', 'paused'])('does not resubmit protection while %s', async state => {
  const model = setup('reprotecting')
  model.pair.mirrorstate = state
  model.choice = 'retry'
  postAPI.mockClear()
  expect(model.available).toBe(false)
  await Power.methods.submit.call(model)
  expect(postAPI).not.toHaveBeenCalled()
})
