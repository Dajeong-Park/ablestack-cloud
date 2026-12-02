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
  <section class="vm-gpu">
    <resource-table-toolbar :loading="loading || usageLoading" @refresh="refresh" />
    <a-alert v-if="failed" type="warning" show-icon :message="$t('message.vm.gpu.list.failed')" />
    <div class="vm-gpu-summary">
      <strong>{{ $t('label.vm.gpu.allocated') }}</strong>
      <span v-if="requestedCount" class="vm-gpu-muted">
        {{ $t('message.vm.gpu.requested', { requested: requestedCount, assigned: devices.length }) }}
      </span>
    </div>
    <detail-tab-table
      :columns="columns"
:data-source="devices"
row-key="id"
size="small"
      :loading="loading"
:pagination="{ pageSize: 10, hideOnSinglePage: true }"
:scroll="{ x: 700 }">
      <template #emptyText>{{ $t(requestedCount ? 'message.vm.gpu.request.empty' : 'message.vm.gpu.empty') }}</template>
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'device'">
          <router-link v-if="admin && record.gpucardid && allowed('listGpuCards')" :to="'/gpucard/' + record.gpucardid">{{ record.gpucardname }}</router-link>
          <strong v-else>{{ record.gpucardname || '—' }}</strong>
          <small class="vm-gpu-muted vm-gpu-device-profile">
            <router-link v-if="admin && mode(record) !== 'passthrough' && record.vgpuprofileid && allowed('listVgpuProfiles')" :to="'/vgpuprofile/' + record.vgpuprofileid">{{ record.vgpuprofilename }}</router-link>
            <template v-else-if="mode(record) !== 'passthrough'">{{ record.vgpuprofilename || '—' }}</template>
          </small>
        </template>
        <template v-else-if="column.key === 'mode'">{{ $t('label.vm.gpu.mode.' + mode(record)) }}</template>
        <template v-else-if="column.key === 'connection'">
          <a-tag :color="connection(record) === 'connected' ? 'green' : undefined">{{ $t('label.vm.gpu.connection.' + connection(record)) }}</a-tag>
        </template>
        <template v-else-if="column.key === 'gpu'">{{ percent(readings[record.id]?.metrics?.utilizationPercent) }}</template>
        <template v-else-if="column.key === 'memory'">{{ memory(readings[record.id]?.metrics) }}</template>
        <template v-else-if="column.key === 'actions'">
          <a-space>
            <a-button v-if="allowed('getVirtualMachineGpuUsage')" size="small" :aria-pressed="selectedId === record.id" @click="selectUsage(record.id)">
              {{ $t('label.vm.gpu.usage.open') }}
            </a-button>
            <a-button v-if="admin" size="small" @click="detail = record">{{ $t('label.details') }}</a-button>
          </a-space>
        </template>
      </template>
    </detail-tab-table>

    <section v-if="usageSelection" class="vm-gpu-monitor" aria-live="polite">
      <div class="vm-gpu-summary">
        <strong>{{ $t('label.vm.gpu.usage.device', { device: selectedName }) }}</strong>
        <a-button size="small" :loading="usageLoading" @click="refreshUsage">{{ $t('label.refresh') }}</a-button>
      </div>
      <a-alert
v-if="readingStatus !== 'available'"
:type="['stale', 'failed'].includes(readingStatus) ? 'warning' : 'info'"
        :message="$t('message.vm.gpu.usage.' + readingStatus)"
show-icon />
      <p v-if="selectedReading?.observedAt" class="vm-gpu-muted">
        {{ $t('label.host.gpu.usage.observed', { time: new Date(selectedReading.observedAt).toLocaleTimeString() }) }}
      </p>
      <div v-if="selectedReading?.metrics" class="vm-gpu-charts">
        <div v-for="series in charts" :key="series.key" class="vm-gpu-chart">
          <div class="vm-gpu-summary"><span>{{ $t(series.label) }}</span><strong>{{ series.value }}</strong></div>
          <template v-if="series.points.length">
            <div class="vm-gpu-chart-plot">
              <div class="vm-gpu-chart-axis vm-gpu-muted" aria-hidden="true"><span>{{ series.max }}</span><span>0</span></div>
              <svg viewBox="0 0 300 80" preserveAspectRatio="none" role="img" :aria-label="$t(series.label) + ' · ' + $t('label.vm.gpu.usage.recent') + ' · ' + series.value">
                <path d="M0 1H300 M0 40H300 M0 79H300" class="vm-gpu-grid" />
                <path :d="series.line" class="vm-gpu-line" />
                <circle v-for="point in series.isolated" :key="point.at" :cx="point.x" :cy="point.y" r="2.4" class="vm-gpu-point" />
              </svg>
            </div>
            <div class="vm-gpu-summary vm-gpu-muted"><span>{{ $t('label.vm.gpu.usage.recent') }}</span><span>{{ $t('label.host.gpu.usage.latest') }}</span></div>
          </template>
        </div>
      </div>
    </section>

    <mold-dialog v-if="detail" size="sm" focus-guard form-actions :visible="true" :title="$t('label.gpu.device')" @cancel="detail = null">
      <a-descriptions size="small" bordered :column="1">
        <a-descriptions-item :label="$t('label.gpucardname')">{{ detail.gpucardname || '—' }}</a-descriptions-item>
        <a-descriptions-item :label="$t('label.vgpu.profile')">{{ mode(detail) === 'passthrough' ? '—' : detail.vgpuprofilename || '—' }}</a-descriptions-item>
        <a-descriptions-item :label="$t('label.host')">
          <router-link v-if="detail.hostid && allowed('listHosts')" :to="'/host/' + detail.hostid">{{ detail.hostname }}</router-link>
          <template v-else>{{ detail.hostname || '—' }}</template>
        </a-descriptions-item>
        <a-descriptions-item :label="$t(detail.gpudevicetype === 'MDEV' ? 'label.vm.gpu.mdev.uuid' : 'label.vm.gpu.pci.address')">
          <a-typography-text v-if="detail.busaddress" :copyable="true">{{ detail.busaddress }}</a-typography-text>
          <template v-else>—</template>
        </a-descriptions-item>
        <a-descriptions-item :label="$t('label.status')">{{ $t('label.vm.gpu.connection.' + connection(detail)) }}</a-descriptions-item>
      </a-descriptions>
      <mold-dialog-actions><a-button @click="detail = null">{{ $t('label.close') }}</a-button></mold-dialog-actions>
    </mold-dialog>
  </section>
</template>

<script>
import { getAPI } from '@/api'
import MoldDialog from '@/components/view/MoldDialog'
import MoldDialogActions from '@/components/view/MoldDialogActions'
import ResourceTableToolbar from '@/components/view/ResourceTableToolbar'
import { gpuMode, gpuPercent, gpuMemory, makeGpuTrend } from '@/utils/gpuPresentation'

const vgpuProfileKey = device => gpuMode(device) === 'vgpu' && device.gpucardid && device.vgpuprofileid
  ? device.gpucardid + ':' + device.vgpuprofileid
  : null

const usageLabel = device => gpuMode(device) === 'vgpu'
  ? device.vgpuprofilename || device.gpucardname
  : device.gpucardname

export default {
  name: 'VmGpuTab',
  components: { MoldDialog, MoldDialogActions, ResourceTableToolbar },
  props: { resource: { type: Object, required: true }, active: Boolean },
  data () {
    return {
      devices: [],
      readings: {},
      usageSelection: null,
      detail: null,
      loading: false,
      failed: false,
      usageLoading: false,
      usageFailed: false,
      listRequest: 0,
      usageRequest: 0,
      timer: undefined
    }
  },
  computed: {
    admin () { return this.$store.getters.userInfo.roletype === 'Admin' },
    scope () { return [this.resource.id, this.resource.hostid, this.resource.state].join(':') },
    requestedCount () { return Number(this.resource.gpucount) || (this.resource.gpucardname ? 1 : 0) },
    selected () {
      const selection = this.usageSelection
      if (!selection || selection.vmId !== this.resource.id) return null
      const assigned = this.devices.find(device => device.id === selection.deviceId)
      if (assigned || !selection.profile) return assigned
      const matching = this.devices.filter(device => vgpuProfileKey(device) === selection.profile)
      return matching.length === 1 ? matching[0] : null
    },
    selectedId () { return this.selected?.id },
    selectedName () { return this.selected ? usageLabel(this.selected) : this.usageSelection?.label },
    selectedReading () { return this.readings[this.selectedId] },
    readingStatus () {
      return this.usageFailed ? (this.selectedReading?.metrics ? 'stale' : 'failed') : this.selectedReading?.status || 'pending'
    },
    columns () {
      return [
        { key: 'device', title: this.$t('label.vm.gpu.card.profile'), width: 210 },
        { key: 'mode', title: this.$t('label.vm.gpu.mode') },
        { key: 'connection', title: this.$t('label.vm.gpu.connection') },
        { key: 'gpu', title: this.$t('label.host.gpu.utilization') },
        { key: 'memory', title: 'VRAM' },
        { key: 'actions', title: this.$t('label.actions'), width: this.admin ? 168 : 112 }
      ]
    },
    charts () {
      const r = this.selectedReading
      if (!r?.metrics) return []
      const gpu = makeGpuTrend(r, 'utilizationPercent', 100)
      const vram = makeGpuTrend(r, 'memoryUsedBytes', r.metrics.memoryTotalBytes)
      return [
        { ...gpu, key: 'gpu', max: '100%', label: 'label.host.gpu.utilization', value: this.percent(r.metrics.utilizationPercent) },
        { ...vram, key: 'memory', max: this.memory({ memoryUsedBytes: r.metrics.memoryTotalBytes }), label: 'label.host.gpu.usage.memory', value: this.memory(r.metrics) }
      ]
    }
  },
  watch: {
    active: { immediate: true, handler (visible) { if (visible) this.refresh(); else this.stopRequests() } },
    scope () {
      this.stopRequests()
      this.devices = []
      this.readings = {}
      this.usageFailed = false
      if (this.usageSelection?.vmId !== this.resource.id) this.usageSelection = null
      this.detail = null
      if (this.active) this.refresh()
    }
  },
  mounted () {
    this.timer = setInterval(() => {
      if (this.active && this.usageSelection && !this.loading && !this.usageLoading && !document.hidden) this.refresh()
    }, 30000)
  },
  beforeUnmount () {
    clearInterval(this.timer)
    this.stopRequests()
  },
  methods: {
    allowed (api) { return !!this.$store.getters.apis?.[api] },
    mode (record) { return this.readings[record.id]?.mode || gpuMode(record) },
    connection (record) {
      return this.readings[record.id]?.connection ||
        (record.state === 'Error' ? 'unavailable' : this.resource.state === 'Stopped' ? 'reserved' : 'checking')
    },
    percent: gpuPercent,
    memory: gpuMemory,
    stopRequests () {
      this.listRequest++
      this.usageRequest++
      this.loading = false
      this.usageLoading = false
    },
    async refresh () {
      if (!this.active || !this.resource.id || !this.allowed('listGpuDevices')) return
      const request = ++this.listRequest
      this.loading = true
      try {
        const data = await getAPI('listGpuDevices', { virtualmachineid: this.resource.id }, { preserveOnFailure: true })
        if (request !== this.listRequest) return
        this.devices = data.listgpudevicesresponse?.gpudevice || []
        this.failed = false
        if (this.usageSelection && !this.selected && this.resource.state !== 'Migrating' &&
          (this.devices.length || !this.requestedCount)) {
          this.usageSelection = null
        }
        await this.refreshUsage()
      } catch {
        if (request === this.listRequest) this.failed = true
      } finally {
        if (request === this.listRequest) this.loading = false
      }
    },
    selectUsage (id) {
      const device = this.devices.find(device => device.id === id)
      if (!device) return
      const profile = vgpuProfileKey(device)
      // A destination has new inventory IDs. Only reselect when a profile identifies one attachment on each host.
      const uniqueProfile = profile && this.devices.filter(device => vgpuProfileKey(device) === profile).length === 1
      this.usageSelection = {
        vmId: this.resource.id,
        deviceId: id,
        profile: uniqueProfile ? profile : null,
        label: usageLabel(device)
      }
      this.refreshUsage()
    },
    async refreshUsage () {
      if (!this.active || !this.resource.id || !this.devices.length || !this.allowed('getVirtualMachineGpuUsage')) return
      const request = ++this.usageRequest
      this.usageLoading = true
      try {
        const result = await getAPI('getVirtualMachineGpuUsage', {
          virtualmachineid: this.resource.id, includeusage: Boolean(this.selectedId)
        }, { preserveOnFailure: true })
        const payload = JSON.parse(result.getvirtualmachinegpuusageresponse.virtualmachinegpuusage.usage)
        if (request !== this.usageRequest) return
        this.readings = payload.devices || {}
        this.usageFailed = false
      } catch {
        if (request === this.usageRequest) this.usageFailed = true
      } finally {
        if (request === this.usageRequest) this.usageLoading = false
      }
    }
  }
}
</script>

<style scoped>
.vm-gpu { display: grid; gap: 12px; min-width: 0; }
.vm-gpu-summary { display: flex; align-items: baseline; justify-content: space-between; flex-wrap: wrap; gap: 6px 12px; }
.vm-gpu-muted { color: var(--ui-text-secondary); }
.vm-gpu-device-profile { display: block; }
.vm-gpu-monitor { display: grid; gap: 10px; border-top: 1px solid var(--ui-border); padding-top: 12px; }
.vm-gpu-monitor p { margin: 0; }
.vm-gpu-charts { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 230px), 1fr)); gap: 16px; }
.vm-gpu-chart { min-width: 0; }
.vm-gpu-chart-plot { display: grid; grid-template-columns: auto minmax(0, 1fr); gap: 8px; align-items: stretch; }
.vm-gpu-chart-axis { display: flex; flex-direction: column; justify-content: space-between; padding: 0 0 3px; font-size: 12px; text-align: end; }
.vm-gpu-chart svg { display: block; width: 100%; height: 80px; margin: 5px 0; }
.vm-gpu-grid { fill: none; stroke: var(--ui-border); }
.vm-gpu-line { fill: none; stroke: #1677ff; stroke-width: 2; vector-effect: non-scaling-stroke; }
.vm-gpu-point { fill: #1677ff; }
</style>
