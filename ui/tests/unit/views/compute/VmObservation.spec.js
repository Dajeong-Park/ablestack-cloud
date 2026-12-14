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

import { mount, shallowMount, flushPromises } from '@vue/test-utils'
import { h, reactive, nextTick } from 'vue'
import ListView from '@/components/view/ListView'
import VmObservation from '@/views/compute/VmObservation'
import VmPowerImpact from '@/views/compute/VmPowerImpact'
import { observationKey, observationGroups, observationTone, vmObservationDetails } from '@/utils/vmObservation'
import { detailTabProject } from '@/utils/detailTabData'
import { postAPI } from '@/api'
import { observationRows, workerObservation } from '../../../fixtures/vmObservation'
import en from '../../../../public/locales/en.json'
import ko from '../../../../public/locales/ko_KR.json'

jest.mock('@/api', () => ({ postAPI: jest.fn() }))

const t = (key, params = []) => {
  if (!en[key] || !ko[key]) throw new Error('Missing translation: ' + key)
  return params.reduce((text, arg, i) => text.replace('{' + i + '}', arg), ko[key])
}
const date = v => 'time ' + v
const vm = observationRows[0]
const panel = (apis = {}, data = vm, role = 'User') => {
  const $store = reactive({ getters: { features: { vmobservationenabled: true, host: 'wall.invalid' }, apis: { listVirtualMachines: {}, ...apis }, userInfo: { id: 'operator', roletype: role } }, state: { user: { token: 'mock' } } })
  const $route = reactive({ params: { id: data.id }, path: '/vm/' + data.id, meta: { name: 'vm' }, query: {} })
  const global = {
    mocks: { $t: t, $toLocaleDate: date, $store, $route },
    stubs: {
      AAlert: { props: ['message', 'description'], template: '<div>{{ message }}{{ description }}<slot name="message" /><slot name="description" /></div>' },
      AButton: { template: '<button><slot /></button>' },
      CopyLabel: { props: ['label'], template: '<code>{{ label }}</code>' }
    }
  }
  return { wrapper: mount(VmObservation, { props: { resource: data }, global }), $route, $store, global }
}
const fields = (data, admin = false) => Object.fromEntries(observationGroups(data, t, date, admin).flatMap(group => group[1]))
beforeEach(() => jest.clearAllMocks())

test('ordinary and metric requests preserve details on legacy servers and add a single selector on supported servers', () => {
  for (const key of ['listVirtualMachines', 'listVirtualMachinesMetrics']) {
    const apis = { [key]: {} }
    const features = { vmobservationenabled: true }
    expect(vmObservationDetails('all,stats', { apis })).toBe('all,stats')
    expect(vmObservationDetails('all,stats', { features })).toBe('all,stats')
    expect(vmObservationDetails('all,stats', { features, apis })).toBe('all,stats,observation')
    expect(vmObservationDetails('iso,observation,volume', { features, apis })).toBe('iso,observation,volume')
  }
})

test('the observation badge links to the same VM and refresh failure invalidates a retained healthy badge', async () => {
  const record = observationRows[1]
  const column = { key: 'observation', dataIndex: 'observation' }
  const w = shallowMount(ListView, {
    props: { columns: [column], items: [record] },
    global: {
      provide: { parentFetchData: jest.fn(), parentToggleLoading: jest.fn() },
      mocks: {
        $route: { path: '/vm', meta: { name: 'vm' } },
        $router: { resolve: () => ({ matched: [{}] }) },
        $store: { getters: { apis: { listVirtualMachines: {} }, userInfo: { roletype: 'Admin' } } },
        $t: k => k,
        $showIcon: () => false
      },
      stubs: {
        'a-table': { render () { return h('div', this.$slots.bodyCell({ column, text: record.observation, record })) } },
        KeyboardTooltip: { props: ['title'], render () { return h('span', { 'data-tooltip': this.title }, this.$slots.default()) } },
        'router-link': { props: ['to'], render () { return h('a', { href: this.to.path }, this.$slots.default()) } },
        'a-badge': { props: ['text'], render () { return h('span', this.text) } }
      }
    }
  })
  expect(w.get('a').attributes('href')).toBe('/vm/' + record.id)
  expect(w.text()).toBe('vm.obs.short.healthy')
  await w.setProps({ vmReadFailed: true })
  expect(w.text()).toBe('vm.obs.short.stale')
  expect(w.get('[data-tooltip]').attributes('data-tooltip')).toBe('vm.obs.state.stale')
  w.unmount()
})

test('all 20 rows retain independent power state and translated, non-colour-only evidence', () => {
  expect(observationRows.map(row => observationKey(row))).toEqual([
    'delayed', 'healthy', 'protected', 'host', 'unknown', 'stale', 'pending', 'unavailable', 'unsupported', 'disabled',
    'detected', 'suspect', 'io', 'storage', 'guest', 'recovering', 'recovered', 'unknown', 'pending', 'na'
  ])
  for (const row of observationRows) {
    const key = observationKey(row)
    expect(t('vm.obs.short.' + key)).toBeTruthy()
    expect(t('vm.obs.state.' + key)).toBeTruthy()
    expect(['info', 'success', 'warning', 'error']).toContain(observationTone(key))
  }
  expect(vm.state).toBe('Running')
  expect(observationKey(vm, true)).toBe('stale')
  const status = partial => observationKey({ ...vm, observation: { ...workerObservation, ...partial } })
  expect(status({ decision: 'HANG_CONFIRMED', shared: 'STORAGE_DEGRADED' })).toBe('storage')
  expect(status({ decision: 'HANG_CONFIRMED', worker: 'PROTECTED', shared: 'HOST_DEGRADED' })).toBe('protected')
  expect(status({ availability: 'STALE', decision: 'HEALTHY' })).toBe('stale')
  expect(status({ decision: '__proto__' })).toBe('unknown')
})

test('evidence expansion preserves the Vue instance required by the application date plugin', () => {
  const context = {
    data: workerObservation,
    $store: { getters: { timezoneoffset: '+09:00' } },
    $t: t,
    $toLocaleDate (value) { return this.$store.getters.timezoneoffset + ' ' + value }
  }
  const groups = VmObservation.computed.groups.call(context)
  expect(Object.fromEntries(groups[0][1]).received).toBe('+09:00 ' + workerObservation.receivedat)
})

test('130 seconds of delay, 0 stopped and 13 renewals from 14 samples remain independent', async () => {
  const { wrapper } = panel({ listEvents: {}, listAnnotations: {}, addAnnotation: {}, listVirtualMachinesUsageHistory: {} })
  expect(wrapper.text()).toContain('QMP 지연 경과 130초 · 정지 누적 0초')
  expect(wrapper.text()).toContain('활동이 확인')
  expect(wrapper.text()).toContain('관측 전용')
  await wrapper.get('button').trigger('click')
  await flushPromises()
  expect(wrapper.get('button').attributes('aria-expanded')).toBe('true')
  expect(wrapper.text()).toContain('13회 / 표본 14개')
  expect(wrapper.text()).toContain('지연 쓰기 완료')
  expect(wrapper.text()).toContain('시간 초과')
  expect(wrapper.text()).toContain('OBS-A17')
  expect(wrapper.text()).toContain('Wall 링크 조회 권한 없음')
  expect(wrapper.text()).not.toContain('관리자 진단')
  for (const b of wrapper.findAll('.vm-observation-links button')) await b.trigger('click')
  expect(wrapper.emitted('tab')).toEqual([['stats'], ['events'], ['comments']])
  expect(postAPI).not.toHaveBeenCalled()
  await wrapper.setProps({ readFailed: true })
  expect(wrapper.text()).toContain('이전 판정')
  expect(wrapper.text()).not.toContain('13회 / 표본 14개')
  await wrapper.setProps({ readFailed: false, resource: { ...vm, observation: { availability: 'PENDING' } } })
  expect(wrapper.text()).not.toContain('OBS-A17')
  expect(wrapper.text()).not.toContain('130초')
})

test('missing, skipped, measured zero, no denominator, interrupted Lease and inbound-only packets stay distinct', () => {
  expect(fields(observationRows[1].observation)).toMatchObject({ qga: '미검사', qmp: '0밀리초', sent: '자료 없음' })
  expect(fields(workerObservation)).toMatchObject({ reads: '0', stopped: '0초', senddrops: '0' })
  for (const d of [{ sample_count: undefined }, { gap: true }, { sample_count: 11 }, { worker: 'UNKNOWN' }, { worker: 'UNSUPPORTED' }]) {
    expect(fields({ ...workerObservation, ...d }).renewals).toBeUndefined()
  }
  expect(fields({ ...workerObservation, net_rx_packets: 0 }).net).toContain('유입 패킷만으로')
  expect(fields({ ...workerObservation, worker: 'UNKNOWN', worker_reason: 'access_denied' }).worker).toBe('읽기 권한 없음')
  expect(fields({ ...workerObservation, worker: 'STALE', worker_reason: 'renewal_lost' }).worker).toBe('갱신 연속 중단')
  expect(fields({ ...workerObservation, worker_reason: 'not_required' }).worker).toBeUndefined()
})

test('administrator-only diagnosis uses translated codes, and never includes an unrecognised raw reason', () => {
  const data = { ...workerObservation, diag_status: 'partial', diag_missing: 'memory_psi,qemu_thread,private_token', cpu_reason: 'internal_host' }
  expect(fields(data).missing).toBeUndefined()
  const admin = fields(data, true)
  expect(admin.status).toBe('일부 누락')
  expect(admin.missing).toContain('메모리 PSI')
  expect(admin.missing).toContain('QEMU 스레드')
  expect(JSON.stringify(admin)).not.toMatch(/private_token|internal_host/)
})

test('an old Wall response cannot survive project change, VM navigation or permission loss', async () => {
  let done
  postAPI.mockReturnValueOnce(new Promise(resolve => { done = resolve }))
  const { wrapper, $store, $route } = panel({ listConfigurations: {}, listEvents: {} })
  await wrapper.get('button').trigger('click')
  expect(postAPI).toHaveBeenCalledWith('listConfigurations', expect.anything(), expect.anything())
  $store.getters.project = { id: 'other' }
  await nextTick()
  done({ listconfigurationsresponse: { configuration: [{ name: 'monitoring.wall.portal.vm.uri', value: '/vm' }] } })
  await flushPromises()
  expect(wrapper.find('a').exists()).toBe(false)
  expect(wrapper.get('button').attributes('aria-expanded')).toBe('false')
  $route.params.id = 'new'
  await nextTick()
  expect(wrapper.text()).toBe('')
  $route.params.id = vm.id
  $store.getters.apis = {}
  await nextTick()
  expect(wrapper.text()).toBe('')
})

test('Wall authorization, unavailable configuration, failure and verified UUID link are separate', async () => {
  for (const [result, expected] of [
    [() => Promise.reject(Object.assign(new Error('denied'), { response: { status: 403 } })), '조회 권한 없음'],
    [() => Promise.reject(Object.assign(new Error('failed'), { response: { status: 503 } })), '조회 실패'],
    [() => Promise.resolve({}), '링크 미설정'],
    [() => Promise.resolve({ listconfigurationsresponse: { configuration: [{ name: 'monitoring.wall.portal.vm.uri', value: '/vm' }] } }), 'var-vm_uuid=' + vm.id]
  ]) {
    postAPI.mockImplementationOnce(result)
    const { wrapper } = panel({ listConfigurations: {} })
    await wrapper.get('button').trigger('click')
    await flushPromises()
    expect(wrapper.find('a').exists() ? wrapper.get('a').attributes('href') : wrapper.text()).toContain(expected)
    expect(wrapper.findAll('.vm-observation-links button')).toHaveLength(0)
  }
})

test('handoff keeps the VM project, and stop warning gives no automatic power controls', () => {
  expect(detailTabProject({ resourceType: 'VirtualMachine', resource: { projectid: 'scope' } })).toEqual({ projectid: 'scope' })
  expect(detailTabProject({ resourceType: 'UserVm', $route: { meta: { name: 'vm' } }, resource: { projectid: 'scope' } })).toEqual({ projectid: 'scope' })
  const { global } = panel()
  const w = mount(VmPowerImpact, { props: { api: 'stopVirtualMachine', targets: observationRows }, global })
  expect(w.findAll('li')).toHaveLength(20)
  expect(w.text()).toContain('일반 정지도 시간 초과')
  expect(w.text()).toContain('실제 종료 여부가 다를 수')
  expect(w.text()).toContain(vm.id)
  expect(w.text()).toContain(workerObservation.observedat)
  expect(w.findAll('button')).toHaveLength(0)
  expect(postAPI).not.toHaveBeenCalled()
})
