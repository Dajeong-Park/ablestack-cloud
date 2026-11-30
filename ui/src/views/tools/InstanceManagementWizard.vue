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
  <MigrationImportWizard
    v-if="modes.length"
    provider="kvm"
    kvm-source="unmanaged"
    :management-modes="modes"
    workspace-operation="manage-vm"
    :zone-id="zoneId"
    :pod-id="podId"
    :cluster-id="clusterId"
    :zones="zones"
    :pods="pods"
    :clusters="clusters"
    :cluster="cluster"
    :option-loading="loading"
    :location-error="locationError"
    @zone-change="selectZone"
    @pod-change="selectPod"
    @cluster-change="clusterId = $event"
    @retry-location="loadLocation(locationError)"
    @close="$emit('close')"
    @submitted="$emit('submitted', $event)"
    @workspace-changed="$emit('workspace-changed')" />
</template>

<script>
import { markRaw } from 'vue'
import { getAPI } from '@/api'
import MigrationImportWizard from './MigrationImportWizard.vue'

const locations = {
  zones: ['listZones', 'zone'],
  pods: ['listPods', 'pod'],
  clusters: ['listClusters', 'cluster']
}

export default {
  name: 'InstanceManagementWizard',
  components: { MigrationImportWizard },
  props: {
    initialLocation: { type: Object, default: () => ({}) },
    canRelease: Boolean,
    canAdopt: Boolean
  },
  emits: ['close', 'submitted', 'workspace-changed'],
  data () {
    return {
      zoneId: undefined,
      podId: undefined,
      clusterId: undefined,
      zones: [],
      pods: [],
      clusters: [],
      requests: {},
      locationError: ''
    }
  },
  computed: {
    modes () {
      return [...(this.canRelease ? ['release'] : []), ...(this.canAdopt ? ['adopt'] : [])]
    },
    cluster () { return this.clusters.find(option => option.value === this.clusterId)?.record || {} },
    loading () { return Object.fromEntries(Object.keys(locations).map(key => [key, !!this.requests[key]])) }
  },
  created () {
    this.loadLocation('zones')
  },
  beforeUnmount () {
    this.requests = {}
  },
  methods: {
    selectZone (id, initial = false) {
      this.zoneId = id
      this.podId = undefined
      this.clusterId = undefined
      this.pods = []
      this.clusters = []
      delete this.requests.pods
      delete this.requests.clusters
      return this.loadLocation('pods', initial)
    },
    selectPod (id) {
      this.podId = id
      this.clusterId = undefined
      this.clusters = []
      delete this.requests.clusters
      return this.loadLocation('clusters')
    },
    async loadLocation (key, initial = key === 'zones') {
      if (!key || this.requests[key]) return
      this.locationError = ''
      const request = markRaw({})
      this.requests[key] = request
      const [command, field] = locations[key]
      const params = key === 'zones' ? { showicon: false } : { zoneid: this.zoneId }
      if (key === 'clusters') Object.assign(params, { podid: this.podId, hypervisor: 'KVM' })
      try {
        const response = await getAPI(command, params, { preserveOnFailure: true })
        if (this.requests[key] !== request) return
        this[key] = (response[command.toLowerCase() + 'response']?.[field] || [])
          .map(record => ({ value: record.id, label: record.name, record }))
        if (key === 'zones') {
          const preferred = this[key].find(option => option.value === this.initialLocation.zoneid)
          const zone = preferred || (this[key].length === 1 ? this[key][0] : undefined)
          if (zone) await this.selectZone(zone.value, initial)
        } else if (key === 'pods' && initial) {
          const preferred = this[key].find(option => option.value === this.initialLocation.podid)
          const pod = preferred || (this[key].length === 1 ? this[key][0] : undefined)
          if (pod) await this.selectPod(pod.value)
        }
      } catch (_) {
        if (this.requests[key] === request) this.locationError = key
      } finally {
        if (this.requests[key] === request) delete this.requests[key]
      }
    }
  }
}
</script>
