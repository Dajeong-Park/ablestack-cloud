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
  <ResourceCreateWizard
    v-model:step="step"
    :title="$t('label.import.workspace.image')"
    :stages="stages"
    :blocked="blocked"
    :busy="submitting || inspecting"
    :validate-step="validateStep"
    summary-title-key="label.vmware.import.summary"
    split-scroll
    @close="$emit('close')">
    <div class="image-import-stage" :class="{ 'image-import-stage--rbd': rbd && step === 2 }" :data-wizard-step="step">
      <a-form v-if="step === 1" layout="vertical">
        <h2 class="resource-create-section-title">{{ $t('label.image.import.source') }}</h2>
        <a-form-item :label="$t('label.migration.source.provider')" required>
          <a-radio-group class="image-import-source-type" :value="mode" @change="changeMode($event.target.value)">
            <a-radio-button v-for="source in modes" :key="source" :value="source">{{ $t('label.image.import.' + source) }}</a-radio-button>
          </a-radio-group>
        </a-form-item>
        <a-alert :message="$t('message.image.import.source.' + mode)" show-icon />
        <section class="image-import-section">
          <h2 class="resource-create-section-title">{{ $t('label.image.import.location') }}</h2>
          <a-form-item v-if="!local" :label="$t(rbd ? 'label.image.import.rbd.scope' : 'label.image.import.shared.scope')" required>
            <a-radio-group :value="scope" @change="changeScope($event.target.value)">
              <a-radio value="cluster">{{ $t('label.clusterid') }}</a-radio>
              <a-radio v-if="!rbd || zoneRbdPools.length" value="zone">{{ $t('label.zoneid') }}</a-radio>
            </a-radio-group>
          </a-form-item>
          <div v-for="(row, index) in fields" :key="index" class="image-import-grid" :class="{ 'image-import-grid--lower': index > 0 }">
            <a-form-item v-for="field in row" :key="field.key" :label="$t(field.label)" :html-for="'image-import-' + field.key" required>
              <a-select
                :id="'image-import-' + field.key"
                :value="selection[field.key]"
                :options="fieldOptions(field.key).map(resource => ({ label: resource.name, value: resource.id }))"
                :loading="fieldLoading(field.key)"
                :disabled="fieldDisabled(field.key)"
                :placeholder="$t(field.label)"
                show-search
                option-filter-prop="label"
                @change="select(field.key, $event)" />
              <div v-if="lookups[field.key] && !optionRequests[field.key] && !options[field.key].length" class="image-import-choice-note">
                <template v-if="optionErrors[field.key]">
                  <span role="status">{{ $t('error.fetching.data') }}</span>
                  <a-button type="link" size="small" @click="loadOptions(field.key)">{{ $t('label.retry') }}</a-button>
                </template>
                <span v-else role="status">{{ $t(field.key === 'pool' ? 'message.image.import.no.pool' : 'message.image.import.no.options') }}</span>
              </div>
            </a-form-item>
          </div>
          <p v-if="zoneScope" class="image-import-choice-note">{{ $t('message.image.import.zone.cluster') }}</p>
          <a-alert
            v-if="rbd && rbdCatalogError"
            show-icon
            type="error"
            :message="$t('message.image.import.rbd.unavailable')">
            <template #action><a-button size="small" @click="loadRbdPools">{{ $t('label.retry') }}</a-button></template>
          </a-alert>
          <a-alert
            v-else-if="rbd && rbdCatalogZone === selection.zone && (!rbdPools.length || (cluster && !eligibleRbdPools.length))"
            show-icon
            type="info"
            :message="$t('message.image.import.rbd.no.pool')" />
        </section>
      </a-form>
      <section v-else-if="step === 2 && !rbd">
        <h2 class="resource-create-section-title">{{ $t('label.image.import.check') }}</h2>
        <a-form layout="vertical">
          <a-form-item :label="$t('label.image.import.file')" html-for="image-import-path" required>
            <div class="image-import-file">
              <a-input
                id="image-import-path"
                :value="path"
                :placeholder="$t('label.image.import.file.placeholder')"
                @update:value="changePath"
                @press-enter="inspectImage" />
              <a-button :loading="inspecting" :disabled="!path.trim()" @click="inspectImage">{{ $t('label.image.import.check') }}</a-button>
            </div>
          </a-form-item>
          <p class="image-import-choice-note">{{ $t('message.image.import.file.hint', [pool?.name]) }}</p>
          <a-alert v-if="inspectionError" :message="$t(inspectionError)" type="error" show-icon />
          <div v-if="image" class="image-import-section">
            <h2 class="resource-create-section-title">{{ $t('label.image.import.checked') }}</h2>
            <a-descriptions bordered size="small" :column="1">
              <a-descriptions-item :label="$t('label.image.import.file')">{{ image.path }}</a-descriptions-item>
              <a-descriptions-item :label="$t('label.format')"><a-tag>{{ image.format }}</a-tag></a-descriptions-item>
              <a-descriptions-item :label="$t('label.image.import.virtual.size')">{{ imageSize }}</a-descriptions-item>
              <a-descriptions-item :label="$t('label.storagepool')">{{ pool?.name }}</a-descriptions-item>
            </a-descriptions>
          </div>
        </a-form>
      </section>
      <RbdRootImagePicker
        v-if="rbd && pool"
        v-show="step === 2"
        :key="pool.id"
        ref="rbd"
        :pool-id="pool.id"
        :active="step === 2"
        :image="image"
        @candidate="selectRbdCandidate"
        @confirmed="image = $event" />
      <ImportUnmanagedInstance
        v-if="image && cluster && pool"
        v-show="step >= 3"
        ref="configuration"
        wizard
        :wizard-stage="step"
        :wizard-context="configurationContext"
        :wizard-image="image"
        workspace-operation="image"
        :resource="resource"
        :cluster="cluster"
        :host="host || emptyTarget"
        :pool="pool"
        :importsource="rbd ? 'shared' : mode"
        :zoneid="selection.zone"
        hypervisor="kvm"
        :sourceidentity="image.details.SOURCE_IDENTITY"
        :diskpath="image.path"
        :is-open="true"
        @review-changed="review = $event"
        @loading-changed="submitting = $event"
        @management-pending="submissionPending = $event"
        @source-changed="rbdSourceChanged"
        @workspace-changed="$emit('workspace-changed')"
        @submitted="$emit('submitted', $event)" />
    </div>
    <template #summary>
      <aside class="kubernetes-create-summary image-import-summary" :aria-label="$t('label.vmware.import.summary')" tabindex="0">
        <h2 class="resource-create-section-title">{{ $t('label.vmware.import.summary') }}</h2>
        <dl v-for="group in summary" :key="group.title">
          <dt>{{ $t(group.title) }}</dt>
          <dd v-for="[label, value] in group.fields" :key="label">
            <span>{{ $t(label) }}</span>
            <strong>{{ value || $t('label.vmware.import.unselected') }}</strong>
          </dd>
        </dl>
      </aside>
    </template>
    <template #submit>
      <a-button type="primary" :disabled="submissionPending" :loading="submitting" @click="$refs.configuration?.handleSubmit()">{{ $t('label.vmware.import.start') }}</a-button>
    </template>
  </ResourceCreateWizard>
</template>

<script>
import { getAPI } from '@/api'
import ResourceCreateWizard from '@/views/compute/wizard/ResourceCreateWizard.vue'
import ImportUnmanagedInstance from './ImportUnmanagedInstance.vue'
import RbdRootImagePicker from './RbdRootImagePicker.vue'

const stageLabels = [
  'label.image.import.source', 'label.image.import.check', 'label.vmware.import.basic',
  'label.vmware.import.compute.storage', 'label.network', 'label.vmware.import.review'
]
const optionKeys = ['zone', 'pod', 'cluster', 'host', 'pool']
const fields = {
  zone: 'label.zoneid', pod: 'label.podid', cluster: 'label.clusterid', host: 'label.hostname', pool: 'label.storagepool'
}
const optionCatalog = {
  zone: ['listZones', 'listzonesresponse', 'zone'],
  pod: ['listPods', 'listpodsresponse', 'pod'],
  cluster: ['listClusters', 'listclustersresponse', 'cluster'],
  host: ['listHosts', 'listhostsresponse', 'host'],
  pool: ['listStoragePools', 'liststoragepoolsresponse', 'storagepool']
}
const fileStorage = new Set(['filesystem', 'sharedmountpoint', 'networkfilesystem'])
const emptyTarget = Object.freeze({})

export default {
  name: 'StorageImageImportWizard',
  components: { ImportUnmanagedInstance, RbdRootImagePicker, ResourceCreateWizard },
  props: { modes: { type: Array, required: true }, initialZone: String },
  emits: ['close', 'submitted', 'workspace-changed'],
  data () {
    return {
      step: 1,
      stages: stageLabels.map((label, i) => ({ id: i + 1, label })),
      mode: this.modes[0],
      scope: 'cluster',
      selection: {},
      options: Object.fromEntries(optionKeys.map(key => [key, []])),
      optionRequests: {},
      optionErrors: {},
      path: '',
      image: null,
      inspection: null,
      inspectionError: '',
      review: [],
      submitting: false,
      submissionPending: false,
      rbdCandidate: null,
      rbdPools: [],
      rbdCatalogZone: null,
      rbdCatalogRequest: null,
      rbdCatalogError: false,
      emptyTarget
    }
  },
  computed: {
    local () { return this.mode === 'local' },
    rbd () { return this.mode === 'rbd' },
    zoneRbdPools () { return this.rbdPools.filter(item => item.scope?.toUpperCase() === 'ZONE') },
    eligibleRbdPools () {
      return this.zoneScope
        ? this.zoneRbdPools
        : this.rbdPools.filter(item => item.scope?.toUpperCase() === 'CLUSTER' && item.clusterid === this.selection.cluster)
    },
    zoneScope () { return !this.local && this.scope === 'zone' },
    lookups () {
      const { zone, pod, cluster, host } = this.selection
      return {
        zone: { showicon: true },
        pod: zone && !this.zoneScope ? { zoneid: zone } : null,
        cluster: zone && (pod || this.zoneScope)
          ? { zoneid: zone, podid: this.zoneScope ? undefined : pod, hypervisor: 'KVM', allocationstate: 'Enabled' }
          : null,
        host: this.local && cluster ? { clusterid: cluster, type: 'Routing', state: 'Up' } : null,
        pool: !this.rbd && (this.local ? host : this.zoneScope ? zone : cluster)
          ? {
            zoneid: zone,
            podid: this.zoneScope ? undefined : pod,
            clusterid: this.zoneScope ? undefined : cluster,
            hostid: this.local ? host : undefined,
            scope: this.local ? 'host' : this.scope
          }
          : null
      }
    },
    fields () {
      const entry = key => ({ key, label: key === 'cluster' && this.zoneScope ? 'label.image.import.target.cluster' : fields[key] })
      return [
        (this.zoneScope ? ['zone', 'cluster'] : ['zone', 'pod', 'cluster']).map(entry),
        (this.local ? ['host', 'pool'] : ['pool']).map(entry)
      ]
    },
    cluster () { return this.selectedResource('cluster') },
    host () { return this.local ? this.selectedResource('host') : null },
    pool () { return this.selectedResource('pool') },
    scopeReady () { return this.selection.zone && this.cluster && this.pool && (!this.local || this.host) },
    blocked () {
      if (this.step === 1) return !this.scopeReady
      return this.step === 2 && !this.image
    },
    inspecting () { return Boolean(this.inspection) },
    imageSize () { return this.image ? this.$bytesToHumanReadableSize(this.image.virtualsize) : '' },
    resource () {
      if (!this.image) return emptyTarget
      const name = this.rbd ? (this.image.name || this.image.path) : this.image.path.split('/').pop().replace(/\.(qcow2|raw)$/i, '')
      return { name }
    },
    targetPath () {
      return ['zone', 'pod', 'cluster', 'host'].map(key => this.selectedResource(key)?.name).filter(Boolean).join(' / ')
    },
    configurationContext () { return { target: this.targetPath } },
    summary () {
      const value = label => this.review.find(field => field.label === label)?.value
      return [
        {
          title: 'label.vmware.import.source.group',
          fields: [
            ['label.migration.source.provider', this.$t('label.image.import.' + this.mode)],
            ['label.storagepool', this.pool?.name],
            [this.rbd ? 'label.image.import.rbd.image' : 'label.image.import.file', this.image?.path || this.rbdCandidate?.name],
            ['label.format', this.image?.format],
            ['label.image.import.virtual.size', this.imageSize]
          ]
        },
        {
          title: 'label.vmware.import.target',
          fields: [
            ['label.image.import.location', this.targetPath],
            ...['label.displayname', 'label.compute.offerings', 'label.network'].map(label => [label, value(label)])
          ]
        }
      ]
    }
  },
  created () { this.loadOptions('zone') },
  beforeUnmount () {
    this.optionRequests = {}
    this.rbdCatalogRequest = null
    this.inspection = null
  },
  methods: {
    fieldOptions (key) {
      return this.rbd && key === 'pool' ? this.eligibleRbdPools : this.options[key]
    },
    fieldLoading (key) {
      return this.rbd && key === 'pool' ? Boolean(this.rbdCatalogRequest) : Boolean(this.optionRequests[key])
    },
    fieldDisabled (key) {
      if (this.rbd && key === 'pool') return this.fieldLoading(key) || !this.eligibleRbdPools.length
      return !this.lookups[key] || this.fieldLoading(key)
    },
    selectedResource (key) {
      return this.fieldOptions(key).find(item => item.id === this.selection[key])
    },
    async loadRbdPools () {
      const zoneid = this.selection.zone
      if (!zoneid || this.rbdCatalogZone === zoneid || this.rbdCatalogRequest) return
      const token = Symbol('Ceph RBD pools')
      this.rbdCatalogRequest = token
      this.rbdCatalogError = false
      try {
        const { liststoragepoolsresponse: result } = await getAPI('listStoragePools', {
          zoneid, listall: true, page: 1, pagesize: 500
        }, { preserveOnFailure: true })
        if (this.rbdCatalogRequest !== token) return
        this.rbdPools = (result?.storagepool || []).filter(item =>
          item.type?.toUpperCase() === 'RBD' && item.state === 'Up' &&
          (!item.hypervisor || item.hypervisor.toUpperCase() === 'KVM'))
        this.rbdCatalogZone = zoneid
      } catch (_) {
        if (this.rbdCatalogRequest === token) this.rbdCatalogError = true
      } finally {
        if (this.rbdCatalogRequest === token) this.rbdCatalogRequest = null
      }
    },
    acceptOption (key, item) {
      if (key === 'host') return item.resourcestate === 'Enabled'
      if (key === 'pool') return item.state === 'Up' && fileStorage.has(item.type?.toLowerCase())
      return true
    },
    async loadOptions (key) {
      const params = this.lookups[key]
      if (!params || this.optionRequests[key]) return
      const [command, response, list] = optionCatalog[key]
      const request = Symbol(key)
      this.optionRequests[key] = request
      this.optionErrors[key] = false
      try {
        const body = await getAPI(command, { ...params, listall: true, page: 1, pagesize: 500 })
        if (this.optionRequests[key] !== request) return
        this.options[key] = (body[response]?.[list] || []).filter(item => this.acceptOption(key, item))
        if (key === 'zone' && this.options.zone.length && !this.selection.zone) {
          this.select('zone', this.options.zone.find(zone => zone.id === this.initialZone)?.id || this.options.zone[0].id)
        }
      } catch (_) {
        if (this.optionRequests[key] === request) this.optionErrors[key] = true
      } finally {
        if (this.optionRequests[key] === request) delete this.optionRequests[key]
      }
    },
    clearAfter (key) {
      for (const name of optionKeys.slice(optionKeys.indexOf(key) + 1)) {
        delete this.selection[name]
        delete this.optionRequests[name]
        delete this.optionErrors[name]
        this.options[name] = []
      }
      this.path = ''
      this.clearInspection()
    },
    select (key, value) {
      if (this.selection[key] === value) return
      this.selection[key] = value
      if (key === 'zone' && this.rbd) {
        this.scope = 'cluster'
        this.rbdCatalogZone = this.rbdCatalogRequest = null
        this.rbdPools = []
        this.loadRbdPools()
      }
      if (key === 'cluster' && this.zoneScope) {
        if (this.rbd && this.$refs.rbd) this.$refs.rbd.invalidate('')
        return
      }
      this.clearAfter(key)
      this.loadAfter(key)
    },
    loadAfter (key) {
      if (key === 'zone') {
        if (this.zoneScope) {
          this.loadOptions('cluster')
          this.loadOptions('pool')
        } else this.loadOptions('pod')
      } else if (key === 'pod') this.loadOptions('cluster')
      else if (key === 'cluster') this.loadOptions(this.local ? 'host' : 'pool')
      else if (key === 'host') this.loadOptions('pool')
    },
    changeMode (mode) {
      this.mode = mode
      if (this.rbd) {
        this.scope = 'cluster'
        this.loadRbdPools()
      }
      this.clearAfter('zone')
      this.loadAfter('zone')
    },
    changeScope (scope) {
      this.scope = scope
      this.clearAfter('zone')
      this.loadAfter('zone')
    },
    selectRbdCandidate (candidate) {
      this.rbdCandidate = candidate
      this.image = null
      this.submissionPending = false
      this.review = []
    },
    rbdSourceChanged (message) {
      if (!this.rbd) return
      if (this.$refs.rbd) this.$refs.rbd.invalidate(message)
      this.step = 2
    },
    clearInspection () {
      this.rbdCandidate = null
      this.submissionPending = false
      this.inspection = null
      this.image = null
      this.inspectionError = ''
      this.review = []
    },
    changePath (path) {
      const changed = path.trim() !== this.path.trim()
      this.path = path
      if (changed) this.clearInspection()
    },
    async inspectImage () {
      const path = this.path.trim()
      if (!path || !this.pool || this.inspection || this.image) return
      const request = Symbol('image')
      this.inspection = request
      this.inspectionError = ''
      try {
        const result = await getAPI('listVolumesForImport', { storageid: this.pool.id, path })
        if (this.inspection !== request) return
        const files = result.listvolumesforimportresponse?.volumeforimport || []
        if (!files.length) {
          this.inspectionError = 'message.image.import.file.missing'
          return
        }
        const [file] = files
        const format = file.format?.toUpperCase()
        if (!fileStorage.has(file.storagetype?.toLowerCase()) || !['QCOW2', 'RAW'].includes(format)) {
          this.inspectionError = 'message.image.import.format.unsupported'
          return
        }
        if (files.length !== 1 || !file.path || !file.details?.SOURCE_IDENTITY) {
          this.inspectionError = 'message.image.import.file.unverified'
          return
        }
        this.image = { ...file, format }
      } catch (error) {
        if (this.inspection !== request) return
        const response = Object.values(error.response?.data || {}).find(value => value?.errortext)
        const detail = response?.errortext || ''
        if (/can't find volume|not found in libvirt pool|no such file/i.test(detail)) {
          this.inspectionError = 'message.image.import.file.missing'
        } else if (/unsupported disk format/i.test(detail)) {
          this.inspectionError = 'message.image.import.format.unsupported'
        } else {
          this.inspectionError = 'message.image.import.file.unverified'
        }
      } finally {
        if (this.inspection === request) this.inspection = null
      }
    },
    validateStep (step) {
      if (step === 1) return this.scopeReady ? '' : 'message.image.import.no.options'
      if (step === 2) return this.image ? '' : 'message.image.import.check.required'
      return this.$refs.configuration?.validateWizardStage(step) || ''
    }
  }
}
</script>

<style scoped>
.image-import-stage h2 { margin-bottom: 16px; }
.image-import-stage--rbd { height: 100%; }
.image-import-section { border-top: 1px solid var(--ui-border); margin-top: 18px; padding-top: 20px; }
.image-import-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); column-gap: 14px; }
.image-import-grid--lower { grid-template-columns: repeat(2, minmax(0, 1fr)); }
.image-import-file { display: grid; grid-template-columns: minmax(0, 1fr) auto; gap: 8px; }
.image-import-choice-note { color: var(--ui-text-secondary); margin-block: 6px 12px; overflow-wrap: anywhere; }
.image-import-summary dl { margin: 0 0 15px; }
.image-import-summary dl + dl { padding-top: 14px; border-top: 1px solid var(--ui-border); }
.image-import-summary dt { margin-bottom: 10px; color: var(--ui-text-primary); font-weight: 600; }
.image-import-summary dd { margin: 0 0 10px; line-height: 1.45; }
.image-import-summary dd span { display: block; color: var(--ui-text-secondary); font-size: 12px; }
.image-import-summary dd strong { font-weight: 550; color: var(--ui-text-primary); overflow-wrap: anywhere; }
@media (max-width: 765px) {
  .image-import-grid { grid-template-columns: 1fr; }
  .image-import-summary h2 { display: none; }
}
@media (max-width: 480px) {
  .image-import-file { grid-template-columns: 1fr; }
  .image-import-file .ant-btn { justify-self: start; }
}
</style>
