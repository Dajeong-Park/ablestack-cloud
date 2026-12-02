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
  <div>
    <div v-if="resourceType === 'Host'" class="host-gpu-layout">
      <GPUDevicesTab
        ref="devicesTab"
        :resource="resource"
        :resource-type="resourceType"
        :loading="loading"
        :host-capabilities="hostCapabilities"
        :host-usage="hostUsage"
        :usage-failed="usageFailed"
        :usage-enabled="canReadUsage"
        @refresh="refresh(true)"
        @inspect-gpu="openGpuRegistration"
        @host-operation="openPartition"
        @open-usage="openUsage">
        <template #actions>
          <a-button v-if="canRegisterGpu" type="primary" @click="openGpuRegistration()">
            {{ $t('label.gpu.registration') }}
          </a-button>
          <a-dropdown v-if="canRegisterGpu" :trigger="['click']">
            <a-button>{{ $t('label.host.gpu.advanced') }} <down-outlined /></a-button>
            <template #overlay>
              <a-menu @click="$refs.gpuRegistration.open(undefined, true)">
                <a-menu-item key="manual">{{ $t('label.host.gpu.register.manual') }}</a-menu-item>
              </a-menu>
            </template>
          </a-dropdown>
        </template>
      </GPUDevicesTab>
      <HostGpuRegistrationPanel
        v-if="canRegisterGpu"
        ref="gpuRegistration"
        :key="resource.id"
        :host-id="resource.id"
        :host-capabilities="hostCapabilities"
        @refresh="refresh()" />
      <HostGpuPartitionPanel
        v-if="canReadCapabilities"
        ref="gpuPartitions"
        :key="'partition-' + resource.id"
        :host-id="resource.id"
        @refresh="refresh()" />
      <HostGpuUsageDialog
        v-if="usageDevice"
        :key="usageDevice.id"
        :device="usageDevice"
        :reading="hostUsage[usageDevice.id]"
        :loading="usageLoading"
        :failed="usageFailed"
        @close="usageDevice = null"
        @refresh="loadUsage" />
    </div>

    <div v-else-if="resourceType === 'VirtualMachine' && !isAdmin">
      <!-- Summary only for non-admin users viewing VMs -->
      <GPUSummaryTab
        ref="summaryTabSimple"
        :resource="resource"
        :resourceType="resourceType"
        :loading="loading"
        @refresh="$emit('refresh')"
      />
    </div>

    <!-- For admins on VMs or all users on other resource types: Show tabs -->
    <a-tabs
      :tabPosition="resourceTabPosition"
      v-else
      defaultActiveKey="summary"
      :tabBarStyle="{ marginBottom: '16px' }"
    >
      <!-- Summary Tab -->
      <a-tab-pane
        key="summary"
        :tab="$t('label.gpu.summary')"
      >
        <GPUSummaryTab
          ref="summaryTab"
          :resource="resource"
          :resourceType="resourceType"
          :loading="loading"
          @refresh="$emit('refresh')"
        />
      </a-tab-pane>

      <!-- Devices Tab -->
      <a-tab-pane
        key="devices"
        :tab="$t('label.gpu.devices')"
      >
        <GPUDevicesTab
          ref="devicesTab"
          :resource="resource"
          :resourceType="resourceType"
          :loading="loading"
          @refresh="refresh(true)"
        />
      </a-tab-pane>
    </a-tabs>

  </div>
</template>

<script>
import { DownOutlined } from '@ant-design/icons-vue'
import { mixinDevice } from '@/utils/mixin.js'
import { getAPI } from '@/api'
import GPUSummaryTab from '@/components/view/GPUSummaryTab'
import HostGpuPartitionPanel from '@/components/view/HostGpuPartitionPanel'
import HostGpuRegistrationPanel from '@/components/view/HostGpuRegistrationPanel'
import HostGpuUsageDialog from '@/components/view/HostGpuUsageDialog'
import GPUDevicesTab from '@/components/view/GPUDevicesTab'

export default {
  mixins: [mixinDevice],
  name: 'GPUTab',
  components: { DownOutlined, GPUSummaryTab, GPUDevicesTab, HostGpuRegistrationPanel, HostGpuPartitionPanel, HostGpuUsageDialog },
  props: {
    resource: { type: Object, required: true },
    loading: { type: Boolean, required: true },
    resourceType: { type: String, required: true, default: 'Host' },
    tab: { type: String, default: 'gpu' }
  },
  emits: ['refresh'],
  data () {
    return {
      hostCapabilities: {},
      hostUsage: {},
      usageDevice: null,
      usageLoading: false,
      usageFailed: false,
      usageRequest: 0,
      capabilityRequest: 0,
      usageTimer: null
    }
  },
  computed: {
    isAdmin () {
      return this.$store.getters.userInfo.roletype === 'Admin'
    },
    isManagedHost () {
      return this.isAdmin && this.resourceType === 'Host' && this.resource.hypervisor === 'KVM'
    },
    canReadCapabilities () {
      return this.isManagedHost && !!this.$store.getters.apis?.getHostGpuCapabilities
    },
    canRegisterGpu () {
      return this.canReadCapabilities && !!this.$store.getters.apis?.discoverGpuDevices
    },
    canReadUsage () {
      return this.isManagedHost && !!this.$store.getters.apis?.getHostGpuUsage
    },
    hostScope () {
      return this.resourceType === 'Host' && this.tab === 'gpu' ? this.resource.id : undefined
    }
  },
  watch: {
    hostScope: {
      immediate: true,
      handler () {
        this.usageRequest++
        this.capabilityRequest++
        this.usageLoading = false
        this.usageFailed = false
        this.usageDevice = null
        this.hostUsage = {}
        this.hostCapabilities = {}
        this.loadCapabilities()
        this.loadUsage()
        const hostId = this.hostScope
        this.$nextTick(() => {
          if (hostId && this.hostScope === hostId && this.$refs.gpuRegistration) {
            this.$refs.gpuRegistration.prefetch()
          }
        })
      }
    }
  },
  mounted () {
    if (this.resourceType === 'Host') {
      this.usageTimer = setInterval(() => {
        if (!document.hidden) this.loadUsage()
      }, 30000)
    }
  },
  beforeUnmount () {
    clearInterval(this.usageTimer)
    this.usageRequest++
    this.capabilityRequest++
  },
  methods: {
    openGpuRegistration (address) {
      if (this.$refs.gpuRegistration) this.$refs.gpuRegistration.open(address)
    },
    openPartition (operation, device) {
      if (this.$refs.gpuPartitions) this.$refs.gpuPartitions.open(operation, device)
    },
    openUsage (device) {
      this.usageDevice = device
      this.loadUsage()
    },
    async loadCapabilities () {
      const hostid = this.hostScope
      if (!hostid || !this.canReadCapabilities) return
      const request = ++this.capabilityRequest
      try {
        const result = await getAPI('getHostGpuCapabilities', { hostid }, { preserveOnFailure: true })
        if (request === this.capabilityRequest) {
          this.hostCapabilities = JSON.parse(result.gethostgpucapabilitiesresponse.hostgpucapabilities.capabilities)
        }
      } catch {
        if (request === this.capabilityRequest) this.hostCapabilities = {}
      }
    },
    async loadUsage () {
      const hostid = this.hostScope
      if (!hostid || !this.canReadUsage || this.usageLoading) return
      const request = ++this.usageRequest
      this.usageLoading = true
      try {
        const result = await getAPI('getHostGpuUsage', { hostid }, { preserveOnFailure: true })
        if (request === this.usageRequest) {
          this.hostUsage = JSON.parse(result.gethostgpuusageresponse.hostgpuusage.usage).devices || {}
          this.usageFailed = false
        }
      } catch {
        if (request === this.usageRequest) this.usageFailed = true
      } finally {
        if (request === this.usageRequest) this.usageLoading = false
      }
    },
    refresh (skipDevicesTab = false) {
      const summary = this.$refs.summaryTab || this.$refs.summaryTabSimple
      if (summary?.refresh) summary.refresh()
      if (!skipDevicesTab && this.$refs.devicesTab?.refresh) this.$refs.devicesTab.refresh()
      if (this.$refs.gpuRegistration) this.$refs.gpuRegistration.invalidatePreview()
      this.loadCapabilities()
      this.loadUsage()
      this.$emit('refresh')
    }
  }
}
</script>

<style scoped>
.host-gpu-layout {
  min-width: 0;
}
</style>
