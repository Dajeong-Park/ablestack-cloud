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
  <a-button @click="open">{{ $t('label.gpu.partition.manage') }}</a-button>
  <mold-dialog :visible="visible" :title="$t('label.gpu.partition.manage')" @cancel="close">
    <a-spin :spinning="loading">
      <a-space direction="vertical" style="width: 100%">
        <label for="mold-gpu-parent">{{ $t('label.gpu.partition.physical') }}</label>
        <a-select id="mold-gpu-parent" v-model:value="address" :aria-label="$t('label.gpu.partition.physical')" :options="deviceOptions" style="width: 100%" @change="selectParent" />
        <template v-if="selectedDevice">
          <a-descriptions size="small" :column="1">
            <a-descriptions-item :label="$t('label.gpu.partition.driver')">
              {{ selectedDevice.driver || $t('label.none') }}
            </a-descriptions-item>
            <a-descriptions-item :label="$t('label.gpu.partition.iommu')">
              {{ selectedDevice.iommu_group || $t('label.none') }}
            </a-descriptions-item>
            <a-descriptions-item v-if="selectedDevice.sriov_total" :label="$t('label.gpu.partition.vfs')">
              {{ selectedDevice.sriov_enabled }} / {{ selectedDevice.sriov_total }}
            </a-descriptions-item>
          </a-descriptions>
          <a-alert v-if="readinessMessage" type="info" show-icon :message="readinessMessage" />
          <a-button size="small" :disabled="busy || loading" @click="load">{{ $t('label.refresh') }}</a-button>
          <a-button v-if="canPrepare" :disabled="busy || loading" :loading="busy" @click="prepare">
            {{ $t('label.gpu.partition.prepare') }}
          </a-button>
        </template>
        <div v-if="selectedDevice">
          {{ $t('message.gpu.partition.profile.counts', { supported: profiles.length, creatable: creatableProfiles }) }}
        </div>
        <label for="mold-gpu-profile">{{ $t('label.vgpu.profile') }}</label>
        <a-select id="mold-gpu-profile" v-model:value="profileKey" :aria-label="$t('label.vgpu.profile')" :options="profileOptions" :disabled="!profiles.length" style="width: 100%" />
        <div v-if="profile">
          {{ $t('message.gpu.partition.registered.free', { count: registeredFree }) }}
        </div>
        <label for="mold-gpu-count">{{ $t('label.gpu.partition.count') }}</label>
        <a-input-number id="mold-gpu-count" v-model:value="count" :min="1" :max="profile?.additional_capacity ?? undefined" :precision="0" style="width: 100%" />
        <a-checkbox v-if="profile?.mode === 'mdev'" v-model:checked="persistent">
          {{ $t('label.gpu.partition.persistent') }}
        </a-checkbox>
        <a-button type="primary" :disabled="!canCreate" :loading="busy" @click="create">
          {{ $t('label.gpu.partition.create') }}
        </a-button>
        <a-divider />
        <label for="mold-gpu-owned">{{ $t('label.gpu.partition.owned') }}</label>
        <a-select id="mold-gpu-owned" v-model:value="deviceId" :aria-label="$t('label.gpu.partition.owned')" :options="managedOptions" style="width: 100%" />
        <a-button danger :disabled="!deviceId || loading || busy" :loading="busy" @click="remove">
          {{ $t('label.gpu.partition.remove') }}
        </a-button>
        <a-alert
          v-if="busy || operationMessage"
          :type="operationStatus"
          show-icon
          :message="busy ? $t('message.gpu.partition.working') : operationMessage" />
      </a-space>
    </a-spin>
    <template #footer>
      <a-button :disabled="busy" @click="close">{{ $t('label.close') }}</a-button>
    </template>
  </mold-dialog>
</template>

<script>
import { v4 as uuid } from 'uuid'
import { getAPI, postAPI } from '@/api'
import MoldDialog from '@/components/view/MoldDialog'

export default {
  components: { MoldDialog },
  props: {
    hostId: { type: String, required: true }
  },
  emits: ['refresh'],
  data () {
    return {
      visible: false,
      loading: false,
      busy: false,
      devices: [],
      inventory: [],
      managedOptions: [],
      address: undefined,
      profileKey: undefined,
      deviceId: undefined,
      count: 1,
      persistent: true,
      previousRequest: null,
      operationMessage: '',
      operationStatus: 'info'
    }
  },
  computed: {
    deviceOptions () {
      return this.devices.map(device => ({
        value: device.address,
        label: [device.address, device.driver, device.sriov_total ? device.sriov_enabled + '/' + device.sriov_total : ''].filter(Boolean).join(' · ')
      }))
    },
    selectedDevice () {
      return this.devices.find(device => device.address === this.address)
    },
    canPrepare () {
      return this.selectedDevice?.can_enable_sriov && !this.selectedDevice.sriov_enabled
    },
    readinessMessage () {
      const device = this.selectedDevice
      if (!device) return ''
      if (!device.driver) return this.$t('message.gpu.partition.no.driver')
      if (!device.iommu_group) return this.$t('message.gpu.partition.no.iommu')
      if (device.sriov_total && !device.sriov_enabled) {
        return this.$t(device.can_enable_sriov ? 'message.gpu.partition.vf.required' : 'message.gpu.partition.no.initializer')
      }
      return this.creatableProfiles ? '' : this.$t('message.gpu.partition.no.profile')
    },
    profiles () {
      return (this.selectedDevice?.profile_capacities || []).map(profile => ({
        ...profile,
        key: profile.mode + ':' + profile.type
      }))
    },
    creatableProfiles () {
      return this.profiles.filter(profile => this.canUseProfile(profile)).length
    },
    profileOptions () {
      return this.profiles.map(profile => {
        let capacity = this.$t('label.gpu.partition.capacity.unknown')
        if (profile.additional_capacity != null) {
          const label = profile.capacity_is_upper_bound ? 'label.gpu.partition.capacity.upper' : 'label.gpu.partition.capacity.exact'
          capacity = this.$t(label, { count: profile.additional_capacity })
        }
        return {
          value: profile.key,
          label: [profile.name, profile.mode, capacity].join(' · '),
          disabled: !this.canUseProfile(profile)
        }
      })
    },
    registeredFree () {
      const parent = this.inventory.find(row => {
        const address = row.busaddress?.toLowerCase()
        return !row.parentgpudeviceid && [address, '0000:' + address].includes(this.address)
      })
      return parent ? this.inventory.filter(row => row.parentgpudeviceid === parent.id &&
        row.vgpuprofilename === this.profile?.name && row.state === 'Free' && row.managedstate === 'Managed').length : 0
    },
    profile () {
      return this.profiles.find(p => p.key === this.profileKey)
    },
    canCreate () {
      return !!this.address && this.canUseProfile(this.profile) && Number.isInteger(this.count) && this.count > 0 &&
        (this.profile.additional_capacity == null || this.count <= this.profile.additional_capacity) &&
        !this.loading && !this.busy
    }
  },
  methods: {
    canUseProfile (profile) {
      return !!profile && profile.candidate_capacity > 0 && profile.additional_capacity !== 0
    },
    open () {
      this.visible = true
      this.load()
    },
    close () {
      if (!this.busy) this.visible = false
    },
    async load () {
      this.loading = true
      this.deviceId = undefined
      try {
        const [caps, inventory] = await Promise.all([
          getAPI('getHostGpuCapabilities', { hostid: this.hostId }, { preserveOnFailure: true }),
          getAPI('listGpuDevices', { hostid: this.hostId, page: 1, pagesize: 500 }, { preserveOnFailure: true })
        ])
        const snapshot = JSON.parse(caps.gethostgpucapabilitiesresponse.hostgpucapabilities.capabilities)
        const records = inventory.listgpudevicesresponse.gpudevice || []
        this.devices = snapshot.devices
        this.inventory = records
        this.managedOptions = snapshot.managed_partitions.flatMap(partition => {
          const record = records.find(item => item.busaddress === partition.identifier ||
            item.busaddress === partition.identifier.replace(/^0000:/, ''))
          if (!record) return []
          return [{
            value: record.id,
            label: [record.vgpuprofilename, record.busaddress, record.state].join(' · '),
            disabled: record.state !== 'Free' || !!record.virtualmachineid
          }]
        })
        if (!this.devices.some(d => d.address === this.address)) {
          this.address = undefined
          this.profileKey = undefined
        }
      } catch (error) {
        this.devices = []
        this.inventory = []
        this.managedOptions = []
        this.$notifyError(error)
      } finally {
        this.loading = false
      }
    },
    selectParent () {
      this.count = 1
      this.profileKey = undefined
      this.operationMessage = ''
      this.load()
    },
    prepare () {
      this.submit({ operation: 'prepare', busaddress: this.address })
    },
    create () {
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
    remove () {
      this.submit({ operation: 'remove', deviceid: this.deviceId })
    },
    async submit (values) {
      if (this.busy) return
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
          this.$emit('refresh')
          this.operationStatus = 'success'
          this.operationMessage = this.$t('message.gpu.partition.complete')
        } else {
          this.operationStatus = 'error'
          this.operationMessage = result.jobresult?.errortext || this.$t('message.gpu.partition.failed')
        }
        await this.load()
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
