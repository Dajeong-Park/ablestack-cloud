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

import { shallowMount } from '@vue/test-utils'
import { nextTick } from 'vue'
import { listDrRuns } from '@/api/dr'
import DrRunsTab from '@/views/infra/dr/DrRunsTab.vue'

jest.mock('@/api/dr', () => ({ listDrRuns: jest.fn() }))

const run = state => ({ items: [{ id: 'run', state }] })

async function settle () {
  for (let i = 0; i < 8; i++) await Promise.resolve()
  await nextTick()
}

describe('DR operation history refresh', () => {
  let wrapper
  let visibility

  beforeEach(() => {
    jest.useFakeTimers()
    visibility = jest.spyOn(document, 'hidden', 'get').mockReturnValue(false)
    listDrRuns.mockReset()
  })

  afterEach(() => {
    if (wrapper) {
      wrapper.unmount()
    }
    visibility.mockRestore()
    jest.useRealTimers()
  })

  function mountHistory () {
    wrapper = shallowMount(DrRunsTab, {
      props: { planId: 'plan' },
      global: {
        mocks: {
          $route: { fullPath: '/drplan/plan?tab=history' },
          $store: { getters: { apis: { listDrRuns: {} } } },
          $t: key => key
        },
        stubs: {
          'a-spin': { template: '<div><slot /></div>' },
          'a-button': true,
          'a-table': true,
          'router-link': true,
          ReloadOutlined: true
        }
      }
    })
    wrapper.element.getClientRects = () => [1]
  }

  it.each(['SUCCEEDED', 'FAILED', 'CANCELED'])('polls PREPARING through %s and stops requesting terminal history', async terminal => {
    listDrRuns.mockResolvedValueOnce(run('PREPARING')).mockResolvedValue(run(terminal))
    mountHistory()
    await settle()
    expect(wrapper.vm.runs[0].state).toBe('PREPARING')

    jest.advanceTimersByTime(5000)
    await settle()
    expect(wrapper.vm.runs[0].state).toBe(terminal)
    const calls = listDrRuns.mock.calls.length

    jest.advanceTimersByTime(15000)
    await settle()
    expect(listDrRuns).toHaveBeenCalledTimes(calls)
  })

  it('refreshes the same plan and ignores a response started before the parent update', async () => {
    let resolveOld
    listDrRuns.mockImplementationOnce(() => new Promise(resolve => { resolveOld = resolve }))
      .mockResolvedValueOnce(run('PREPARING'))
    mountHistory()

    await wrapper.setProps({ refreshKey: 1 })
    await settle()
    expect(wrapper.vm.runs[0].state).toBe('PREPARING')

    resolveOld(run('SUCCEEDED'))
    await settle()
    expect(wrapper.vm.runs[0].state).toBe('PREPARING')
  })
})
