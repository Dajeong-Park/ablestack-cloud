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
    :title="$t('label.import.workspace.volume')"
    :stages="stages"
    :blocked="managed || !ready(step)"
    :busy="submitting || checkingStatus"
    :validate-step="validateStep"
    summary-title-key="label.vmware.import.summary"
    split-scroll
    @close="$emit('close')">
    <div class="volume-wizard" :class="{ 'volume-wizard--table': tableStage }" :data-volume-step="step">
      <section v-if="step === 1">
        <div class="volume-heading">
          <h2 class="resource-create-section-title">{{ $t(managed ? 'label.managed.volumes' : 'label.image.import.source') }}</h2>
          <a-button v-if="canManage && canImport" type="link" @click="managed = !managed">
            {{ $t(managed ? 'label.volume.wizard.back.import' : 'label.volume.wizard.view.managed') }}
          </a-button>
        </div>
        <a-form layout="vertical">
          <a-form-item :label="$t('label.migration.source.provider')" required>
            <a-radio-group :value="mode" @change="changeMode($event.target.value)">
              <a-radio-button value="local">{{ $t('label.image.import.local') }}</a-radio-button>
              <a-radio-button value="shared">{{ $t('label.image.import.shared') }}</a-radio-button>
            </a-radio-group>
          </a-form-item>
          <a-alert v-if="!managed" :message="$t('message.volume.wizard.source.' + mode)" show-icon />
          <section class="volume-section">
            <h2 class="resource-create-section-title">{{ $t('label.volume.wizard.pool.location') }}</h2>
            <a-form-item v-if="!local" :label="$t('label.image.import.shared.scope')" required>
              <a-radio-group :value="scope" @change="changeScope($event.target.value)">
                <a-radio value="cluster">{{ $t('label.clusterid') }}</a-radio>
                <a-radio value="zone">{{ $t('label.zoneid') }}</a-radio>
              </a-radio-group>
            </a-form-item>
            <div v-for="(keys, index) in locationRows" :key="index" class="volume-grid" :class="{ 'volume-grid--lower': index > 0 }">
              <a-form-item v-for="key in keys" :key="key" :label="$t(locationLabels[key])" :html-for="'volume-wizard-' + key" required>
                <a-select
                  :id="'volume-wizard-' + key"
                  :value="location[key]"
                  :options="catalog[key].map(item => ({ label: item.name, value: item.id }))"
                  :placeholder="$t(locationLabels[key])"
                  :loading="Boolean(locationRequests[key])"
                  :disabled="!lookups[key] || !!locationRequests[key]"
                  show-search
                  option-filter-prop="label"
                  @change="selectLocation(key, $event)" />
                <div v-if="lookups[key] && !locationRequests[key] && !catalog[key].length" class="volume-hint" role="status">
                  <template v-if="locationErrors[key]">
                    {{ $t('error.fetching.data') }}
                    <a-button type="link" size="small" @click="loadLocation(key)">{{ $t('label.retry') }}</a-button>
                  </template>
                  <template v-else>{{ $t(key === 'pool' ? 'message.volume.wizard.no.pool' : 'message.image.import.no.options') }}</template>
                </div>
              </a-form-item>
            </div>
            <p v-if="zoneScope" class="volume-hint">{{ $t('message.volume.wizard.zone.shared') }}</p>
          </section>
        </a-form>
        <ManageVolumes v-if="managed && pool" :key="pool.id" :fixed-managed-pool="pool" embedded workspace @workspace-changed="$emit('workspace-changed')" />
      </section>

      <section v-else-if="step === 2" class="volume-table-step">
        <div class="volume-heading volume-heading--inventory">
          <h2 class="resource-create-section-title">{{ $t('label.unmanaged.volumes') }}</h2>
          <div class="volume-tools">
            <a-button :loading="loadingInventory" @click="loadInventory(true)"><template #icon><ReloadOutlined /></template>{{ $t('label.refresh') }}</a-button>
            <a-input-search
              v-model:value="searchInput"
              :aria-label="$t('label.volume.wizard.search')"
              :placeholder="$t('label.volume.wizard.search')"
              allow-clear
              @search="search"
              @change="event => { if (!event.target.value && keyword) search('') }" />
          </div>
        </div>
        <a-alert v-if="inventoryError" type="error" show-icon :message="$t('message.volume.wizard.inventory.failed')" class="volume-feedback" />
        <div class="volume-inventory">
          <MoldListTable
            :columns="volumeColumns"
            :data-source="visibleVolumes"
            row-key="path"
            :row-selection="volumeSelection"
            :multiple="false"
            :pagination="false"
            :loading="loadingInventory"
            viewport-scroll
            @selection-change="selectVolume">
            <template #bodyCell="{ column, record }">
              <a-tag v-if="column.key === 'format'">{{ format(record) }}</a-tag>
              <TableOverflowText v-else :text="column.key === 'path' ? record.path : size(record[column.key])" />
            </template>
            <template #emptyText><Empty :description="$t(keyword ? 'message.vmware.import.search.empty' : 'message.volume.wizard.inventory.empty')" /></template>
          </MoldListTable>
          <MoldListPagination class="volume-pagination" :page="page" :page-size="pageSize" :total="volumes.length" :loading="loadingInventory" @change="changePage" />
        </div>
      </section>

      <section v-else-if="step === 3">
        <h2 class="resource-create-section-title">{{ $t('label.vmware.import.basic') }}</h2>
        <a-form layout="vertical">
          <a-form-item :label="$t('label.volumename')" html-for="volume-wizard-name" required>
            <a-input id="volume-wizard-name" v-model:value="name" :placeholder="$t('label.volumename')" />
          </a-form-item>
          <section class="volume-section">
            <h2 class="resource-create-section-title">{{ $t('label.vmware.import.ownership') }}</h2>
            <a-form-item :label="$t('label.accounttype')" required>
              <a-radio-group :value="ownerType" @change="changeOwnerType($event.target.value)">
                <a-radio-button value="current">{{ $t('label.current.account') }}</a-radio-button>
                <a-radio-button value="account">{{ $t('label.account') }}</a-radio-button>
                <a-radio-button value="project">{{ $t('label.project') }}</a-radio-button>
              </a-radio-group>
            </a-form-item>
            <div v-if="ownerType !== 'current'" class="volume-grid volume-grid--lower">
              <a-form-item :label="$t('label.domain')" required>
                <InfiniteScrollSelect
                  :value="domain"
                  api="listDomains"
                  :api-params="domainsQuery"
                  resource-type="domain"
                  option-value-key="id"
                  option-label-key="path"
                  default-icon="block-outlined"
                  allow-clear
                  @change-option-value="selectDomain" />
              </a-form-item>
              <a-form-item :label="$t(ownerType === 'account' ? 'label.account' : 'label.project')" required>
                <InfiniteScrollSelect
                  :key="ownerType + ':' + domain"
                  :value="owner"
                  :api="ownerType === 'account' ? 'listAccounts' : 'listProjects'"
                  :api-params="ownersQuery"
                  :resource-type="ownerType"
                  :option-value-key="ownerType === 'account' ? 'name' : 'id'"
                  option-label-key="name"
                  :default-icon="ownerType === 'account' ? 'team-outlined' : 'project-outlined'"
                  :disabled="!domain"
                  allow-clear
                  @change-option-value="selectOwner"
                  @change-option="describeOwner" />
              </a-form-item>
            </div>
          </section>
        </a-form>
      </section>

      <section v-else-if="step === 4" class="volume-table-step">
        <div class="volume-heading volume-heading--inventory">
          <h2 class="resource-create-section-title">{{ $t('label.diskoffering') }}</h2>
          <div class="volume-tools">
            <a-input-search v-model:value="offeringSearch" :aria-label="$t('label.search')" :placeholder="$t('label.search')" allow-clear @change="offeringPage = 1" />
          </div>
        </div>
        <a-alert show-icon :message="$t('message.volume.wizard.offering')" class="volume-feedback" />
        <a-alert v-if="offeringError" type="error" show-icon :message="$t('error.fetching.data')" class="volume-feedback">
          <template #action><a-button size="small" @click="loadOfferings()">{{ $t('label.retry') }}</a-button></template>
        </a-alert>
        <div class="volume-offerings">
          <MoldListTable
            :columns="offeringColumns"
            :data-source="visibleOfferings"
            :row-selection="offeringSelection"
            row-key="id"
            :multiple="false"
            :pagination="false"
            :loading="Boolean(offeringRequest)"
            viewport-scroll
            @selection-change="selectOffering">
            <template #bodyCell="{ column, record }">
              <TableOverflowText :text="offeringText(column.key, record)" />
            </template>
            <template #emptyText><Empty :description="$t('message.volume.wizard.no.offering')" /></template>
          </MoldListTable>
          <MoldListPagination class="volume-pagination" :page="offeringPage" :page-size="offeringPageSize" :total="matchingOfferings.length" :loading="Boolean(offeringRequest)" @change="changeOfferingPage" />
        </div>
      </section>

      <section v-else @keydown.ctrl.enter.prevent="submit" @keydown.meta.enter.prevent="submit">
        <h2 class="resource-create-section-title">{{ $t('label.volume.wizard.review') }}</h2>
        <a-alert type="info" show-icon :message="$t('message.volume.wizard.review')" class="volume-feedback" />
        <a-alert v-if="submissionError" type="error" show-icon :message="$t(submissionError)" class="volume-feedback">
          <template v-if="pendingJob" #action><a-button size="small" :loading="checkingStatus" @click="checkSubmission">{{ $t('label.tags.retry.status') }}</a-button></template>
        </a-alert>
        <a-descriptions bordered size="small" :column="1">
          <a-descriptions-item v-for="[label, value] in review" :key="label" :label="$t(label)">{{ value }}</a-descriptions-item>
        </a-descriptions>
      </section>

      <div v-if="tableStage" class="volume-source-footer">
        <template v-if="step === 2">
          <a-alert v-if="inspectionError" class="volume-feedback" type="error" show-icon :message="$t(inspectionError)" />
          <div class="volume-heading volume-check">
            <TableOverflowText :text="candidate?.path || $t('message.volume.wizard.select.volume')" />
            <a-button :disabled="!candidate || !!confirmed || loadingInventory" :loading="!!inspectionRequest" @click="inspect">
              {{ $t(confirmed ? 'label.volume.wizard.checked' : 'label.volume.wizard.check') }}
            </a-button>
          </div>
        </template>
        <a-descriptions class="volume-source-details" bordered size="small" :column="1">
          <a-descriptions-item :label="$t('label.path')"><TableOverflowText :text="confirmed?.path || '—'" /></a-descriptions-item>
          <a-descriptions-item :label="$t('label.volume.wizard.format.size')">
            {{ confirmed ? format(confirmed) + ' · ' + size(confirmed.virtualsize) : '—' }}
          </a-descriptions-item>
          <a-descriptions-item :label="$t('label.storagepool')"><TableOverflowText :text="pool?.name || '—'" /></a-descriptions-item>
        </a-descriptions>
      </div>
    </div>
    <template #summary>
      <aside class="kubernetes-create-summary volume-summary" :aria-label="$t('label.vmware.import.summary')" tabindex="0">
        <h2 class="resource-create-section-title">{{ $t('label.vmware.import.summary') }}</h2>
        <dl v-for="group in summary" :key="group.title">
          <dt>{{ $t(group.title) }}</dt>
          <dd v-for="[label, value] in group.items" :key="label">
            <span>{{ $t(label) }}</span>
            <strong>{{ value || $t('label.vmware.import.unselected') }}</strong>
          </dd>
        </dl>
      </aside>
    </template>
    <template #submit>
      <a-button type="primary" :disabled="!ready(5) || !!pendingJob" :loading="submitting" @click="submit">
        {{ $t('label.vmware.import.start') }}
      </a-button>
    </template>
  </ResourceCreateWizard>
</template>

<script>
import { ReloadOutlined } from '@ant-design/icons-vue'
import { Empty } from 'ant-design-vue'
import { getAPI, postAPI } from '@/api'
import InfiniteScrollSelect from '@/components/widgets/InfiniteScrollSelect.vue'
import MoldListPagination from '@/components/view/MoldListPagination.vue'
import MoldListTable from '@/components/view/MoldListTable.vue'
import TableOverflowText from '@/components/view/TableOverflowText.vue'
import { importWorkspaceRequest } from '@/utils/importWorkspaceRequest'
import ResourceCreateWizard from '@/views/compute/wizard/ResourceCreateWizard.vue'
import ManageVolumes from './ManageVolumes.vue'

const stages = [
  'label.image.import.source', 'label.volume.wizard.select.check', 'label.vmware.import.basic',
  'label.diskoffering', 'label.vmware.import.review'
].map((label, index) => ({ id: index + 1, label }))
const locationLabels = {
  zone: 'label.zoneid', pod: 'label.podid', cluster: 'label.clusterid', host: 'label.hostname', pool: 'label.storagepool'
}
const sources = {
  zone: ['listZones', 'zone'],
  pod: ['listPods', 'pod'],
  cluster: ['listClusters', 'cluster'],
  host: ['listHosts', 'host'],
  pool: ['listStoragePools', 'storagepool']
}
const locationKeys = Object.keys(sources)
const filePools = new Set(['filesystem', 'sharedmountpoint', 'networkfilesystem'])
const supportedFormats = new Set(['QCOW2', 'RAW', 'RBD'])
const domainsQuery = { listall: true, details: 'min', showicon: true }
const identity = row => row?.details?.SOURCE_IDENTITY
const apiDetail = error => Object.values(error.response?.data || {}).find(value => value?.errortext)?.errortext || ''

export default {
  name: 'DataVolumeImportWizard',
  components: { Empty, InfiniteScrollSelect, ManageVolumes, MoldListPagination, MoldListTable, ReloadOutlined, ResourceCreateWizard, TableOverflowText },
  props: { initialLocation: Object, canImport: Boolean, canManage: Boolean },
  emits: ['close', 'submitted', 'workspace-changed'],
  data () {
    const initialScope = this.initialLocation?.scope
    return {
      stages,
      stageErrors: ['message.image.import.no.options', 'message.volume.wizard.check.required', 'message.volume.wizard.name.owner.required', 'message.volume.wizard.offering.required'],
      locationLabels,
      domainsQuery,
      step: 1,
      managed: !this.canImport,
      mode: ['cluster', 'zone'].includes(initialScope) ? 'shared' : 'local',
      scope: initialScope === 'zone' ? 'zone' : 'cluster',
      location: {},
      catalog: Object.fromEntries(locationKeys.map(key => [key, []])),
      locationRequests: {},
      locationErrors: {},
      restoring: true,
      searchInput: '',
      keyword: '',
      volumes: [],
      page: 1,
      pageSize: 10,
      inventoryRequest: null,
      inventoryLoaded: '',
      inventoryError: false,
      candidate: null,
      confirmed: null,
      inspectionRequest: null,
      inspectionError: '',
      name: '',
      ownerType: 'current',
      domain: null,
      owner: null,
      ownerName: '',
      offerings: [],
      offering: null,
      offeringSearch: '',
      offeringPage: 1,
      offeringPageSize: 10,
      offeringRequest: null,
      offeringsLoaded: '',
      offeringError: false,
      submitting: false,
      checkingStatus: false,
      pendingJob: '',
      submissionError: ''
    }
  },
  computed: {
    local () { return this.mode === 'local' },
    zoneScope () { return !this.local && this.scope === 'zone' },
    locationRows () {
      return [this.zoneScope ? ['zone'] : ['zone', 'pod', 'cluster'], this.local ? ['host', 'pool'] : ['pool']]
    },
    lookups () {
      const { zone, pod, cluster, host } = this.location
      return {
        zone: { showicon: true },
        pod: !this.zoneScope && zone ? { zoneid: zone } : null,
        cluster: !this.zoneScope && pod ? { zoneid: zone, podid: pod, hypervisor: 'KVM', allocationstate: 'Enabled' } : null,
        host: this.local && cluster ? { clusterid: cluster, type: 'Routing', state: 'Up' } : null,
        pool: (this.zoneScope ? zone : this.local ? host : cluster)
          ? { zoneid: zone, podid: pod, clusterid: cluster, hostid: host, scope: this.local ? 'host' : this.scope }
          : null
      }
    },
    pool () { return this.locationResource('pool') },
    volumeColumns () {
      return [
        { key: 'path', dataIndex: 'path', title: this.$t('label.volume.wizard.file.or.rbd') },
        { key: 'format', dataIndex: 'format', title: this.$t('label.format'), width: 116 },
        { key: 'size', dataIndex: 'size', title: this.$t('label.volume.wizard.allocated'), width: 132 },
        { key: 'virtualsize', dataIndex: 'virtualsize', title: this.$t('label.image.import.virtual.size'), width: 128 }
      ]
    },
    offeringColumns () {
      return [
        { key: 'name', dataIndex: 'name', title: this.$t('label.diskoffering'), width: '48%' },
        { key: 'storagetype', dataIndex: 'storagetype', title: this.$t('label.volume.wizard.storage.type') },
        { key: 'tags', dataIndex: 'tags', title: this.$t('label.volume.wizard.storage.tags') }
      ]
    },
    tableStage () { return this.step === 2 || this.step === 4 },
    loadingInventory () { return !!this.inventoryRequest },
    volumeSelection () { return { type: 'radio', selectedRowKeys: this.candidate ? [this.candidate.path] : [] } },
    offeringSelection () { return { type: 'radio', selectedRowKeys: this.offering ? [this.offering.id] : [] } },
    visibleVolumes () { return this.volumes.slice((this.page - 1) * this.pageSize, this.page * this.pageSize) },
    matchingOfferings () {
      const term = this.offeringSearch.trim().toLowerCase()
      return this.offerings.filter(row => [row.name, row.displaytext, row.tags].some(text => text?.toLowerCase().includes(term)))
    },
    visibleOfferings () { return this.matchingOfferings.slice((this.offeringPage - 1) * this.offeringPageSize, this.offeringPage * this.offeringPageSize) },
    ownersQuery () {
      if (!this.domain) return null
      return {
        domainid: this.domain,
        showicon: true,
        isrecursive: false,
        ...(this.ownerType === 'account' ? { state: 'Enabled' } : { state: 'Active', details: 'min' })
      }
    },
    ownership () {
      if (this.ownerType === 'current') return {}
      return { domainid: this.domain, [this.ownerType === 'account' ? 'account' : 'projectid']: this.owner }
    },
    selectedOwnerName () {
      return this.ownerType === 'current' ? this.$t('label.current.account') : this.ownerName
    },
    poolPath () { return locationKeys.map(key => this.locationResource(key)?.name).filter(Boolean).join(' / ') },
    summary () {
      return [
        {
          title: 'label.vmware.import.source.group',
          items: [
            ['label.migration.source.provider', this.$t('label.image.import.' + this.mode)], ['label.storagepool', this.pool?.name],
            ['label.volume.wizard.source.volume', this.confirmed?.path], ['label.format', this.confirmed && this.format(this.confirmed)],
            ['label.image.import.virtual.size', this.confirmed && this.size(this.confirmed.virtualsize)]
          ]
        },
        {
          title: 'label.volume.wizard.registration',
          items: [
            ['label.volumename', this.name], ['label.vmware.import.ownership', this.selectedOwnerName],
            ['label.diskoffering', this.offering?.displaytext || this.offering?.name]
          ]
        }
      ]
    },
    review () {
      return [
        ['label.volume.wizard.source.volume', this.confirmed?.path],
        ['label.volume.wizard.format.size', this.confirmed && this.format(this.confirmed) + ' / ' + this.size(this.confirmed.virtualsize)],
        ['label.storagepool', this.poolPath], ...this.summary[1].items
      ]
    }
  },
  watch: {
    step (step) {
      if (step === 2) this.loadInventory()
      if (step === 4) this.loadOfferings()
    }
  },
  created () { this.loadLocation('zone') },
  beforeUnmount () {
    this.locationRequests = {}
    this.inventoryRequest = this.inspectionRequest = this.offeringRequest = null
  },
  methods: {
    locationResource (key) { return this.catalog[key].find(item => item.id === this.location[key]) },
    size (value) { return value == null ? '—' : this.$bytesToHumanReadableSize(value) },
    format (row) { return row?.storagetype?.toUpperCase() === 'RBD' ? 'RBD' : row?.format?.toUpperCase() || '—' },
    offeringText (key, row) {
      if (key === 'name') return row.displaytext || row.name
      if (key === 'storagetype') return this.$t('label.image.import.' + this.mode)
      return row.tags || '—'
    },
    acceptLocation (key, item) {
      if (key === 'host') return item.resourcestate === 'Enabled'
      if (key !== 'pool') return true
      const format = item.type?.toLowerCase()
      return item.state === 'Up' && (filePools.has(format) || (!this.local && format === 'rbd'))
    },
    async loadLocation (key) {
      const params = this.lookups[key]
      if (!params || this.locationRequests[key]) return
      const [command, list] = sources[key]
      const request = Symbol(key)
      this.locationRequests[key] = request
      this.locationErrors[key] = false
      try {
        const body = await getAPI(command, { ...params, listall: true, page: 1, pagesize: 500 })
        if (this.locationRequests[key] !== request) return
        this.catalog[key] = (body[command.toLowerCase() + 'response']?.[list] || []).filter(item => this.acceptLocation(key, item))
        const routeId = this.restoring ? this.initialLocation?.[key + 'id'] : undefined
        const selected = this.catalog[key].find(item => item.id === routeId) || (key === 'zone' && this.catalog.zone[0])
        if (selected) this.selectLocation(key, selected.id, true)
      } catch (_) {
        if (this.locationRequests[key] === request) this.locationErrors[key] = true
      } finally {
        if (this.locationRequests[key] === request) delete this.locationRequests[key]
      }
    },
    selectLocation (key, id, restoring = false) {
      if (this.location[key] === id) return
      if (!restoring) this.restoring = false
      this.location[key] = id
      this.resetAfter(key)
      const next = { zone: this.zoneScope ? 'pool' : 'pod', pod: 'cluster', cluster: this.local ? 'host' : 'pool', host: 'pool' }[key]
      if (next) this.loadLocation(next)
    },
    resetAfter (key) {
      for (const field of locationKeys.slice(locationKeys.indexOf(key) + 1)) {
        delete this.location[field]
        delete this.locationRequests[field]
        delete this.locationErrors[field]
        this.catalog[field] = []
      }
      this.page = 1
      this.searchInput = this.keyword = this.inventoryLoaded = ''
      this.volumes = []
      this.inventoryRequest = null
      this.inventoryError = false
      this.setCandidate(null)
    },
    changeMode (mode) {
      this.mode = mode
      this.scope = 'cluster'
      this.reloadScope()
    },
    changeScope (scope) {
      this.scope = scope
      this.reloadScope()
    },
    reloadScope () {
      this.restoring = false
      this.resetAfter('zone')
      this.loadLocation(this.zoneScope ? 'pool' : 'pod')
    },
    changePage (page, pageSize) {
      this.page = pageSize === this.pageSize ? page : 1
      this.pageSize = pageSize
    },
    changeOfferingPage (page, pageSize) {
      this.offeringPage = pageSize === this.offeringPageSize ? page : 1
      this.offeringPageSize = pageSize
    },
    search (value) {
      this.keyword = value.trim()
      this.page = 1
      this.loadInventory()
    },
    async loadInventory (refresh = false) {
      if (!this.pool) return
      const key = JSON.stringify([this.pool.id, this.keyword])
      if (this.inventoryRequest?.key === key) return
      if (!refresh && key === this.inventoryLoaded) {
        this.inventoryRequest = null
        return
      }
      const token = Symbol('volume inventory')
      this.inventoryRequest = { key, token }
      this.inventoryError = false
      try {
        const { listvolumesforimportresponse: data } = await getAPI('listVolumesForImport', { storageid: this.pool.id, keyword: this.keyword || undefined })
        if (this.inventoryRequest?.token !== token) return
        this.volumes = data?.volumeforimport || []
        this.inventoryLoaded = key
        this.page = Math.max(1, Math.min(this.page, Math.ceil(this.volumes.length / this.pageSize)))
        const stillListed = this.volumes.find(row => row.path === this.candidate?.path)
        if (this.candidate && (!stillListed || (identity(stillListed) && identity(stillListed) !== identity(this.candidate)))) {
          this.setCandidate(null)
        }
      } catch (_) {
        if (this.inventoryRequest?.token === token) {
          this.inventoryError = true
          this.inventoryLoaded = ''
          this.volumes = []
          this.setCandidate(null)
        }
      } finally {
        if (this.inventoryRequest?.token === token) this.inventoryRequest = null
      }
    },
    selectVolume ([path]) {
      this.setCandidate(this.volumes.find(row => row.path === path) || null)
    },
    setCandidate (row) {
      if (row && this.candidate?.path === row.path) return
      this.candidate = row
      this.confirmed = this.inspectionRequest = null
      this.inspectionError = this.submissionError = this.name = ''
      this.clearOfferings()
    },
    async inspect () {
      if (!this.candidate || this.confirmed || this.inspectionRequest || this.loadingInventory) return
      const selected = this.candidate
      const request = Symbol('volume inspection')
      this.inspectionRequest = request
      this.inspectionError = ''
      try {
        const { listvolumesforimportresponse: data } = await getAPI('listVolumesForImport', { storageid: this.pool.id, path: selected.path })
        if (this.inspectionRequest !== request) return
        const [row] = data?.volumeforimport || []
        if (!row) {
          this.inspectionError = 'message.volume.wizard.source.unavailable'
        } else if (!supportedFormats.has(this.format(row)) || row.encryptformat || row.qemuencryptformat) {
          this.inspectionError = 'message.volume.wizard.format.unsupported'
        } else if (data.volumeforimport.length !== 1 || !row.path || !identity(row) || (identity(selected) && identity(selected) !== identity(row))) {
          this.inspectionError = 'message.volume.wizard.source.changed'
        } else {
          this.confirmed = row
          this.name = row.name || row.path
        }
      } catch (error) {
        if (this.inspectionRequest !== request) return
        const detail = apiDetail(error)
        if (/unsupported disk format/i.test(detail)) {
          this.inspectionError = 'message.volume.wizard.format.unsupported'
        } else if (/changed|does not match/i.test(detail)) {
          this.inspectionError = 'message.volume.wizard.source.changed'
        } else if (/can't find volume|not found|no such file|already managed/i.test(detail)) {
          this.inspectionError = 'message.volume.wizard.source.unavailable'
        } else {
          this.inspectionError = 'message.volume.wizard.check.failed'
        }
      } finally {
        if (this.inspectionRequest === request) this.inspectionRequest = null
      }
    },
    changeOwnerType (type) {
      this.ownerType = type
      this.selectDomain(null)
    },
    selectDomain (value) {
      if (this.domain === value && value) return
      this.domain = value
      this.selectOwner(null)
    },
    selectOwner (value) {
      if (this.owner === value && value) return
      this.owner = value
      this.ownerName = this.ownerType === 'account' ? value : ''
      this.clearOfferings()
    },
    describeOwner (option) {
      if (option?.id && this.ownerType === 'project' && option.id === this.owner) this.ownerName = option.name
    },
    clearOfferings () {
      this.offering = this.offeringRequest = null
      this.offerings = []
      this.offeringsLoaded = ''
      this.offeringError = false
      this.offeringPage = 1
      this.offeringSearch = ''
    },
    async loadOfferings () {
      if (!this.pool || !this.ready(3) || this.offeringRequest) return
      // A domain filter restricts the catalog to offerings explicitly assigned to that domain.
      // Project scope resolves the owner without restricting otherwise visible offerings.
      const owner = this.ownerType === 'project' ? { projectid: this.owner } : this.ownership
      const query = {
        zoneid: this.location.zone, storageid: this.pool.id, storagetype: this.mode, encrypt: false, listall: true, ...owner
      }
      const key = JSON.stringify(query)
      if (this.offeringsLoaded === key) return
      const token = Symbol('disk offerings')
      this.offeringRequest = token
      this.offeringError = false
      try {
        const { listdiskofferingsresponse: data } = await getAPI('listDiskOfferings', query)
        if (this.offeringRequest !== token) return
        this.offerings = data?.diskoffering || []
        this.offeringsLoaded = key
      } catch (_) {
        if (this.offeringRequest === token) this.offeringError = true
      } finally {
        if (this.offeringRequest === token) this.offeringRequest = null
      }
    },
    selectOffering ([id]) { this.offering = this.offerings.find(row => row.id === id) || null },
    ready (step) {
      if (step === 1) return this.canImport && !!this.pool
      if (step === 2) return !!this.confirmed && !this.loadingInventory
      if (step === 3) return !!this.name.trim() && (this.ownerType === 'current' || !!(this.domain && this.owner))
      if (step === 4) return !!this.offering
      return [1, 2, 3, 4].every(index => this.ready(index))
    },
    validateStep (step) { return this.ready(step) ? '' : this.stageErrors[step - 1] },
    async submit () {
      if (this.step !== 5 || this.submitting || this.pendingJob || !this.ready(5)) return
      this.submitting = true
      this.submissionError = ''
      const request = importWorkspaceRequest('volume')
      try {
        const response = await postAPI('importVolume', {
          diskofferingid: this.offering.id,
          storageid: this.pool.id,
          path: this.confirmed.path,
          sourceidentity: identity(this.confirmed),
          name: this.name.trim(),
          ...this.ownership,
          ...request
        })
        const job = response.importvolumeresponse?.jobid
        if (!job) {
          this.markUncertain(request.customjobid)
          return
        }
        this.$emit('workspace-changed')
        await this.trackImport(job)
      } catch (error) {
        if (apiDetail(error)) {
          this.submissionError = 'message.volume.wizard.submit.failed'
        } else {
          this.markUncertain(request.customjobid)
        }
      } finally {
        this.submitting = false
      }
    },
    markUncertain (id) {
      this.pendingJob = id
      this.submissionError = 'message.volume.wizard.submit.unknown'
      this.$emit('workspace-changed')
    },
    async trackImport (jobId) {
      const result = await this.$pollJob({
        jobId,
        title: this.$t('label.import.workspace.volume'),
        description: this.name.trim(),
        loadingMessage: this.$t('label.in.progress'),
        catchMessage: this.$t('error.fetching.async.job.result'),
        successMessage: this.$t('message.success.import.volume')
      })
      this.applyImportResult(jobId, result)
    },
    applyImportResult (jobId, result) {
      if (result?.jobstatus === 1) {
        this.$emit('submitted')
        return
      }
      if (result?.jobstatus !== 2) {
        this.markUncertain(jobId)
        return
      }
      this.pendingJob = ''
      this.$emit('workspace-changed')
      const detail = result.jobresult?.errortext || ''
      if (/volume source changed|source file changed|already managed|can't find volume|no such file|unsupported disk format/i.test(detail)) {
        this.setCandidate(null)
        this.inventoryLoaded = ''
        this.inspectionError = 'message.volume.wizard.source.changed'
        this.step = 2
      } else {
        this.submissionError = 'message.volume.wizard.job.failed'
      }
    },
    async checkSubmission () {
      if (!this.pendingJob || this.checkingStatus) return
      this.checkingStatus = true
      try {
        const { queryasyncjobresultresponse: result } = await getAPI('queryAsyncJobResult', { jobid: this.pendingJob }, { preserveOnFailure: true })
        if (result?.jobstatus === 0) await this.trackImport(this.pendingJob)
        else this.applyImportResult(this.pendingJob, result)
      } catch (_) {
        this.submissionError = 'message.volume.wizard.submit.unknown'
      } finally {
        this.checkingStatus = false
      }
    }
  }
}
</script>

<style scoped>
.volume-heading { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin-bottom: 14px; }
.volume-heading h2 { margin: 0; }
.volume-section { border-top: 1px solid var(--ui-border); margin-top: 18px; padding-top: 16px; }
.volume-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 0 14px; }
.volume-grid--lower { grid-template-columns: repeat(2, minmax(0, 1fr)); }
.volume-hint { color: var(--ui-text-secondary); margin-block: 6px; overflow-wrap: anywhere; }
.volume-tools { display: flex; align-items: center; gap: 8px; }
.volume-tools :deep(.ant-input-search) { width: min(245px, 40vw); }
.volume-wizard--table {
  display: grid;
  grid-template-rows: minmax(min-content, 1fr) auto;
  gap: 14px;
  block-size: 100%;
  min-block-size: 26rem;
}
.volume-table-step {
  display: flex;
  flex-direction: column;
  min-inline-size: 0;
}
.volume-inventory, .volume-offerings {
  display: grid;
  grid-template-rows: minmax(0, 1fr) auto;
  flex: 1;
  min-block-size: 8rem;
  min-inline-size: 0;
  border: 1px solid var(--ui-border);
  border-radius: var(--ui-radius, 4px);
  overflow: hidden;
}
.volume-pagination {
  border-top: 1px solid var(--ui-border);
  padding-inline: 8px;
}
.volume-source-footer { min-inline-size: 0; }
.volume-source-details :deep(table) { table-layout: fixed; }
.volume-source-details :deep(.ant-descriptions-item-label) { width: 38%; }
.volume-check { margin-bottom: 12px; }
.volume-check :deep(.ant-btn) { flex-shrink: 0; }
.volume-feedback { margin-bottom: 14px; }
.volume-summary dl { margin: 0 0 15px; }
.volume-summary dl + dl { border-top: 1px solid var(--ui-border); padding-top: 14px; }
.volume-summary dt { color: var(--ui-text-primary); margin-bottom: 10px; font-weight: 600; }
.volume-summary dd { margin: 0 0 10px; line-height: 1.45; }
.volume-summary dd span { display: block; color: var(--ui-text-secondary); font-size: 12px; }
.volume-summary dd strong { color: var(--ui-text-primary); font-weight: 550; overflow-wrap: anywhere; }
.volume-wizard :deep(.ant-descriptions-item-content) { overflow-wrap: anywhere; }
@media (max-width: 765px) {
  .volume-grid { grid-template-columns: 1fr; }
  .volume-heading--inventory { flex-wrap: wrap; }
  .volume-summary h2 { display: none; }
}
</style>
