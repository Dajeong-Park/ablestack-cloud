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
import DrPlanVmTab from '@/views/compute/dr/DrPlanVmTab.vue'

const translations = {
  'message.dr.vm.view.load.failed': 'Local view failed',
  'message.dr.vm.view.stale': 'Last confirmed view',
  'message.dr.vm.remote.scope': 'The plan is managed remotely',
  'label.dr.vm.role.recovery.target': 'Recovery target',
  'label.dr.direction.kvm.to.kvm': 'ABLESTACK to ABLESTACK',
  'label.dr.vm.restricted.vm.operations': 'Restricted virtual machine actions',
  'label.dr.vm.restricted.volume.operations': 'Restricted volume actions',
  'message.dr.vm.operation.protected.standby': 'The plan protects this standby VM',
  'message.dr.volume.operation.protected.replica.volume': 'The plan protects this replica volume'
}

const createWrapper = (view, loadError = false) => shallowMount(DrPlanVmTab, {
  props: { view, loadError },
  global: {
    mocks: {
      $store: { getters: { apis: { listDrPlans: {} } } },
      $t: key => translations[key] || key
    },
    stubs: {
      ResourceTableToolbar: {
        template: '<div><slot /><button @click="$emit(\'refresh\')">Refresh</button></div>'
      },
      'a-alert': { props: ['message'], template: '<div>{{ message }}</div>' },
      'a-collapse': { template: '<div><slot /></div>' },
      'a-collapse-panel': { props: ['header'], template: '<details><summary>{{ header }}</summary><slot /></details>' },
      'router-link': { template: '<a><slot /></a>' },
      DrRpoKpi: true,
      DrStatusPill: true,
      ArrowRightOutlined: true,
      BranchesOutlined: true
    }
  }
})

test('keeps the DR relationship card, topology and refresh action', async () => {
  const wrapper = createWrapper({
    configured: true,
    association: [{
      planid: 'plan-uuid',
      planname: 'Recovery plan',
      relationshiprole: 'RECOVERY_TARGET',
      authorityrole: 'STANDBY',
      sourcevmname: 'original',
      targetvmname: 'replica',
      protectionstate: 'READY',
      direction: 'KVM_TO_KVM'
    }]
  })
  const card = wrapper.get('.cross-dr-vm-association')
  expect(card.get('.cross-dr-vm-topology').text()).toContain('original')
  expect(card.text()).toContain('replica')
  expect(card.text()).toContain('Recovery target')
  expect(card.text()).toContain('ABLESTACK to ABLESTACK')
  await wrapper.get('button').trigger('click')
  expect(wrapper.emitted('refresh')).toHaveLength(1)
  expect(wrapper.find('.cross-dr-vm-restrictions').exists()).toBe(false)
})

test('groups VM and volume restrictions by the API reason', () => {
  const wrapper = createWrapper({
    configured: true,
    association: [{ planid: 'plan-uuid', relationshiprole: 'RECOVERY_TARGET' }],
    vmoperationrestrictions: { start: 'PROTECTED_STANDBY', stop: 'PROTECTED_STANDBY', reboot: '' },
    volumeoperationrestrictions: { attach: 'PROTECTED_REPLICA_VOLUME', vm_snapshot_export: 'PROTECTED_REPLICA_VOLUME', plan: 'plan-uuid' }
  })
  const sections = wrapper.findAll('.cross-dr-vm-restrictions details')
  expect(sections).toHaveLength(2)
  expect(sections[0].get('summary').text()).toBe('Restricted virtual machine actions')
  expect(sections[0].get('dt').text()).toBe('label.action.start.instance · label.action.stop.instance')
  expect(sections[0].get('dd').text()).toBe('The plan protects this standby VM')
  expect(sections[1].get('summary').text()).toBe('Restricted volume actions')
  expect(sections[1].get('dt').text()).toBe('label.action.attach.disk · label.action.create.snapshot.from.vmsnapshot')
  expect(sections[1].get('dd').text()).toBe('The plan protects this replica volume')
  expect(sections[1].text()).not.toContain('plan-uuid')
})

test('shows the last confirmed card after a refresh failure', () => {
  const wrapper = createWrapper({
    configured: true,
    association: [{ planid: 'p', sourcevmname: 'original' }]
  }, true)
  expect(wrapper.text()).toContain('Last confirmed view')
  expect(wrapper.text()).toContain('original')
  expect(wrapper.find('.cross-dr-vm-plan-link').element.tagName).toBe('SPAN')
})

test('retains the remote relationship card without a local plan link', () => {
  const wrapper = createWrapper({ configured: true, association: [{ planid: 'foreign', localplan: false }] })
  expect(wrapper.text()).toContain('The plan is managed remotely')
  expect(wrapper.find('.cross-dr-vm-plan-link').element.tagName).toBe('SPAN')
})
