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
    ref="frame"
    v-model:step="step"
    :title="$t(management ? 'label.import.workspace.manage' : 'label.import.workspace.' + provider)"
    :stages="activeStages"
    :validate-step="validateStep"
    :blocked="blocked"
    :busy="submitting"
    :next-label="inventoryNextLabel"
    :summary-title-key="summaryTitle"
    split-scroll
    @close="$emit('close')">
    <div class="vmware-import-stage" :class="{ 'vmware-import-stage--inventory': step === 2 }" :data-wizard-step="step">
      <a-form v-show="step === 1" layout="vertical">
        <section v-if="management" class="vmware-import-section">
          <h2 class="resource-create-section-title">{{ $t('label.instance.management.work.scope') }}</h2>
          <a-form-item :label="$t('label.action')" required>
            <a-radio-group :value="managementMode" class="vmware-import-source-mode" @change="managementChoice = $event.target.value">
              <a-radio-button v-for="mode in managementModes" :key="mode" :value="mode">
                {{ $t('label.instance.management.' + mode) }}
              </a-radio-button>
            </a-radio-group>
          </a-form-item>
          <a-alert type="info" show-icon :message="$t('message.instance.management.mode.' + managementMode)" />
        </section>
        <section v-else class="vmware-import-section">
          <h2 class="resource-create-section-title">{{ $t(sourceTitle) }}</h2>
          <a-form-item v-if="kvm" :label="$t('label.migration.source.provider')" required>
            <a-radio-group :value="kvmSource" class="vmware-import-source-mode" @change="changeKvmSource($event.target.value)">
              <a-radio-button v-for="source in kvmSources" :key="source" :value="source">
                {{ $t('label.import.workspace.source.' + source) }}
              </a-radio-button>
            </a-radio-group>
          </a-form-item>
          <a-form-item v-if="registeredVcenterAllowed" :label="$t('label.migration.source.provider')">
            <a-radio-group :value="sourceMode" class="vmware-import-source-mode" @change="changeSourceMode($event.target.value)">
              <a-radio-button value="saved">{{ $t('label.vmware.import.source.saved') }}</a-radio-button>
              <a-radio-button value="registered">{{ $t('label.vmware.import.source.registered') }}</a-radio-button>
            </a-radio-group>
          </a-form-item>
          <MigrationSourceCredentialPicker
            v-if="kvm ? remoteKvm : sourceMode === 'saved'"
            :provider="provider"
            :value="credential"
            :zone-id="zoneId"
            compact
            @update:value="selectCredential" />
          <template v-else-if="!kvm">
            <div class="vmware-import-grid vmware-import-grid--two">
              <a-form-item :label="$t('label.vmware.import.source.zone')" html-for="vmware-import-source-zone" required>
                <a-select
                  id="vmware-import-source-zone"
                  :value="registeredZone"
                  :options="zones"
                  :loading="optionLoading.zones"
                  :placeholder="$t('label.zoneid')"
                  show-search
                  option-filter-prop="label"
                  @change="changeRegisteredZone" />
              </a-form-item>
              <a-form-item :label="$t('label.vcenter.datacenter')" html-for="vmware-import-source-dc" required>
                <a-select
                  id="vmware-import-source-dc"
                  :value="registeredCenter?.id"
                  :options="registeredCenterOptions"
                  :loading="registeredLoading"
                  :disabled="!registeredZone"
                  :placeholder="$t('label.vcenter.datacenter')"
                  show-search
                  option-filter-prop="label"
                  @change="selectRegisteredCenter" />
              </a-form-item>
            </div>
            <a-alert v-if="registeredError" type="error" show-icon :message="$t('error.fetching.data')">
              <template #action><a-button size="small" @click="changeRegisteredZone(registeredZone)">{{ $t('label.retry') }}</a-button></template>
            </a-alert>
            <a-alert v-else-if="registeredZone && !registeredLoading && !registeredCenters.length" type="info" show-icon :message="$t('message.list.zone.vmware.datacenter.empty')" />
          </template>
          <p v-if="remoteKvm && credential" class="kvm-import-endpoint">{{ credentialEndpoint }}</p>
          <a-alert v-if="kvm" class="ablestack-import-alert" show-icon type="info" :message="$t('message.kvm.import.source.' + kvmSource)" />
          <a-alert v-if="kvm && inventoryError" class="kvm-import-error" type="error" show-icon :message="$t(inventoryErrorMessage)">
            <template #action><a-button size="small" @click="$refs.frame.next()">{{ $t('label.retry') }}</a-button></template>
          </a-alert>
        </section>
        <section class="vmware-import-section vmware-import-section--divided">
          <h2 class="resource-create-section-title">{{ $t(management ? 'label.instance.management.scope' : localKvm ? 'label.kvm.import.host.scope' : 'label.vmware.import.target') }}</h2>
          <div class="vmware-import-grid vmware-import-grid--three">
            <a-form-item v-for="field in infrastructure" :key="field.key" :label="$t(field.label)" :html-for="'vmware-import-' + field.key" required>
              <a-select
                :id="'vmware-import-' + field.key"
                :value="field.value || undefined"
                :options="field.options"
                :loading="field.loading"
                :disabled="field.disabled"
                :placeholder="$t(field.label)"
                show-search
                option-filter-prop="label"
                @change="$emit(field.key + '-change', $event)" />
            </a-form-item>
          </div>
          <a-alert v-if="management && locationError" type="error" show-icon :message="$t('error.fetching.data')">
            <template #action><a-button size="small" @click="$emit('retry-location')">{{ $t('label.retry') }}</a-button></template>
          </a-alert>
          <a-alert
            v-else-if="management && podId && !optionLoading.clusters && !clusters.length"
            type="info"
            show-icon
            :message="$t('message.instance.management.clusters.empty')" />
          <p v-if="remoteKvm" class="kvm-import-endpoint">{{ $t('message.kvm.import.placement') }}</p>
          <a-alert
            v-if="remoteKvm && zoneId && !optionLoading.clusters && !clusterId"
            show-icon
            type="warning"
            :message="$t('message.kvm.import.target.cluster.unavailable')">
            <template #action><a-button size="small" @click="$emit('zone-change', zoneId)">{{ $t('label.retry') }}</a-button></template>
          </a-alert>
        </section>
      </a-form>
      <InstanceReleaseSteps
        v-if="releaseMode"
        :key="clusterId || 'no-cluster'"
        ref="release"
        :step="step"
        :cluster-id="clusterId"
        :scope="targetPath"
        @selection="releaseSelected = $event"
        @can-submit="releaseCanSubmit = $event"
        @loading="updateSubmitting"
        @submitted="$emit('submitted')"
        @workspace-changed="$emit('workspace-changed')" />
      <section v-else-if="step === 2" class="vmware-import-inventory workspace-list" :aria-label="$t('label.vmware.import.source.vms')">
        <div class="vmware-import-toolbar">
          <h2 class="resource-create-section-title">{{ $t('label.vmware.import.source.vms') }}</h2>
          <a-tooltip :title="$t('label.refresh')">
            <a-button size="small" :loading="inventoryLoading" :aria-label="$t('label.refresh')" @click="loadInventory(true)">
              <template #icon><ReloadOutlined /></template>
            </a-button>
          </a-tooltip>
          <a-input-search
            v-model:value="searchInput"
            :placeholder="$t('label.vmware.import.search')"
            :aria-label="$t('label.vmware.import.search')"
            allow-clear
            @search="search"
            @change="event => { if (!event.target.value && keyword) search('') }" />
        </div>
        <a-alert v-if="inventoryError || detailError" show-icon type="error" :message="$t(inventoryError ? inventoryErrorMessage : 'message.vmware.import.detail.failed')">
          <template #action>
            <a-button size="small" :loading="detailLoading" @click="inventoryError ? loadInventory(true) : $refs.frame.next()">{{ $t('label.retry') }}</a-button>
          </template>
        </a-alert>
        <a-alert v-if="ambiguousNames.size" type="warning" show-icon :message="$t(kvm ? 'message.kvm.import.duplicate.vm.names' : 'message.nutanix.import.duplicate.vm.names')" />
        <MoldListTable
          class="vmware-import-table"
          :columns="columns"
          :data-source="visibleRecords"
          :row-key="vmKey"
          :row-selection="rowSelection"
          :multiple="false"
          :pagination="false"
          :loading="inventoryLoading"
          viewport-scroll
          @selection-change="selectVm">
          <template #bodyCell="{ column, text, record }">
            <status
              v-if="column.key === 'powerstate'"
              :text="record.powerstate || record.state || ''"
              :display-label="wholeInventory ? powerLabel(record) : ''"
              display-text />
            <TableOverflowText v-else :text="columnText(column.key, record, text)" />
          </template>
          <template #emptyText><Empty :description="$t(keyword ? 'message.vmware.import.search.empty' : 'message.vmware.import.inventory.empty')" /></template>
        </MoldListTable>
        <MoldListPagination :page="page" :page-size="pageSize" :total="visibleTotal" :loading="inventoryLoading" @change="changePage" />
      </section>
      <ImportUnmanagedInstance
        v-if="detail && !releaseMode"
        v-show="step >= 3"
        ref="configuration"
        wizard
        :wizard-stage="step"
        :wizard-context="configurationContext"
        :management-registration="management"
        :workspace-operation="workspaceOperation"
        :resource="detail"
        :cluster="cluster"
        :host="emptyTarget"
        :pool="emptyTarget"
        :importsource="kvm ? kvmSource : provider"
        :zoneid="zoneId"
        hypervisor="kvm"
        :sourceprovider="provider"
        :selected-vmware-vcenter="provider === 'vmware' ? sourceConnection : null"
        :saved-source="credential"
        :is-open="true"
        @submitted="$emit('submitted', $event)"
        @workspace-changed="$emit('workspace-changed')"
        @loading-changed="updateSubmitting"
        @review-changed="configurationReview = $event"
        @source-changed="invalidateSource"
        @management-pending="adoptionPending = $event" />
    </div>
    <template #summary>
      <aside class="kubernetes-create-summary vmware-import-summary" :aria-label="$t(summaryTitle)" tabindex="0">
        <h2 class="resource-create-section-title">{{ $t(summaryTitle) }}</h2>
        <dl v-for="group in summary" :key="group.title">
          <dt>{{ $t(group.title) }}</dt>
          <dd v-for="field in group.fields" :key="field.id || field.label">
            <span>{{ $t(field.label) }}</span>
            <strong>{{ field.value || $t('label.vmware.import.unselected') }}</strong>
          </dd>
        </dl>
      </aside>
    </template>
    <template #submit>
      <a-button v-if="releaseMode" danger type="primary" :disabled="!releaseCanSubmit" :loading="submitting" @click="$refs.release?.submit()">
        {{ $t('label.instance.management.release.start') }}
      </a-button>
      <a-button v-else type="primary" :disabled="adoptionPending" :loading="submitting" @click="$refs.configuration?.handleSubmit()">
        {{ $t(importSubmitLabel) }}
      </a-button>
    </template>
  </ResourceCreateWizard>
</template>

<script>
import { markRaw } from 'vue'
import { ReloadOutlined } from '@ant-design/icons-vue'
import { Empty } from 'ant-design-vue'
import { getAPI, postAPI } from '@/api'
import MoldListTable from '@/components/view/MoldListTable.vue'
import MoldListPagination from '@/components/view/MoldListPagination.vue'
import TableOverflowText from '@/components/view/TableOverflowText.vue'
import Status from '@/components/widgets/Status.vue'
import ResourceCreateWizard from '@/views/compute/wizard/ResourceCreateWizard.vue'
import MigrationSourceCredentialPicker from './MigrationSourceCredentialPicker.vue'
import ImportUnmanagedInstance from './ImportUnmanagedInstance.vue'
import InstanceReleaseSteps from './InstanceReleaseSteps.vue'

const emptyTarget = Object.freeze({})
const stages = [
  'label.source.credential.wizard.step', 'label.vmware.import.select.vm', 'label.vmware.import.basic',
  'label.vmware.import.compute.storage', 'label.network', 'label.vmware.import.review'
].map((label, index) => ({ id: index + 1, label }))

const managementStages = [
  { id: 1, label: 'label.instance.management.work.scope' }, ...stages.slice(1)
]
const releaseStages = [...managementStages.slice(0, 2), { id: 3, label: 'label.vmware.import.review' }]

export default {
  name: 'MigrationImportWizard',
  components: { Empty, ImportUnmanagedInstance, MigrationSourceCredentialPicker, MoldListTable, MoldListPagination, ReloadOutlined, ResourceCreateWizard, Status, TableOverflowText, InstanceReleaseSteps },
  props: {
    provider: { type: String, required: true },
    kvmSources: { type: Array, default: () => [] },
    kvmSource: String,
    zoneId: String,
    podId: String,
    clusterId: String,
    zones: { type: Array, required: true },
    pods: { type: Array, required: true },
    clusters: { type: Array, required: true },
    optionLoading: { type: Object, required: true },
    cluster: { type: Object, required: true },
    registeredVcenterAllowed: Boolean,
    workspaceOperation: String,
    managementModes: { type: Array, default: () => [] },
    locationError: String
  },
  emits: ['close', 'kvm-source-change', 'zone-change', 'pod-change', 'cluster-change', 'submitted', 'workspace-changed', 'loading-changed', 'retry-location'],
  data () {
    return {
      step: 1,
      sourceMode: 'saved',
      credential: undefined,
      registeredZone: undefined,
      registeredCenter: undefined,
      registeredCenters: [],
      registeredLoading: false,
      registeredError: false,
      registeredRequest: null,
      page: 1,
      pageSize: this.$store.getters.defaultListViewPageSize || 20,
      total: 0,
      records: [],
      keyword: '',
      searchInput: '',
      inventoryRequest: null,
      inventoryLoadedKey: '',
      inventoryError: false,
      inventoryErrorMessage: 'error.fetching.data',
      selectedRecord: null,
      detail: null,
      configurationReview: [],
      detailRequest: null,
      detailError: false,
      emptyTarget,
      submitting: false,
      managementChoice: '',
      releaseSelected: [],
      releaseCanSubmit: false,
      adoptionPending: false
    }
  },
  computed: {
    management () { return this.managementModes.length > 0 },
    managementMode () {
      return this.managementModes.includes(this.managementChoice) ? this.managementChoice : this.managementModes[0]
    },
    releaseMode () { return this.managementMode === 'release' },
    activeStages () { return this.releaseMode ? releaseStages : this.management ? managementStages : stages },
    summaryTitle () { return this.management ? 'label.instance.management.summary' : 'label.vmware.import.summary' },
    inventoryNextLabel () {
      if (this.step !== 1) return 'label.next'
      return this.management ? 'label.instance.management.show.inventory' : 'label.source.credential.wizard.inventory'
    },
    importSubmitLabel () {
      if (this.management) return 'label.instance.management.adopt.start'
      return this.localKvm ? 'label.kvm.import.start.registration' : 'label.vmware.import.start'
    },
    nutanix () { return this.provider === 'nutanix' },
    kvm () { return this.provider === 'kvm' },
    localKvm () { return this.kvm && this.kvmSource === 'unmanaged' },
    remoteKvm () { return this.kvm && this.kvmSource === 'external' },
    wholeInventory () { return this.nutanix || this.kvm },
    sourceTitle () {
      if (this.kvm) return 'label.kvm.import.source'
      return this.nutanix ? 'label.nutanix.import.source' : 'label.vmware.import.source'
    },
    credentialEndpoint () {
      if (!this.credential) return ''
      const { endpoint, sshport } = this.credential
      return sshport ? endpoint + ':' + sshport : endpoint
    },
    configurationContext () { return { source: this.sourceName, target: this.targetPath } },
    infrastructure () {
      const fields = [
        { key: 'zone', label: 'label.zoneid', value: this.zoneId, options: this.zones, loading: this.optionLoading.zones },
        { key: 'pod', label: 'label.podid', value: this.podId, options: this.pods, loading: this.optionLoading.pods, disabled: !this.zoneId },
        { key: 'cluster', label: 'label.clusterid', value: this.clusterId, options: this.clusters, loading: this.optionLoading.clusters, disabled: !this.podId }
      ]
      if (!this.remoteKvm) return fields
      return [fields[0], { ...fields[2], disabled: !this.zoneId }]
    },
    registeredCenterOptions () {
      return this.registeredCenters.map(center => ({ value: center.id, label: [center.vcenter, center.name].filter(Boolean).join(' / ') }))
    },
    sourceConnection () {
      if (this.credential) return { sourcecredentialid: this.credential.id }
      if (this.registeredCenter) return { existingvcenterid: this.registeredCenter.id }
      return null
    },
    sourceParams () {
      if (this.localKvm) return this.zoneId && this.podId && this.clusterId ? { clusterid: this.clusterId } : null
      if (this.remoteKvm) {
        if (!this.credential || !this.zoneId || !this.clusterId) return null
        return {
          sourcecredentialid: this.credential.id,
          sourcecredentialrevision: this.credential.revision,
          sourceprovider: 'kvm',
          hypervisor: 'KVM',
          zoneid: this.zoneId
        }
      }
      if (this.kvm || !this.sourceConnection || !this.zoneId || !this.podId || !this.clusterId) return null
      return {
        ...this.sourceConnection,
        ...(this.credential ? { sourcecredentialrevision: this.credential.revision } : {}),
        sourceprovider: this.provider,
        hypervisor: this.nutanix ? 'KVM' : 'VMware',
        zoneid: this.zoneId,
        clusterid: this.clusterId
      }
    },
    inventoryKey () {
      if (!this.sourceParams) return ''
      return JSON.stringify(this.wholeInventory ? [this.provider, this.kvmSource, this.sourceParams] : [this.sourceParams, this.page, this.pageSize, this.keyword])
    },
    filteredRecords () {
      if (!this.wholeInventory || !this.keyword) return this.records
      const keyword = this.keyword.toLowerCase()
      return this.records.filter(record => record.name?.toLowerCase().includes(keyword))
    },
    visibleRecords () {
      if (!this.wholeInventory) return this.records
      const start = (this.page - 1) * this.pageSize
      return this.filteredRecords.slice(start, start + this.pageSize)
    },
    visibleTotal () { return this.wholeInventory ? this.filteredRecords.length : this.total },
    ambiguousNames () {
      const duplicates = new Set()
      if (!this.wholeInventory) return duplicates
      const seen = new Set()
      for (const row of this.records) {
        const name = this.normalizedName(row)
        if (seen.has(name)) duplicates.add(name)
        seen.add(name)
      }
      return duplicates
    },
    rowSelection () {
      return {
        selectedRowKeys: this.selectedRecord ? [this.vmKey(this.selectedRecord)] : [],
        ...(this.wholeInventory ? { getCheckboxProps: row => ({ disabled: !this.canSelect(row) }) } : {})
      }
    },
    inventoryLoading () { return !!this.inventoryRequest },
    detailLoading () { return !!this.detailRequest },
    blocked () {
      if (this.step === 1) return !this.sourceParams
      if (this.step === 2 && this.releaseMode) return !this.releaseSelected.length
      if (this.step === 2) return !this.selectedRecord || !this.canSelect(this.selectedRecord) || this.inventoryLoading
      return false
    },
    columns () {
      if (this.kvm) {
        const columns = [
          ['label.name', 'name', 185],
          ...(this.localKvm ? [['label.hostname', 'hostname', 124]] : []),
          ['label.state', 'powerstate', 126], ['label.cpu', 'cpunumber', 65],
          ['label.memory', 'memory', 105], ['label.disk', 'disk', 70]
        ]
        return this.buildColumns(columns)
      }
      const columns = this.nutanix
        ? [
          ['label.name', 'name', 226], ['label.state', 'powerstate', 106],
          ['label.cpu', 'cpunumber', 70], ['label.memory', 'memory', 95],
          ['label.os', 'osdisplayname', 177]
        ]
        : [
          ['label.name', 'name', 190], ['label.state', 'powerstate', 112],
          ['label.hostname', 'hostname', 118], ['label.os', 'osdisplayname', 160],
          ['label.cluster', 'clustername', 130]
        ]
      return this.buildColumns(columns)
    },
    sourceName () {
      if (this.localKvm) return this.columnText('hostname', this.selectedRecord || {}, this.selectedRecord?.hostname)
      return (this.credential || this.registeredCenter)?.name
    },
    targetPath () {
      return this.infrastructure.map(field => field.options.find(option => option.value === field.value)?.label).filter(Boolean).join(' / ')
    },
    summary () {
      if (this.management) {
        const record = this.selectedRecord
        const groups = [{
          title: 'label.action',
          fields: [
            { label: 'label.type', value: this.$t('label.instance.management.' + this.managementMode) },
            { label: 'label.instance.management.scope', value: this.targetPath },
            { label: 'label.instance.management.selected', value: this.$t('label.items.selected.count', [this.releaseMode ? this.releaseSelected.length : Number(!!record)]) }
          ]
        }]
        if (this.releaseMode && this.releaseSelected.length) {
          groups.push({
            title: 'label.instance.management.selected',
            fields: this.releaseSelected.map(vm => ({ label: vm.name, value: this.$t('state.' + vm.state.toLowerCase()), id: vm.id }))
          })
        } else if (record) {
          const labels = [
            'label.displayname', 'label.hostnamelabel', 'label.account', 'label.project', 'label.templatename',
            'label.compute.offerings', 'label.rootdisk', 'label.disk.selection', 'label.network'
          ]
          groups.push({
            title: 'label.instance.management.adopt.details',
            fields: [
              { label: 'label.virtualmachine', value: record.name },
              { label: 'label.kvm.import.source.host', value: this.sourceName },
              ...this.configurationReview.filter(field => labels.includes(field.label))
            ]
          })
        }
        return groups
      }
      if (this.kvm) {
        const record = this.selectedRecord
        const review = label => this.configurationReview.find(field => field.label === label)?.value
        return [
          {
            title: 'label.vmware.import.source.group',
            fields: [
              { label: 'label.migration.source.provider', value: this.$t('label.import.workspace.source.' + this.kvmSource) },
              ...(this.remoteKvm ? [
                { label: 'label.source.credential.select', value: this.credential?.name },
                { label: 'label.hostname', value: this.credentialEndpoint }
              ] : []),
              { label: 'label.virtualmachine', value: record?.name },
              { label: 'label.state', value: record ? this.powerLabel(record) : '' }
            ]
          },
          {
            title: 'label.vmware.import.target',
            fields: [
              { label: this.remoteKvm ? 'label.kvm.import.zone.cluster' : 'label.vmware.import.target.path', value: this.targetPath },
              ...['label.displayname', 'label.compute.offerings', 'label.rootdisk', 'label.network'].map(label => ({ label, value: review(label) }))
            ]
          }
        ]
      }
      const source = this.credential || this.registeredCenter
      const fields = [{ label: this.nutanix ? 'label.source.credential.select' : 'label.vmware.import.source.name', value: source?.name }]
      if (source) {
        fields.push({ label: this.nutanix ? 'label.nutanix.prism.endpoint' : 'label.source.credential.address', value: this.credential?.endpoint || this.registeredCenter?.vcenter })
        fields.push(this.nutanix
          ? { label: 'label.source.api', value: this.$t('label.nutanix.api.v3') }
          : { label: 'label.vcenter.datacenter', value: this.credential?.datacenter || this.registeredCenter?.name })
      }
      if (this.credential) {
        fields.push(
          { label: 'label.source.credential.trust', value: this.$t('label.source.credential.' + this.credential.trustmode) },
          { label: 'label.source.credential.last.check', value: this.$t('label.source.credential.check.' + (this.credential.checkstatus || 'Unchecked')) }
        )
      }
      const groups = [
        { title: 'label.vmware.import.source.group', fields },
        { title: 'label.vmware.import.target', fields: [{ label: 'label.vmware.import.target.path', value: this.targetPath }] }
      ]
      if (this.selectedRecord) {
        const record = this.detail || this.selectedRecord
        groups.push({
          title: 'label.virtualmachine',
          fields: [
            { label: 'label.name', value: record.name },
            { label: 'label.guest.os', value: this.columnText('osdisplayname', record, record.osdisplayname) },
            this.nutanix
              ? { label: 'label.state', value: this.powerLabel(record) }
              : { label: 'label.hostname', value: this.columnText('hostname', record, record.hostname) }
          ]
        })
      }
      return groups
    }
  },
  watch: {
    zoneId: 'resetInventory',
    podId: 'resetInventory',
    clusterId: 'resetInventory',
    managementMode () {
      this.resetInventory()
      this.releaseSelected = []
      this.releaseCanSubmit = false
    },
    step (stage) {
      if (this.management && !this.releaseMode && stage === 2) this.loadInventory()
    }
  },
  beforeUnmount () {
    this.inventoryRequest = null
    this.detailRequest = null
    this.registeredRequest = null
  },
  methods: {
    buildColumns (columns) {
      return columns.map(([label, key, width]) => ({ title: this.$t(label), key, dataIndex: key, width }))
    },
    changeKvmSource (source) {
      if (this.kvmSource === source) return
      this.credential = undefined
      this.resetInventory()
      this.$emit('kvm-source-change', source)
    },
    powerLabel (record) {
      const state = record.powerstate || record.state || ''
      if (state.toLowerCase() === 'poweron') return this.$t('state.running')
      if (state.toLowerCase() === 'poweroff') return this.$t('state.stopped')
      return state
    },
    normalizedName (record) { return record.name?.trim().toLowerCase() || '' },
    canSelect (record) {
      if (!this.wholeInventory) return true
      const name = this.normalizedName(record)
      return !!name && !this.ambiguousNames.has(name)
    },
    vmKey (record) {
      if (this.kvm) {
        return this.canSelect(record) ? JSON.stringify([record.hostid || record.hostname, record.name]) : 'unselectable-' + record.inventoryRow
      }
      if (this.nutanix) {
        if (!this.canSelect(record)) return 'unselectable-' + record.inventoryRow
        return record.sourceinstanceid || record.uuid || record.id || this.normalizedName(record)
      }
      return record.path || JSON.stringify([record.name, record.hostname, record.clustername])
    },
    columnText (key, record, text) {
      if (key === 'disk') return String(record.disk?.length || 0)
      if (key === 'memory' && Number(text) > 0) return this.$bytesToHumanReadableSize(Number(text) * 1024 * 1024)
      if (text) return String(text)
      if (key === 'hostname') return record.host || '-'
      if (key === 'clustername') return record.cluster || '-'
      if (key === 'osdisplayname') return record.operatingsystem || record.ostypename || record.guestosname || '-'
      return '-'
    },
    updateSubmitting (busy) {
      this.submitting = busy
      this.$emit('loading-changed', busy)
    },
    resetInventory () {
      this.inventoryRequest = null
      this.inventoryLoadedKey = ''
      this.inventoryError = false
      this.records = []
      this.total = 0
      this.page = 1
      this.keyword = ''
      this.searchInput = ''
      this.selectVm([])
    },
    changeSourceMode (mode) {
      this.sourceMode = mode
      this.credential = undefined
      this.registeredCenter = undefined
      this.registeredRequest = null
      this.registeredLoading = false
      this.registeredError = false
      this.resetInventory()
      if (mode === 'registered' && this.zoneId) this.changeRegisteredZone(this.zoneId)
    },
    selectCredential (credential) {
      if (this.kvm && this.credential?.id === credential?.id && this.credential?.revision === credential?.revision) return
      this.credential = credential
      this.resetInventory()
    },
    async changeRegisteredZone (zoneId) {
      const request = Symbol('registered-vcenter')
      this.registeredRequest = request
      this.registeredZone = zoneId
      this.registeredCenter = undefined
      this.registeredCenters = []
      this.registeredLoading = true
      this.registeredError = false
      this.resetInventory()
      try {
        const response = await getAPI('listVmwareDcs', { zoneid: zoneId })
        if (this.registeredRequest === request) this.registeredCenters = response.listvmwaredcsresponse?.VMwareDC || []
      } catch (_) {
        if (this.registeredRequest === request) this.registeredError = true
      } finally {
        if (this.registeredRequest === request) this.registeredLoading = false
      }
    },
    selectRegisteredCenter (id) {
      this.registeredCenter = this.registeredCenters.find(center => center.id === id)
      this.resetInventory()
    },
    search (value) {
      const keyword = value.trim()
      if (this.keyword === keyword) return
      this.keyword = keyword
      this.page = 1
      if (!this.wholeInventory) this.loadInventory()
      else if (this.kvm && this.selectedRecord && !this.filteredRecords.includes(this.selectedRecord)) this.selectVm([])
    },
    changePage (page, size) {
      this.page = this.pageSize === size ? page : 1
      this.pageSize = size
      if (!this.wholeInventory) this.loadInventory()
    },
    listSource (params) {
      if (this.localKvm) return getAPI('listUnmanagedInstances', this.sourceParams)
      return (this.credential ? postAPI : getAPI)('listVmsForImport', { ...this.sourceParams, ...params })
    },
    loadInventory (force = false) {
      const key = this.inventoryKey
      if (!key) return
      if (this.inventoryRequest?.key === key) return this.inventoryRequest.promise
      if (!force && this.inventoryLoadedKey === key && !this.inventoryError) return
      const params = this.wholeInventory ? {} : { page: this.page, pagesize: this.pageSize, ...(this.keyword ? { keyword: this.keyword } : {}) }
      const request = markRaw({ key })
      this.inventoryRequest = request
      this.inventoryError = false
      request.promise = this.listSource(params).then(response => {
        if (this.inventoryRequest !== request || this.inventoryKey !== key) return
        const result = (this.localKvm ? response.listunmanagedinstancesresponse : response.listvmsforimportresponse) || {}
        const rows = result.unmanagedinstance || []
        this.records = this.wholeInventory ? rows.map((row, index) => ({ ...row, inventoryRow: index })) : rows
        this.total = result.count || 0
        this.inventoryLoadedKey = key
        if (this.wholeInventory) this.page = Math.min(this.page, Math.max(1, Math.ceil(this.visibleTotal / this.pageSize)))
        if (this.selectedRecord) {
          const selected = this.records.find(record => this.canSelect(record) && this.vmKey(record) === this.vmKey(this.selectedRecord))
          if (!selected) this.selectVm([])
          else if (this.kvm) this.selectedRecord = selected
        }
      }).catch(error => {
        if (this.inventoryRequest !== request) return
        this.inventoryError = true
        const body = error.response?.data
        const detail = Object.values(body || {}).find(value => value?.errortext)?.errortext || ''
        this.inventoryErrorMessage = 'error.fetching.data'
        if (this.remoteKvm) {
          if (/host key|ssh|authentication|permission denied/i.test(detail)) this.inventoryErrorMessage = 'message.kvm.import.ssh.failed'
          else if (/libvirt|certificate|tls/i.test(detail)) this.inventoryErrorMessage = 'message.kvm.import.libvirt.failed'
        }
      }).finally(() => {
        if (this.inventoryRequest === request) this.inventoryRequest = null
      })
      return request.promise
    },
    selectVm (keys) {
      if (keys.length && this.selectedRecord && this.vmKey(this.selectedRecord) === keys[0]) return
      this.selectedRecord = this.visibleRecords.find(record => this.vmKey(record) === keys[0] && this.canSelect(record)) || null
      this.detail = null
      this.adoptionPending = false
      this.configurationReview = []
      this.detailError = false
      this.detailRequest = null
    },
    async invalidateSource () {
      this.selectVm([])
      await this.$refs.frame.moveTo(2)
      this.detailError = true
      await this.loadInventory(true)
    },
    loadDetail () {
      if (this.detail || !this.selectedRecord || !this.sourceParams) return
      if (this.detailRequest) return this.detailRequest.promise
      const selected = this.selectedRecord
      if (this.wholeInventory) {
        this.detail = { ...selected, ostypename: selected.osdisplayname, state: selected.powerstate || selected.state }
        return
      }
      const request = markRaw({})
      this.detailRequest = request
      this.detailError = false
      request.promise = (async () => {
        try {
          const response = await this.listSource({ instancename: selected.name })
          if (this.detailRequest !== request) return
          const records = response.listvmsforimportresponse?.unmanagedinstance || []
          const record = records.find(candidate => this.vmKey(candidate) === this.vmKey(selected)) ||
            (records.length === 1 && records[0].name === selected.name ? records[0] : null)
          if (!record) throw new Error('Selected VMware instance was not returned')
          let mappings = []
          if (record.osid && record.hypervisorversion && 'listGuestOsMapping' in this.$store.getters.apis) {
            const result = await getAPI('listGuestOsMapping', { hypervisor: 'VMware', hypervisorversion: record.hypervisorversion, osnameforhypervisor: record.osid }).catch(() => null)
            mappings = result?.listguestosmappingresponse?.guestosmapping || []
          }
          if (this.detailRequest === request) this.detail = { ...record, ostypename: record.osdisplayname, state: record.powerstate, guestOsMappings: mappings }
        } catch (_) {
          if (this.detailRequest === request) this.detailError = true
        } finally {
          if (this.detailRequest === request) this.detailRequest = null
        }
      })()
      return request.promise
    },
    async validateStep (stage) {
      if (stage === 1) {
        if (!this.sourceParams) return 'message.vmware.import.source.required'
        if (this.management) return ''
        if (this.step === 1 || !this.inventoryLoadedKey) await this.loadInventory()
        return this.inventoryError && this.step === 1
          ? (this.kvm ? this.inventoryErrorMessage : 'error.fetching.data')
          : ''
      }
      if (stage === 2) {
        if (this.releaseMode) return this.releaseSelected.length ? '' : 'message.vmware.import.vm.required'
        if (!this.selectedRecord || !this.canSelect(this.selectedRecord) || this.inventoryLoading) return 'message.vmware.import.vm.required'
        await this.loadDetail()
        return this.detail ? '' : 'message.vmware.import.detail.failed'
      }
      return await this.$refs.configuration?.validateWizardStage(stage) || ''
    }
  }
}
</script>

<style scoped>
.vmware-import-section h2 { margin-bottom: 16px; }
.vmware-import-section--divided { border-top: 1px solid var(--ui-border); margin-top: 18px; padding-top: 20px; }
.vmware-import-section .ant-form-item { margin-bottom: 16px; }
.vmware-import-grid { display: grid; column-gap: 14px; }
.vmware-import-grid--two { grid-template-columns: repeat(2, minmax(0, 1fr)); }
.vmware-import-grid--three { grid-template-columns: repeat(3, minmax(0, 1fr)); }
.kvm-import-endpoint { color: var(--ui-text-secondary); margin: 8px 0 12px; overflow-wrap: anywhere; }
.kvm-import-error { margin-top: 8px; }
:global(.dark-mode) .vmware-import-toolbar :deep(.ant-input-clear-icon) { color: var(--ui-text-secondary); }
.vmware-import-stage--inventory { height: 100%; }
.vmware-import-inventory { height: 100%; min-height: 0; }
.vmware-import-toolbar { display: flex; align-items: center; gap: 8px; flex: none; margin-bottom: 12px; }
.vmware-import-toolbar h2 { margin: 0; white-space: nowrap; }
.vmware-import-toolbar .ant-input-search { width: min(235px, 52%); margin-inline-start: auto; }
.vmware-import-inventory > .ant-alert { margin-block-end: 8px; flex: none; }
.vmware-import-table { border: 1px solid var(--ui-border); border-radius: 4px; }
.vmware-import-summary dl { margin: 0 0 15px; }
.vmware-import-summary dl + dl { padding-top: 14px; border-top: 1px solid var(--ui-border); }
.vmware-import-summary dt { margin-bottom: 10px; color: var(--ui-text-primary); font-weight: 600; }
.vmware-import-summary dd { margin: 0 0 10px; line-height: 1.45; }
.vmware-import-summary dd span { display: block; color: var(--ui-text-secondary); font-size: 12px; }
.vmware-import-summary dd strong { font-weight: 550; color: var(--ui-text-primary); overflow-wrap: anywhere; }
@media (max-width: 765px) {
  .vmware-import-grid { grid-template-columns: 1fr; }
  .vmware-import-summary h2 { display: none; }
  .vmware-import-toolbar { flex-wrap: wrap; }
}
@media (max-width: 480px) {
  .vmware-import-source-mode { display: flex; flex-wrap: wrap; gap: 6px; }
  .vmware-import-source-mode :deep(.ant-radio-button-wrapper) { border: 1px solid var(--ui-border-strong); border-radius: 4px; }
  .vmware-import-source-mode :deep(.ant-radio-button-wrapper)::before { display: none; }
}
</style>
