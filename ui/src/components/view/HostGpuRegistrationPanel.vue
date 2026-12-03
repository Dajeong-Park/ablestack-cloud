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
  <mold-dialog
    size="lg"
    focus-guard
    form-actions
    :visible="visible"
    :title="$t(confirming ? 'label.host.gpu.register.review' : manual ? 'label.host.gpu.register.manual' : 'label.gpu.registration')"
    @cancel="close">
    <p v-if="confirming">{{ $t('message.host.gpu.register.effect') }}</p>
    <p v-else-if="manual">{{ $t('message.host.gpu.register.manual.help') }}</p>
    <a-alert v-if="failed" type="error" show-icon :message="$t('message.gpu.registration.lookup.failed')" />
    <a-alert v-if="manualError" type="warning" show-icon :message="manualError" />
    <a-form v-if="manual && !confirming" layout="vertical" @finish="checkManual">
      <a-form-item :label="$t('label.host.gpu.register.address')" html-for="host-gpu-register-address">
        <a-input id="host-gpu-register-address" v-model:value="lookupAddress" :disabled="loading" />
      </a-form-item>
    </a-form>
    <a-table
      v-if="!failed && (!manual || confirming)"
      size="small"
      row-key="busaddress"
      :columns="columns"
      :data-source="shownRows"
      :loading="loading"
      :row-selection="confirming ? null : selection"
      :pagination="false"
      :scroll="{ x: 650, y: 430 }">
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'physical'">
          <div>{{ record.parentbusaddress || record.busaddress }}</div>
          <small>{{ record.gpucardname }}</small>
        </template>
        <template v-else-if="column.key === 'readiness'">
          {{ hostReadiness(record) }}
        </template>
        <template v-else-if="column.key === 'registration'">
          {{ status(record) }}
        </template>
      </template>
    </a-table>
    <mold-dialog-actions :busy="saving">
      <a-button v-if="!confirming && !manual" :disabled="loading || saving" @click="load(true)">{{ $t('label.host.gpu.register.rescan') }}</a-button>
      <a-button v-if="confirming" :disabled="saving" @click="confirming = false">{{ $t('label.back') }}</a-button>
      <a-button :disabled="saving" @click="close">{{ $t('label.cancel') }}</a-button>
      <a-button v-if="confirming" type="primary" :loading="saving" @click="register">{{ $t('label.host.gpu.register.count', { count: selected.length }) }}</a-button>
      <a-button v-else-if="manual" type="primary" :loading="loading" :disabled="!lookupAddress.trim()" @click="checkManual">{{ $t('label.host.gpu.register.match') }}</a-button>
      <a-button v-else type="primary" :disabled="loading || failed || !selected.length" @click="confirming = true">
        {{ $t('label.host.gpu.register.review.count', { count: selected.length }) }}
      </a-button>
    </mold-dialog-actions>
  </mold-dialog>
</template>

<script>
import { getAPI, postAPI } from '@/api'
import MoldDialog from '@/components/view/MoldDialog'
import MoldDialogActions from '@/components/view/MoldDialogActions'

const keyFor = address => address?.toLowerCase().replace(/^([0-9a-f]{2}:[0-9a-f]{2}\.[0-7])$/, '0000:$1')

export default {
  name: 'HostGpuRegistrationPanel',
  components: { MoldDialog, MoldDialogActions },
  props: {
    hostId: { type: String, required: true },
    hostCapabilities: { type: Object, default: () => ({}) }
  },
  emits: ['refresh'],
  data () {
    return {
      visible: false,
      loading: false,
      saving: false,
      failed: false,
      confirming: false,
      manual: false,
      lookupAddress: '',
      manualError: '',
      revision: 0,
      focusAddress: undefined,
      rows: [],
      selected: [],
      previewRows: null,
      previewUntil: 0,
      previewRequest: null,
      previewRevision: 0
    }
  },
  computed: {
    columns () {
      return [
        { title: this.$t('label.busaddress'), dataIndex: 'busaddress', width: 155 },
        { title: this.$t('label.gpu.partition.physical'), key: 'physical', width: 110 },
        { title: this.$t('label.vgpu.profile'), dataIndex: 'vgpuprofilename', width: 145 },
        { title: this.$t('label.gpu.registration.readiness'), key: 'readiness', width: 135 },
        { title: this.$t('label.state'), key: 'registration', width: 190 }
      ]
    },
    shownRows () {
      if (this.confirming) return this.rows.filter(row => this.selected.includes(row.busaddress))
      return this.rows
    },
    selection () {
      return {
        selectedRowKeys: this.selected,
        hideSelectAll: true,
        getCheckboxProps: row => ({ disabled: !this.canRegister(row) }),
        onChange: addresses => {
          const keys = new Set(addresses)
          for (const address of addresses) {
            const row = this.rows.find(d => d.busaddress === address)
            const parent = this.parentRow(row)
            if (parent?.registrationstatus === 'discovered') keys.add(parent.busaddress)
          }
          this.selected = [...keys]
        }
      }
    }
  },
  methods: {
    open (address, manual = false) {
      this.visible = true
      this.focusAddress = address
      this.manual = manual
      this.confirming = false
      this.lookupAddress = ''
      this.manualError = ''
      this.failed = false
      if (!manual) this.load(!!address)
    },
    close () {
      if (!this.saving) {
        this.visible = false
        this.loading = false
        this.revision++
      }
    },
    async checkManual () {
      if (this.loading || !this.lookupAddress.trim()) return
      this.manualError = ''
      const address = keyFor(this.lookupAddress.trim())
      if (!(await this.load(true))) return
      const match = this.rows.find(row => keyFor(row.busaddress) === address)
      if (!match || !this.canRegister(match)) {
        this.manualError = match ? this.status(match) : this.$t('message.host.gpu.register.no.match')
        return
      }
      this.selection.onChange([match.busaddress])
      this.confirming = true
    },
    preview (fresh) {
      if (this.previewRequest) return this.previewRequest
      if (!fresh && this.previewRows && Date.now() < this.previewUntil) return Promise.resolve(this.previewRows)
      const revision = this.previewRevision
      const request = getAPI('discoverGpuDevices', { id: this.hostId, preview: true }, { preserveOnFailure: true }).then(result => {
        const rows = result.discovergpudevicesresponse.gpudevice || []
        if (revision === this.previewRevision) {
          this.previewRows = rows
          this.previewUntil = Date.now() + 20000
        }
        return rows
      }).finally(() => {
        if (this.previewRequest === request) this.previewRequest = null
      })
      this.previewRequest = request
      return request
    },
    prefetch () {
      this.preview(false).catch(() => {})
    },
    invalidatePreview () {
      this.previewRevision++
      this.previewRequest = null
      this.previewRows = null
      this.previewUntil = 0
    },
    async load (fresh = false) {
      const request = ++this.revision
      this.loading = true
      this.failed = false
      this.confirming = false
      this.selected = []
      try {
        const devices = await this.preview(fresh)
        if (request !== this.revision) return false
        const focus = keyFor(this.focusAddress)
        this.rows = focus ? [...devices.filter(row => keyFor(row.busaddress) === focus),
          ...devices.filter(row => keyFor(row.busaddress) !== focus)] : devices
        return true
      } catch (error) {
        if (request !== this.revision) return false
        this.failed = true
        this.rows = []
        this.$notifyError(error)
        return false
      } finally {
        if (request === this.revision) this.loading = false
      }
    },
    parentRow (record) {
      const address = keyFor(record?.parentbusaddress)
      return address ? this.rows.find(row => keyFor(row.busaddress) === address) : undefined
    },
    canRegister (row) {
      if (row.registrationstatus !== 'discovered') return false
      const parent = this.parentRow(row)
      return !row.parentbusaddress || !!parent?.id || parent?.registrationstatus === 'discovered'
    },
    capability (row) {
      return this.hostCapabilities.devices?.find(device => keyFor(device.address) === keyFor(row.parentbusaddress || row.busaddress))
    },
    hostReadiness (row) {
      const device = this.capability(row)
      if (!device) return '—'
      return [device.driver, device.iommu_group && 'IOMMU ' + device.iommu_group,
        device.sriov_total && 'VF ' + device.sriov_enabled + '/' + device.sriov_total].filter(Boolean).join(' · ')
    },
    status (row) {
      if (row.registrationstatus === 'external-domain') {
        return this.$t('message.gpu.registration.external.domain', { domain: row.hostdomain })
      }
      const device = this.capability(row)
      if (row.registrationstatus === 'missing' && row.parentbusaddress && device?.sriov_total && !device.sriov_enabled) {
        return this.$t('message.gpu.partition.vf.required')
      }
      if (row.state === 'Error' && row.registrationstatus === 'registered') {
        const child = this.rows.find(device => keyFor(device.parentbusaddress) === keyFor(row.busaddress) &&
          ['missing', 'external-domain'].includes(device.registrationstatus))
        if (child) return this.$t('message.gpu.registration.child.error', { address: child.busaddress, reason: this.status(child) })
      }
      return this.$t('label.gpu.registration.' + row.registrationstatus)
    },
    async register () {
      if (this.saving || !this.selected.length) return
      this.saving = true
      try {
        await postAPI('discoverGpuDevices', { id: this.hostId, addresses: this.selected.join(',') }, { preserveOnFailure: true })
        this.invalidatePreview()
        this.$emit('refresh')
        this.$notification.success({ message: this.$t('message.gpu.registration.complete') })
        this.visible = false
      } catch (error) {
        this.$notifyError(error)
      } finally {
        this.saving = false
      }
    }
  }
}
</script>
