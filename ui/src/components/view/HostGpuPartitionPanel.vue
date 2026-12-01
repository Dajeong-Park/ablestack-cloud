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

<template>
  <mold-dialog size="lg" focus-guard form-actions :visible="visible" :title="$t(titleKey)" @cancel="close">
    <a-spin :spinning="loading">
      <a-space v-if="target" direction="vertical" style="width: 100%">
        <a-descriptions :column="{ xs: 1, sm: 2 }" size="small" bordered>
          <a-descriptions-item :label="$t('label.gpucardname')">{{ target.gpucardname }}</a-descriptions-item>
          <a-descriptions-item :label="$t('label.busaddress')">{{ target.busaddress }}</a-descriptions-item>
          <a-descriptions-item v-if="operation === 'remove'" :label="$t('label.vgpu.profile')">{{ target.vgpuprofilename }}</a-descriptions-item>
          <template v-if="selectedDevice">
            <a-descriptions-item :label="$t('label.gpu.partition.driver')">{{ selectedDevice.driver || '—' }}</a-descriptions-item>
            <a-descriptions-item :label="$t('label.gpu.partition.iommu')">{{ selectedDevice.iommu_group || '—' }}</a-descriptions-item>
            <a-descriptions-item v-if="selectedDevice.sriov_total" :label="$t('label.gpu.partition.vfs')">
              {{ selectedDevice.sriov_enabled }} / {{ selectedDevice.sriov_total }}
            </a-descriptions-item>
          </template>
        </a-descriptions>
        <a-alert v-if="operation === 'remove'" type="warning" show-icon :message="$t('message.host.gpu.remove.effect')" />
        <a-alert v-else-if="operation === 'prepare'" type="info" show-icon :message="$t('message.host.gpu.prepare.effect')" />
        <a-alert v-else-if="operation !== 'boot' && readinessMessage" type="info" show-icon :message="readinessMessage" />
        <a-alert v-if="failed || (!loading && operation !== 'remove' && !selectedDevice)" type="error" show-icon :message="$t('message.gpu.registration.lookup.failed')" />
        <template v-if="operation === 'boot' && selectedDevice">
          <a-descriptions :column="1" size="small" bordered>
            <a-descriptions-item :label="$t('label.host.gpu.boot.configuration')">
              {{ $t('label.host.gpu.boot.' + bootPolicy.state) }}
            </a-descriptions-item>
            <a-descriptions-item :label="$t('label.host.gpu.boot.current')">
              {{ $t(bootConfigured ? 'label.yes' : 'label.no') }}
            </a-descriptions-item>
            <a-descriptions-item :label="$t('label.host.gpu.boot.result')">
              {{ $t('label.host.gpu.boot.' + (bootResult?.result || 'unknown')) }}
            </a-descriptions-item>
          </a-descriptions>
          <a-alert v-if="bootPolicy.state === 'conflict'" type="warning" show-icon :message="$t('message.host.gpu.boot.conflict')">
            <template v-if="bootPolicy.adoptable" #description>
              {{ $t('message.host.gpu.boot.adopt.preview', { addresses: bootPolicy.existing.join(', ') || '—' }) }}
            </template>
          </a-alert>
          <a-alert v-if="bootPolicy.error || bootResult?.error" type="error" show-icon :message="bootPolicy.error || bootResult.error" />
          <template v-if="bootPolicy.state !== 'conflict'">
            <a-checkbox v-model:checked="bootRequested" :disabled="busy || bootRequired || bootReserved">
              {{ $t('label.host.gpu.boot.restore') }}
            </a-checkbox>
            <a-alert v-if="bootRequired" type="info" show-icon :message="$t(persistentVfCounts[address] ? 'message.host.gpu.boot.required.count' : 'message.host.gpu.boot.required', { count: persistentVfCounts[address] })" />
            <a-alert v-else-if="bootReserved" type="info" show-icon :message="$t('message.host.gpu.boot.reserved')" />
            <a-alert v-else type="info" show-icon :message="$t('message.host.gpu.boot.effect')" />
          </template>
        </template>
        <template v-if="operation === 'capacity'">
          <p>{{ $t('message.host.gpu.profile.counts', { supported: profiles.length, creatable: knownCreatableProfiles, unknown: unknownProfiles }) }}</p>
          <a-table
            size="small"
            row-key="key"
            :columns="capacityColumns"
            :data-source="profiles"
            :pagination="false"
            :scroll="{ x: 410 }">
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'capacity'">{{ capacityLabel(record) }}</template>
              <template v-if="column.key === 'allocatable'">{{ registeredFree(record) }}</template>
            </template>
          </a-table>
        </template>
        <a-form v-if="operation === 'create'" layout="vertical">
          <a-form-item :label="$t('label.vgpu.profile')" html-for="mold-gpu-profile">
            <a-select id="mold-gpu-profile" v-model:value="profileKey" :options="profileOptions" :disabled="!profiles.length || busy" @change="quantity = '1'" />
          </a-form-item>
          <a-descriptions v-if="profile" :column="1" size="small">
            <a-descriptions-item :label="$t('label.host.gpu.capacity.creatable')">{{ capacityLabel(profile) }}</a-descriptions-item>
            <a-descriptions-item :label="$t('label.host.gpu.capacity.allocatable')">{{ registeredFree(profile) }}</a-descriptions-item>
          </a-descriptions>
          <a-form-item
            :label="$t('label.gpu.partition.count')"
            html-for="mold-gpu-count"
            :validate-status="quantityError ? 'error' : undefined"
            :help="quantityError || undefined">
            <a-input
              id="mold-gpu-count"
              v-model:value="quantity"
              type="number"
              inputmode="numeric"
              min="1"
              step="1"
              :max="profile?.additional_capacity ?? undefined"
              :disabled="!profile || busy" />
          </a-form-item>
          <a-checkbox v-if="profile?.mode === 'mdev'" v-model:checked="persistent" :disabled="busy">
            {{ $t('label.gpu.partition.persistent') }}
          </a-checkbox>
        </a-form>
        <a-alert v-if="busy || operationMessage" :type="operationStatus" show-icon :message="busy ? $t('message.gpu.partition.working') : operationMessage" />
      </a-space>
    </a-spin>

    <mold-dialog-actions :busy="busy">
      <a-button v-if="operation === 'capacity'" :loading="loading" @click="load">{{ $t('label.refresh') }}</a-button>
      <a-button :disabled="busy" @click="close">{{ $t(operation === 'capacity' || completed ? 'label.close' : 'label.cancel') }}</a-button>
      <a-button v-if="operation === 'prepare' && !completed" type="primary" :loading="busy" :disabled="!canPrepare || loading || failed" @click="prepare">
        {{ $t('label.gpu.partition.prepare') }}
      </a-button>
      <a-button v-if="operation === 'create' && !completed" type="primary" :loading="busy" :disabled="!canCreate || failed" @click="create">
        {{ $t('label.host.gpu.create.confirm') }}
      </a-button>
      <a-button v-if="operation === 'boot' && !completed && canApplyBoot" type="primary" :loading="busy" :disabled="loading || failed" @click="applyBoot">
        {{ $t(bootPolicy.state === 'conflict' ? 'label.host.gpu.boot.adopt' : bootRequested === bootConfigured ? 'label.host.gpu.boot.retry' : 'label.apply') }}
      </a-button>
      <a-button v-if="operation === 'remove' && !completed" danger type="primary" :loading="busy" :disabled="!canRemove || loading || failed" @click="remove">
        {{ $t('label.gpu.partition.remove') }}
      </a-button>
    </mold-dialog-actions>
  </mold-dialog>
</template>

<script>
import { v4 as uuid } from 'uuid'
import { getAPI, postAPI } from '@/api'
import MoldDialog from '@/components/view/MoldDialog'
import MoldDialogActions from '@/components/view/MoldDialogActions'

const keyFor = address => address?.toLowerCase().replace(/^([0-9a-f]{2}:[0-9a-f]{2}\.[0-7])$/, '0000:$1')

export default {
  name: 'HostGpuPartitionPanel',
  components: { MoldDialog, MoldDialogActions },
  props: { hostId: { type: String, required: true } },
  emits: ['refresh'],
  data () {
    return {
      visible: false,
      loading: false,
      failed: false,
      busy: false,
      completed: false,
      devices: [],
      inventory: [],
      managed: [],
      operation: 'capacity',
      target: null,
      profileKey: undefined,
      quantity: '1',
      persistent: true,
      bootPolicy: {},
      bootRequested: false,
      persistentVfParents: [],
      persistentVfCounts: {},
      previousRequest: null,
      operationMessage: '',
      operationStatus: 'info',
      revision: 0
    }
  },
  computed: {
    titleKey () {
      return {
        capacity: 'label.host.gpu.capacity.summary',
        boot: 'label.host.gpu.boot.action',
        prepare: 'label.gpu.partition.prepare',
        create: 'label.gpu.partition.create',
        remove: 'label.gpu.partition.remove'
      }[this.operation]
    },
    address () {
      return keyFor(this.target?.busaddress)
    },
    selectedDevice () {
      return this.devices.find(device => keyFor(device.address) === this.address)
    },
    bootConfigured () {
      return !!this.bootPolicy.targets?.includes(this.address)
    },
    bootRequired () {
      return this.persistentVfParents.includes(this.address)
    },
    bootReserved () {
      const current = this.inventory.find(record => record.id === this.target?.id)
      return !this.bootConfigured && (current?.state === 'Allocated' || !!current?.virtualmachineid)
    },
    bootResult () {
      return this.bootPolicy.boot?.devices?.[this.address]
    },
    canApplyBoot () {
      if (!this.selectedDevice?.can_enable_sriov) return false
      if (this.bootPolicy.state === 'conflict') return this.bootPolicy.adoptable
      return !!this.bootPolicy.state && !this.bootReserved
    },
    canPrepare () {
      return this.selectedDevice?.can_enable_sriov && !this.selectedDevice.sriov_enabled
    },
    canRemove () {
      const current = this.inventory.find(record => record.id === this.target?.id)
      return current?.state === 'Free' && !current.virtualmachineid &&
        this.managed.some(device => keyFor(device.identifier) === this.address)
    },
    readinessMessage () {
      const device = this.selectedDevice
      if (!device) return ''
      if (!device.driver) return this.$t('message.gpu.partition.no.driver')
      if (device.iommu_group == null) return this.$t('message.gpu.partition.no.iommu')
      if (device.sriov_total && !device.sriov_enabled) {
        return this.$t(device.can_enable_sriov ? 'message.gpu.partition.vf.required' : 'message.gpu.partition.no.initializer')
      }
      return this.profiles.some(this.canUseProfile) ? '' : this.$t('message.gpu.partition.no.profile')
    },
    profiles () {
      return (this.selectedDevice?.profile_capacities || []).map(profile => ({
        ...profile,
        key: profile.mode + ':' + profile.type
      }))
    },
    knownCreatableProfiles () {
      return this.profiles.filter(profile => this.canUseProfile(profile) && profile.additional_capacity != null).length
    },
    unknownProfiles () {
      return this.profiles.filter(profile => profile.additional_capacity == null).length
    },
    capacityColumns () {
      return [
        { title: this.$t('label.vgpu.profile'), dataIndex: 'name' },
        { title: this.$t('label.host.gpu.capacity.creatable'), key: 'capacity' },
        { title: this.$t('label.host.gpu.capacity.allocatable'), key: 'allocatable' }
      ]
    },
    profileOptions () {
      return this.profiles.map(profile => ({
        value: profile.key,
        label: [profile.name, profile.mode, this.capacityLabel(profile)].join(' · '),
        disabled: !this.canUseProfile(profile)
      }))
    },
    profile () {
      return this.profiles.find(p => p.key === this.profileKey)
    },
    count () {
      return /^\d+$/.test(this.quantity) ? Number(this.quantity) : NaN
    },
    quantityError () {
      if (!this.profile) return ''
      if (!Number.isSafeInteger(this.count) || this.count < 1) return this.$t('message.host.gpu.quantity.invalid')
      const maximum = this.profile.additional_capacity
      return maximum != null && this.count > maximum
        ? this.$t('message.host.gpu.quantity.over.limit', { count: maximum })
        : ''
    },
    canCreate () {
      return !!this.selectedDevice && this.canUseProfile(this.profile) && !this.quantityError &&
        !this.loading && !this.busy
    }
  },
  methods: {
    canUseProfile (profile) {
      return !!profile && profile.candidate_capacity > 0 && profile.additional_capacity !== 0
    },
    capacityLabel (profile) {
      if (profile.additional_capacity == null) return this.$t('label.gpu.partition.capacity.unknown')
      const label = profile.capacity_is_upper_bound ? 'label.gpu.partition.capacity.upper' : 'label.gpu.partition.capacity.exact'
      return this.$t(label, { count: profile.additional_capacity })
    },
    registeredFree (profile) {
      return this.inventory.filter(row => row.parentgpudeviceid === this.target.id &&
        row.vgpuprofilename === profile.name && row.state === 'Free' && row.managedstate === 'Managed').length
    },
    open (operation, target) {
      this.operation = operation
      this.target = target
      this.profileKey = undefined
      this.quantity = '1'
      this.bootPolicy = {}
      this.bootRequested = false
      this.completed = false
      this.failed = false
      this.operationMessage = ''
      this.operationStatus = 'info'
      this.visible = true
      this.load()
    },
    close () {
      if (!this.busy) {
        this.visible = false
        this.revision++
        this.loading = false
      }
    },
    async load () {
      const request = ++this.revision
      this.loading = true
      this.failed = false
      try {
        const [caps, inventory] = await Promise.all([
          getAPI('getHostGpuCapabilities', { hostid: this.hostId }, { preserveOnFailure: true }),
          getAPI('listGpuDevices', { hostid: this.hostId, page: 1, pagesize: 500 }, { preserveOnFailure: true })
        ])
        if (request !== this.revision) return
        const snapshot = JSON.parse(caps.gethostgpucapabilitiesresponse.hostgpucapabilities.capabilities)
        this.devices = snapshot.devices || []
        this.managed = snapshot.managed_partitions || []
        this.bootPolicy = snapshot.boot_policy || {}
        this.persistentVfParents = snapshot.persistent_vf_parents || []
        this.persistentVfCounts = snapshot.persistent_vf_counts || {}
        this.bootRequested = this.bootConfigured
        this.inventory = inventory.listgpudevicesresponse.gpudevice || []
      } catch (error) {
        if (request !== this.revision) return
        this.failed = true
        this.$notifyError(error)
      } finally {
        if (request === this.revision) this.loading = false
      }
    },
    prepare () {
      if (this.canPrepare) this.submit({ operation: 'prepare', busaddress: this.address })
    },
    create () {
      if (!this.canCreate) return
      const values = {
        operation: 'create',
        busaddress: this.address,
        type: this.profile.mode,
        profile: this.profile.type,
        devicecount: this.count,
        persistent: this.profile.mode === 'mdev' && this.persistent
      }
      const signature = JSON.stringify(values)
      if (this.previousRequest?.signature !== signature) {
        this.previousRequest = { signature, id: uuid() }
      }
      this.submit({ ...values, requestid: this.previousRequest.id })
    },
    applyBoot () {
      if (!this.canApplyBoot) return
      const values = { operation: 'boot-retry' }
      if (this.bootPolicy.state === 'conflict') {
        values.operation = 'boot-adopt'
      } else if (this.bootRequested !== this.bootConfigured) {
        values.operation = this.bootRequested ? 'boot-enable' : 'boot-disable'
        values.busaddress = this.address
      }
      this.submit(values)
    },
    remove () {
      if (this.canRemove) this.submit({ operation: 'remove', deviceid: this.target.id })
    },
    async submit (values) {
      if (this.busy || this.completed || this.loading || this.failed || !this.$store.getters.apis?.manageHostGpuPartition) return
      this.busy = true
      this.operationStatus = 'info'
      this.operationMessage = ''
      try {
        const response = await postAPI('manageHostGpuPartition', { ...values, hostid: this.hostId }, { preserveOnFailure: true })
        const id = response.managehostgpupartitionresponse?.jobid
        if (!id) throw new Error(this.$t('message.job.result.unknown'))
        const result = await this.$pollJob({ jobId: id, showLoading: false })
        if (result.jobstatus === 1) {
          this.previousRequest = null
          this.completed = true
          this.operationStatus = 'success'
          this.operationMessage = this.$t('message.gpu.partition.complete')
          this.$emit('refresh')
        } else {
          this.operationStatus = 'error'
          this.operationMessage = result.jobresult?.errortext || this.$t('message.gpu.partition.failed')
        }
        if (this.operation !== 'remove' || !this.completed) await this.load()
      } catch (error) {
        this.operationStatus = 'error'
        this.operationMessage = this.$t('message.gpu.partition.failed')
        this.$notifyError(error)
      } finally {
        this.busy = false
      }
    }
  }
}
</script>
