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

import { flushPromises, shallowMount } from '@vue/test-utils'
import { axios } from '@/utils/request'
import WallAlertSolutionTab from '@/views/infra/WallAlertSolutionTab.vue'

jest.mock('@/utils/request', () => ({ axios: jest.fn() }))
jest.mock('@/vue-app', () => ({ vueProps: { $localStorage: { get: () => 'test-session' } } }))

const rule = { uid: 'rule-uid', summary: '기존 요약', description: '기존 해결방안' }

function mountTab () {
  return shallowMount(WallAlertSolutionTab, {
    props: { resource: rule },
    global: {
      mocks: { $t: key => key },
      stubs: {
        'a-spin': { template: '<div><slot /></div>' },
        'a-button': { template: '<button><slot /></button>' },
        'a-form': { template: '<form><slot /></form>' },
        'a-form-item': { template: '<div><slot /></div>' },
        'a-popconfirm': { emits: ['confirm'], template: '<div @click="$emit(\'confirm\')"><slot /></div>' }
      }
    }
  })
}

beforeEach(() => {
  axios.mockReset()
  axios.mockResolvedValue({})
})

test('saving an edited solution sends the full Markdown and an empty summary in the POST body', async () => {
  const wrapper = mountTab()
  await flushPromises()
  await wrapper.get('button').trigger('click')
  const [summaryInput, descriptionInput] = wrapper.findAll('textarea')
  const description = '## 해결방안\n\n- 점검할 값: A+B & C=1\n'.repeat(350)
  await summaryInput.setValue('')
  await descriptionInput.setValue(description)
  await wrapper.findAll('button')[1].trigger('click')
  await flushPromises()

  expect(axios).toHaveBeenCalledTimes(2)
  const [, [saveRequest]] = axios.mock.calls
  expect(saveRequest.method).toBe('POST')
  expect(saveRequest.params).toBeUndefined()
  const body = new URLSearchParams(saveRequest.data.toString())
  expect(Object.fromEntries(body)).toEqual({
    command: 'updateWallAlertRuleAnnotations',
    uid: rule.uid,
    summary: '',
    description,
    response: 'json',
    sessionkey: 'test-session'
  })
  expect(wrapper.vm.editing).toBe(false)
  expect(wrapper.emitted('refresh-data')).toHaveLength(1)
  wrapper.unmount()
})

test('confirming an unchanged solution exits editing without a write request', async () => {
  const wrapper = mountTab()
  await flushPromises()
  await wrapper.get('button').trigger('click')
  await wrapper.findAll('button')[1].trigger('click')
  await flushPromises()

  expect(axios).toHaveBeenCalledTimes(1)
  expect(axios.mock.calls[0][0]).toMatchObject({
    method: 'GET',
    params: { command: 'listWallAlertRules', uid: rule.uid }
  })
  expect(wrapper.vm.editing).toBe(false)
  expect(wrapper.emitted('refresh-data')).toBeUndefined()
  wrapper.unmount()
})
