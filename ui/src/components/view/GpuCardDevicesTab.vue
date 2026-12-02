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
  <section class="gpu-card-devices">
    <resource-table-toolbar :loading="loading" @refresh="fetchDevices" />
    <a-alert v-if="failed" type="warning" show-icon :message="$t('message.vm.gpu.list.failed')" />
    <detail-tab-table
:columns="columns"
:data-source="devices"
row-key="id"
size="small"
:loading="loading"
      :pagination="pagination"
:scroll="{ x: 820 }"
@change="tableChange">
      <template #bodyCell="{ column, record, index }">
        <template v-if="column.key === 'device'">
          <router-link :to="'/gpudevices/' + record.id">{{ $t('label.gpu.device') }} {{ (page - 1) * pageSize + index + 1 }}</router-link>
          <small class="gpu-card-device-mode">{{ $t('label.vm.gpu.mode.' + mode(record)) }}</small>
        </template>
        <template v-else-if="column.key === 'profile'">
          <router-link v-if="mode(record) === 'vgpu' && record.vgpuprofileid && allowed('listVgpuProfiles')" :to="'/vgpuprofile/' + record.vgpuprofileid">{{ record.vgpuprofilename }}</router-link>
          <template v-else>{{ mode(record) === 'vgpu' ? record.vgpuprofilename || '—' : '—' }}</template>
        </template>
        <template v-else-if="column.key === 'host'">
          <router-link v-if="record.hostid && allowed('listHosts')" :to="'/host/' + record.hostid">{{ record.hostname }}</router-link>
          <template v-else>{{ record.hostname || '—' }}</template>
        </template>
        <template v-else-if="column.key === 'vm'">
          <router-link v-if="record.virtualmachineid && allowed('listVirtualMachines')" :to="'/vm/' + record.virtualmachineid">
            {{ record.virtualmachinename || '—' }}
          </router-link>
          <template v-else>{{ record.virtualmachinename || '—' }}</template>
        </template>
        <template v-else-if="column.key === 'connection'">
          <a-tag
v-if="record.virtualmachineid || record.state === 'Error'"
            :color="connection(record) === 'connected' ? 'green' : undefined">{{ $t('label.vm.gpu.connection.' + connection(record)) }}</a-tag>
          <template v-else>—</template>
        </template>
        <template v-else-if="column.key === 'state'">
          <status :text="record.state" :display-text="true" />
        </template>
      </template>
    </detail-tab-table>
  </section>
</template>

<script>
import { getAPI } from '@/api'
import ResourceTableToolbar from '@/components/view/ResourceTableToolbar'
import Status from '@/components/widgets/Status'
import { gpuInventoryMode } from '@/utils/gpuPresentation'

export default {
  name: 'GpuCardDevicesTab',
  components: { ResourceTableToolbar, Status },
  props: { resource: { type: Object, required: true } },
  data () {
    return { devices: [], states: {}, page: 1, pageSize: 10, total: 0, request: 0, loading: false, failed: false }
  },
  computed: {
    columns () {
      return [
        ['device', 'label.gpu.device'], ['profile', 'label.vgpu.profile'], ['host', 'label.host'],
        ['vm', 'label.virtualmachine'], ['state', 'label.state'], ['connection', 'label.vm.gpu.connection']
      ].map(([key, label]) => ({ key, title: this.$t(label) }))
    },
    pagination () { return { current: this.page, pageSize: this.pageSize, total: this.total, hideOnSinglePage: true } }
  },
  watch: {
    'resource.id': {
      immediate: true,
      handler () {
        this.page = 1
        this.devices = []
        this.states = {}
        this.fetchDevices()
      }
    }
  },
  beforeUnmount () { this.request++ },
  methods: {
    allowed (api) { return !!this.$store.getters.apis?.[api] },
    mode: gpuInventoryMode,
    connection (record) {
      return this.states[record.id] || (record.state === 'Error' ? 'unavailable' : record.vmstate === 'Stopped' ? 'reserved' : 'checking')
    },
    tableChange (pagination) {
      this.page = pagination.current
      this.pageSize = pagination.pageSize
      this.fetchDevices()
    },
    async fetchDevices () {
      if (!this.resource.id || !this.allowed('listGpuDevices')) return
      const request = ++this.request
      this.loading = true
      this.failed = false
      this.states = {}
      try {
        const payload = (await getAPI('listGpuDevices', {
          gpucardid: this.resource.id, page: this.page, pagesize: this.pageSize
        }, { preserveOnFailure: true })).listgpudevicesresponse
        if (request !== this.request) return
        this.devices = payload.gpudevice || []
        this.total = payload.count || 0
        if (this.allowed('getVirtualMachineGpuUsage')) this.fetchConnections(request)
      } catch {
        if (request === this.request) this.failed = true
      } finally {
        if (request === this.request) this.loading = false
      }
    },
    async fetchConnections (request) {
      const ids = new Set(this.devices.filter(d => d.virtualmachineid && d.vmstate === 'Running').map(d => d.virtualmachineid))
      const results = await Promise.allSettled([...ids].map(async id => {
        const response = await getAPI('getVirtualMachineGpuUsage', { virtualmachineid: id, includeusage: false }, { preserveOnFailure: true })
        return JSON.parse(response.getvirtualmachinegpuusageresponse.virtualmachinegpuusage.usage).devices
      }))
      if (request !== this.request) return
      for (const result of results) {
        if (result.status === 'fulfilled') {
          for (const [id, reading] of Object.entries(result.value || {})) this.states[id] = reading.connection
        }
      }
    }
  }
}
</script>

<style scoped>
.gpu-card-devices { display: grid; gap: 10px; min-width: 0; }
.gpu-card-device-mode { display: block; color: var(--ui-text-secondary); }
</style>
