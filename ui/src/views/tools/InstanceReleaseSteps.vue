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
  <section v-if="step === 2" class="instance-release-inventory workspace-list" :aria-label="$t('label.instance.management.inventory')">
    <div class="instance-release-toolbar">
      <h2 class="resource-create-section-title">{{ $t('label.instance.management.inventory') }}</h2>
      <a-tooltip :title="$t('label.refresh')">
        <a-button size="small" :loading="loading" :aria-label="$t('label.refresh')" @click="loadInventory(true)">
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
    <a-alert v-if="inventoryError" type="error" show-icon :message="$t('error.fetching.data')">
      <template #action><a-button size="small" @click="loadInventory(true)">{{ $t('label.retry') }}</a-button></template>
    </a-alert>
    <MoldListTable
      class="instance-release-table"
      :columns="columns"
      :data-source="records"
      :row-selection="rowSelection"
      :custom-row="rowEvents"
      :loading="loading"
      :pagination="false"
      row-key="id"
      viewport-scroll
      @selection-change="selectRows">
      <template #bodyCell="{ column, record, text }">
        <Status v-if="column.key === 'state'" :text="record.state" display-text />
        <TableOverflowText v-else :text="String(text || '—')" />
      </template>
      <template #emptyText>
        <Empty :description="$t(keyword ? 'message.vmware.import.search.empty' : 'label.instance.management.empty')" />
      </template>
      <template #footer>
        <span aria-live="polite">{{ $t('label.items.selected.count', [selected.length]) }}</span>
      </template>
    </MoldListTable>
    <MoldListPagination :page="page" :page-size="pageSize" :total="total" :loading="loading" @change="changePage" />
  </section>
  <section v-if="step === 3" class="instance-release-review" data-wizard-step="3">
    <h2 class="resource-create-section-title">{{ $t('label.instance.management.review.release') }}</h2>
    <a-alert type="warning" show-icon :message="$t('message.instance.management.release.impact')" />
    <a-descriptions bordered size="small" :column="1">
      <a-descriptions-item :label="$t('label.instance.management.scope')">{{ scope }}</a-descriptions-item>
      <a-descriptions-item :label="$t('label.instance.management.selected')">{{ $t('label.items.selected.count', [selected.length]) }}</a-descriptions-item>
    </a-descriptions>
    <MoldListTable
      :columns="reviewColumns"
      :data-source="selected"
      :show-selection="false"
      :pagination="false"
      row-key="id">
      <template #bodyCell="{ column, record, text }">
        <Status v-if="column.key === 'state'" :text="record.state" display-text />
        <div v-else-if="column.key === 'result'">
          <TableOverflowText :text="resultText(record.id)" />
          <TableOverflowText v-if="outcomes[record.id]?.detail" :text="outcomes[record.id].detail" />
        </div>
        <TableOverflowText v-else :text="String(text || '—')" />
      </template>
    </MoldListTable>
    <a-alert v-if="hasFailure" show-icon type="error" :message="$t('message.instance.management.release.failed')" />
    <a-alert v-if="hasUnknown" show-icon type="warning" :message="$t('message.instance.management.release.unknown')">
      <template #action>
        <a-button size="small" :disabled="submitting" @click="checkSubmission">{{ $t('label.instance.management.check') }}</a-button>
      </template>
    </a-alert>
  </section>
</template>

<script>
import { markRaw } from 'vue'
import { ReloadOutlined } from '@ant-design/icons-vue'
import { Empty } from 'ant-design-vue'
import { getAPI, postAPI } from '@/api'
import MoldListTable from '@/components/view/MoldListTable.vue'
import MoldListPagination from '@/components/view/MoldListPagination.vue'
import Status from '@/components/widgets/Status.vue'
import TableOverflowText from '@/components/view/TableOverflowText.vue'
import { importWorkspaceRequest } from '@/utils/importWorkspaceRequest'
import { isListRowClick } from '@/utils/moldListSelection'

function apiDetail (error) {
  return Object.values(error?.response?.data || {}).find(value => value?.errortext)?.errortext
}

export default {
  name: 'InstanceReleaseSteps',
  components: { Empty, MoldListPagination, MoldListTable, ReloadOutlined, Status, TableOverflowText },
  props: {
    clusterId: String,
    scope: String,
    step: Number
  },
  emits: ['selection', 'loading', 'submitted', 'workspace-changed', 'can-submit'],
  data () {
    return {
      page: 1,
      pageSize: this.$store.getters.defaultListViewPageSize || 20,
      searchInput: '',
      keyword: '',
      records: [],
      total: 0,
      request: null,
      loadedKey: '',
      inventoryError: false,
      selection: {},
      outcomes: {},
      submitting: false
    }
  },
  computed: {
    loading () { return !!this.request },
    selected () { return Object.values(this.selection) },
    columns () {
      return [
        ['label.name', 'name', 184], ['label.instancename', 'instancename', 133],
        ['label.state', 'state', 130], ['label.hostname', 'hostname', 125],
        ['label.templatename', 'templatename', 143]
      ].map(([label, key, width]) => ({ title: this.$t(label), key, dataIndex: key, width }))
    },
    reviewColumns () {
      return [
        ...this.columns.filter(column => ['name', 'state', 'hostname'].includes(column.key)),
        { title: this.$t('label.instance.management.result'), key: 'result', width: 170 }
      ]
    },
    params () {
      return {
        listall: true,
        clusterid: this.clusterId,
        page: this.page,
        pagesize: this.pageSize,
        ...(this.keyword ? { keyword: this.keyword } : {})
      }
    },
    rowSelection () {
      return {
        selectedRowKeys: this.records.filter(record => this.selection[record.id]).map(record => record.id),
        getCheckboxProps: record => ({ disabled: !this.selectable(record) || !!this.outcomes[record.id] })
      }
    },
    hasFailure () { return this.selected.some(vm => this.outcomes[vm.id]?.state === 'failed') },
    hasUnknown () { return this.selected.some(vm => this.outcomes[vm.id]?.state === 'unknown') },
    pendingRecords () {
      return this.selected.filter(vm => !this.outcomes[vm.id] || this.outcomes[vm.id].state === 'failed')
    },
    canSubmit () { return !this.submitting && !this.hasUnknown && this.pendingRecords.length > 0 }
  },
  watch: {
    step (value) {
      if (value === 2) this.loadInventory()
    },
    selected: {
      immediate: true,
      handler (rows) { this.$emit('selection', rows) }
    },
    canSubmit: {
      immediate: true,
      handler (enabled) { this.$emit('can-submit', enabled) }
    },
    submitting (value) { this.$emit('loading', value) }
  },
  beforeUnmount () { this.request = null },
  methods: {
    vmName (record) { return record.displayname || record.name },
    selectable (record) { return ['Running', 'Stopped'].includes(record.state) },
    resultText (id) {
      const state = this.outcomes[id]?.state
      return this.$t('label.instance.management.result.' + (state || 'ready'))
    },
    rowEvents (record) {
      return {
        onClick: event => {
          if (!isListRowClick(event) || event.ctrlKey || event.metaKey || event.shiftKey ||
              !this.selectable(record) || this.outcomes[record.id]) return
          this.selection = Object.fromEntries(this.selected
            .filter(vm => this.outcomes[vm.id] || this.records.some(row => row.id === vm.id))
            .map(vm => [vm.id, vm]))
        }
      }
    },
    selectRows (keys, rows) {
      const next = { ...this.selection }
      for (const row of this.records) {
        if (!keys.includes(row.id) && !this.outcomes[row.id]) delete next[row.id]
      }
      for (const row of rows) next[row.id] = row
      this.selection = next
    },
    search (value) {
      const keyword = (value || '').trim()
      if (this.keyword === keyword) return
      this.keyword = keyword
      this.page = 1
      this.loadInventory()
    },
    changePage (page, size) {
      this.page = this.pageSize === size ? page : 1
      this.pageSize = size
      this.loadInventory()
    },
    loadInventory (force = false) {
      if (!this.clusterId) return
      const key = JSON.stringify(this.params)
      if (this.request?.key === key) return this.request.promise
      if (!force && !this.request && this.loadedKey === key && !this.inventoryError) return
      const request = markRaw({ key })
      this.request = request
      this.inventoryError = false
      request.promise = getAPI('listVirtualMachines', { ...this.params }, { preserveOnFailure: true }).then(response => {
        if (this.request !== request || JSON.stringify(this.params) !== key) return
        const result = response.listvirtualmachinesresponse || {}
        const records = (result.virtualmachine || []).map(record => ({ ...record, name: this.vmName(record) }))
        const next = { ...this.selection }
        for (const record of records) {
          if (!next[record.id] || this.outcomes[record.id]) continue
          if (this.selectable(record)) next[record.id] = record
          else delete next[record.id]
        }
        this.selection = next
        this.records = records
        this.total = result.count || 0
        this.loadedKey = key
      }).catch(() => {
        if (this.request === request) {
          this.records = []
          this.inventoryError = true
        }
      }).finally(() => {
        if (this.request === request) this.request = null
      })
      return request.promise
    },
    async submit () {
      if (this.step !== 3 || !this.canSubmit) return
      this.submitting = true
      try {
        await Promise.all(this.pendingRecords.map(vm => this.release(vm)))
        this.finish()
      } finally {
        this.submitting = false
      }
    },
    async release (vm) {
      const request = importWorkspaceRequest('unmanage-vm')
      let jobId
      if (this.outcomes[vm.id]) {
        try {
          const response = await getAPI('listVirtualMachines', {
            id: vm.id, clusterid: this.clusterId, listall: true
          }, { preserveOnFailure: true })
          const current = response.listvirtualmachinesresponse?.virtualmachine?.[0]
          if (!current || !this.selectable(current)) {
            this.outcomes[vm.id] = { state: 'failed', detail: this.$t('message.instance.management.release.ineligible') }
            return
          }
        } catch (_) {
          this.outcomes[vm.id] = { state: 'failed', detail: this.$t('error.fetching.data') }
          return
        }
      }
      try {
        const response = await postAPI('unmanageVirtualMachine', { id: vm.id, ...request }, { preserveOnFailure: true })
        jobId = response.unmanagevirtualmachineresponse?.jobid
      } catch (error) {
        const detail = apiDetail(error)
        if (detail && error.response.status < 500) {
          this.outcomes[vm.id] = { state: 'failed', detail }
          return
        }
      }
      this.outcomes[vm.id] = { id: jobId || request.customjobid, state: 'unknown' }
      this.$emit('workspace-changed')
      await this.checkResult(vm, !!jobId)
    },
    async checkResult (vm, poll = false) {
      const { id } = this.outcomes[vm.id]
      try {
        const response = poll
          ? await this.$pollJob({
            jobId: id,
            title: this.$t('label.unmanage.instance'),
            description: this.vmName(vm),
            loadingMessage: this.$t('label.in.progress'),
            catchMessage: this.$t('error.fetching.async.job.result'),
            successMessage: this.$t('message.success.unmanage.instance')
          })
          : (await getAPI('queryAsyncJobResult', { jobid: id }, { preserveOnFailure: true })).queryasyncjobresultresponse
        if (response?.jobstatus === 1) this.outcomes[vm.id] = { id, state: 'completed' }
        if (response?.jobstatus === 2) this.outcomes[vm.id] = { id, state: 'failed', detail: response.jobresult?.errortext }
        if (response?.jobstatus === 0 && !poll) await this.checkResult(vm, true)
      } catch (_) {
        // Keep the request ID so a connection failure does not resubmit a VM.
      }
      this.$emit('workspace-changed')
    },
    async checkSubmission () {
      if (this.submitting) return
      this.submitting = true
      try {
        await Promise.all(this.selected.filter(vm => this.outcomes[vm.id]?.state === 'unknown').map(vm => this.checkResult(vm)))
        this.finish()
      } finally {
        this.submitting = false
      }
    },
    finish () {
      if (this.selected.length && this.selected.every(vm => this.outcomes[vm.id]?.state === 'completed')) this.$emit('submitted')
    }
  }
}
</script>

<style scoped>
.instance-release-inventory { height: 100%; min-height: 0; }
.instance-release-toolbar { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; flex: none; margin-bottom: 12px; }
.instance-release-toolbar h2 { margin: 0; }
.instance-release-toolbar .ant-input-search { width: min(235px, 100%); margin-inline-start: auto; }
.instance-release-inventory > .ant-alert { margin-block-end: 8px; flex: none; }
.instance-release-table { border: 1px solid var(--ui-border); border-radius: 4px; }
.instance-release-review { display: grid; gap: 12px; }
.instance-release-review h2 { margin-bottom: 0; }
</style>
