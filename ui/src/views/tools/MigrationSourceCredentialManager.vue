<!--
  Licensed to the Apache Software Foundation (ASF) under one
  or more contributor license agreements.  See the NOTICE file
  distributed with this work for additional information
  regarding copyright ownership.  The ASF licenses this file
  to you under the Apache License, Version 2.0 (the
  "License"); you may not use this file except in compliance
  with the License.  You may obtain a copy of the License at

  http://www.apache.org/licenses/LICENSE-2.0

  Unless required by applicable law or agreed to in writing,
  software distributed under the License is distributed on an
  "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
  KIND, either express or implied.  See the License for the
  specific language governing permissions and limitations
  under the License.
-->

<template>
  <MoldDialog size="xl" :title="$t('label.import.workspace.credentials')" class="migration-credential-manager" @cancel="$emit('close')">
    <div class="source-profile-toolbar">
      <a-select v-model:value="provider" :aria-label="$t('label.migration.source.provider')" :options="providerOptions" @change="applyQuery" />
      <a-input-search ref="search" v-model:value="search" :aria-label="$t('label.source.credential.search')" :placeholder="$t('label.source.credential.search')" allow-clear @search="applyQuery" />
      <a-button
        v-if="may('register') && may('test')"
        ref="register"
        shape="round"
        type="primary"
        :aria-label="$t('label.source.credential.register')"
        @click="openEditor(null)">
        <template #icon><plus-outlined /></template>
        {{ $t('label.source.credential.register') }}
      </a-button>
    </div>
    <a-alert v-if="readError" type="error" show-icon :message="$t('error.fetching.data')" />
    <div class="workspace-list source-credential-list">
      <MoldListTable
        :columns="columns"
        class="source-credential-table"
        :data-source="rows"
        :loading="loading && !loaded"
        row-key="id"
        :multiple="false"
        :row-selection="{ selectedRowKeys: selectedIds }"
        :pagination="false"
        @selection-change="selectedIds = $event">
        <template #bodyCell="{ column, text, record }">
          <a v-if="column.key === 'name'" href="#" @click.stop.prevent="selectedIds = [record.id]"><TableOverflowText :text="text" /></a>
          <TableOverflowText v-else-if="column.key === 'provider'" :text="$t('label.source.credential.provider.' + text)" />
          <TableOverflowText v-else-if="column.key === 'endpoint'" :text="record.provider === 'kvm' ? text + ':' + record.sshport : text" />
          <status
            v-else-if="column.key === 'active'"
            :text="record.active ? 'Enabled' : 'Disabled'"
            :display-label="$t(record.active ? 'label.active' : 'label.inactive')"
            :show-tooltip="false"
            display-text />
          <TableOverflowText v-else-if="column.key === 'checkstatus'" :text="checkLabel(record)" />
          <a-dropdown v-else-if="column.key === 'actions'" :trigger="['click']" placement="bottomRight">
            <a-button
              :id="'migration-credential-actions-' + record.id"
              class="source-credential-row-action"
              size="small"
              :aria-label="$t('label.source.credential.row.actions', [record.name])"
              aria-haspopup="menu"
              :loading="action?.id === record.id"
              :disabled="!!action"
              @click.stop>
              <template #icon><MoreOutlined /></template>
            </a-button>
            <template #overlay>
              <a-menu @click="({ key }) => runRowAction(record, key)">
                <a-menu-item v-if="may('test')" key="test">{{ $t('label.source.credential.check') }}</a-menu-item>
                <a-menu-item v-if="may('update') && may('test')" key="edit">{{ $t('label.edit') }}</a-menu-item>
                <a-menu-item v-if="may('update')" key="update">{{ $t(record.active ? 'label.disable' : 'label.enable') }}</a-menu-item>
                <a-menu-item v-if="may('delete')" key="delete" danger>
                  <span class="source-credential-delete-action">{{ $t('label.delete') }}</span>
                </a-menu-item>
              </a-menu>
            </template>
          </a-dropdown>
        </template>
        <template #emptyText><Empty :description="$t('label.source.credential.empty')" /></template>
      </MoldListTable>
      <MoldListPagination
        :page="page"
        :page-size="pageSize"
        :total="total"
        :loading="loading"
        @change="changePage" />
    </div>
    <template #footer><a-button @click="$emit('close')">{{ $t('label.close') }}</a-button></template>
    <MigrationSourceCredentialEditor
      v-if="editorOpen"
      :record="editorRecord"
      :preferred-provider="provider"
      :zone-id="zoneId"
      @saved="saved"
      @cancel="closeEditor" />
    <MoldDialog v-if="deleteRecord" size="sm" :title="$t('label.source.credential.delete')" @cancel="closeDelete">
      <p>{{ $t('message.source.credential.delete', [deleteRecord.name]) }}</p>
      <template #footer>
        <a-button :disabled="!!action" @click="closeDelete">{{ $t('label.cancel') }}</a-button>
        <a-button danger type="primary" :loading="action?.kind === 'delete'" @click="runAction(deleteRecord, 'delete')">{{ $t('label.delete') }}</a-button>
      </template>
    </MoldDialog>
  </MoldDialog>
</template>

<script>
import { markRaw } from 'vue'
import { Empty } from 'ant-design-vue'
import { MoreOutlined } from '@ant-design/icons-vue'
import { getAPI, postAPI } from '@/api'
import MoldDialog from '@/components/view/MoldDialog.vue'
import MoldListTable from '@/components/view/MoldListTable.vue'
import MoldListPagination from '@/components/view/MoldListPagination.vue'
import TableOverflowText from '@/components/view/TableOverflowText.vue'
import Status from '@/components/widgets/Status.vue'
import MigrationSourceCredentialEditor from './MigrationSourceCredentialEditor.vue'

export default {
  name: 'MigrationSourceCredentialManager',
  components: { Empty, MoreOutlined, MoldDialog, MoldListTable, MoldListPagination, TableOverflowText, Status, MigrationSourceCredentialEditor },
  props: { zoneId: String },
  emits: ['close'],
  data () {
    return {
      provider: '',
      search: '',
      rows: [],
      page: 1,
      pageSize: this.$store.getters.defaultListViewPageSize || 20,
      total: 0,
      loaded: false,
      loading: false,
      readError: false,
      request: null,
      selectedIds: [],
      editorOpen: false,
      editorRecord: null,
      deleteRecord: null,
      action: null
    }
  },
  computed: {
    columns () {
      const columns = [
        ['label.name', 'name'], ['label.migration.source.provider', 'provider', 170],
        ['label.source.credential.address', 'endpoint', 290], ['label.source.credential.usage', 'active', 100],
        ['label.source.credential.last.check', 'checkstatus', 216]
      ].map(([label, key, width]) => ({ title: this.$t(label), dataIndex: key, key, ...(width ? { width } : {}) }))
      if (this.may('test') || this.may('update') || this.may('delete')) {
        columns.push({ title: this.$t('label.actions'), key: 'actions', width: 80, align: 'center', fixed: 'right' })
      }
      return columns
    },
    providerOptions () {
      return [{ value: '', label: this.$t('label.all') }, ...['vmware', 'nutanix', 'kvm'].map(value => ({
        value, label: this.$t('label.source.credential.provider.' + value)
      }))]
    }
  },
  mounted () { this.refresh() },
  beforeUnmount () { this.request = null },
  methods: {
    may (action) { return (action + 'MigrationSourceCredential') in (this.$store.getters.apis || {}) },
    checkLabel (record) {
      const label = this.$t('label.source.credential.check.' + (record.checkstatus || 'Unchecked'))
      return record.checked ? label + ' · ' + this.$toLocaleDate(record.checked) : label
    },
    applyQuery () { this.page = 1; this.refresh() },
    changePage (page, size) {
      this.page = size === this.pageSize ? page : 1
      this.pageSize = size
      this.refresh()
    },
    async refresh (selectId, force = false) {
      const params = { page: this.page, pagesize: this.pageSize }
      if (this.provider) params.provider = this.provider
      if (this.search.trim()) params.keyword = this.search.trim()
      const key = JSON.stringify(params)
      if (this.request?.key === key && !force) return
      const request = markRaw({ key })
      this.request = request
      this.loading = true
      try {
        const response = await getAPI('listMigrationSourceCredentials', params)
        if (this.request !== request) return
        const body = response.listmigrationsourcecredentialsresponse || {}
        this.rows = body.migrationsourcecredential || []
        this.total = body.count || 0
        this.readError = false
        this.loaded = true
        const lastPage = Math.max(1, Math.ceil(this.total / this.pageSize))
        if (this.page > lastPage) {
          this.page = lastPage
          this.refresh(selectId)
          return
        }
        const selected = selectId || this.selectedIds[0]
        this.selectedIds = this.rows.some(row => row.id === selected) ? [selected] : []
      } catch (error) {
        if (this.request === request) this.readError = true
      } finally {
        if (this.request === request) {
          this.request = null
          this.loading = false
        }
      }
    },
    openEditor (record) { this.editorRecord = record; this.editorOpen = true },
    closeEditor () {
      const id = this.editorRecord?.id
      this.editorOpen = false
      this.editorRecord = null
      if (id) this.focusRowAction(id)
      else this.$nextTick(() => this.$refs.register?.$el?.focus())
    },
    saved (record) {
      const isNew = !this.editorRecord
      this.closeEditor()
      this.refresh(isNew ? record.id : undefined, true)
    },
    closeDelete () {
      if (this.action) return
      const id = this.deleteRecord.id
      this.deleteRecord = null
      this.focusRowAction(id)
    },
    focusRowAction (id) {
      this.$nextTick(() => {
        const button = document.getElementById('migration-credential-actions-' + id)
        if (button) button.focus({ preventScroll: true })
        else if (this.$refs.search) this.$refs.search.focus()
      })
    },
    runRowAction (record, kind) {
      if (this.action) return
      if (kind === 'edit') this.openEditor(record)
      else if (kind === 'delete') this.deleteRecord = record
      else if (kind === 'update') this.runAction(record, kind, { active: !record.active })
      else this.runAction(record, kind)
    },
    async runAction (record, kind, options = {}) {
      if (this.action) return
      const { id, revision } = record
      this.action = { id, kind }
      try {
        await postAPI(kind + 'MigrationSourceCredential', { id, revision, ...(this.zoneId ? { zoneid: this.zoneId } : {}), ...options })
        if (kind === 'delete') this.deleteRecord = null
        await this.refresh(undefined, true)
      } catch (error) {
        this.$notifyError(error)
      } finally {
        this.action = null
        if (this.deleteRecord?.id !== id) this.focusRowAction(id)
      }
    }
  }
}
</script>

<style>
.source-profile-toolbar { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; margin-block-end: 12px; }
.source-profile-toolbar > .ant-select { width: 160px; }
.source-profile-toolbar > .ant-input-search { width: min(240px, 100%); }
.source-profile-toolbar > .ant-btn { margin-inline-start: auto; }
.source-credential-delete-action { color: var(--ui-error-text); }
.source-credential-list { min-height: 220px; }
.source-credential-table { border: 1px solid var(--ui-border); border-radius: 4px; }
.migration-credential-manager .ant-modal-body { min-height: min(340px, 52vh); }
@media (max-width: 600px) { .source-profile-toolbar > .ant-btn { margin-inline-start: 0; } }
</style>
