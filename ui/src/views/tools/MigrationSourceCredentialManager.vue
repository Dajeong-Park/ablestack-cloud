<template>
  <MoldDialog size="xl" :title="$t('label.import.workspace.credentials')" class="migration-credential-manager" @cancel="$emit('close')">
    <div class="source-profile-toolbar">
      <a-select v-model:value="provider" :aria-label="$t('label.migration.source.provider')" :options="providerOptions" @change="applyQuery" />
      <a-input-search v-model:value="search" :aria-label="$t('label.source.credential.search')" :placeholder="$t('label.source.credential.search')" allow-clear @search="applyQuery" />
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
    <div class="source-profile-row-actions">
      <a-button v-if="may('test')" size="small" :loading="action === 'test'" :disabled="!selected || !!action" @click="runAction('test')">{{ $t('label.source.credential.check') }}</a-button>
      <a-button v-if="may('update') && may('test')" ref="edit" size="small" :disabled="!selected || !!action" @click="openEditor(selected)">{{ $t('label.edit') }}</a-button>
      <a-button v-if="may('update')" size="small" :disabled="!selected || !!action" @click="runAction('update', { active: !selected.active })">
        {{ $t(selected?.active === false ? 'label.enable' : 'label.disable') }}
      </a-button>
      <a-button v-if="may('delete')" size="small" danger :disabled="!selected || !!action" @click="deleteOpen = true">{{ $t('label.delete') }}</a-button>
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
    <MoldDialog v-if="deleteOpen" size="sm" :title="$t('label.source.credential.delete')" @cancel="deleteOpen = false">
      <p>{{ $t('message.source.credential.delete', [selected?.name]) }}</p>
      <template #footer>
        <a-button :disabled="!!action" @click="deleteOpen = false">{{ $t('label.cancel') }}</a-button>
        <a-button danger type="primary" :loading="action === 'delete'" @click="runAction('delete')">{{ $t('label.delete') }}</a-button>
      </template>
    </MoldDialog>
  </MoldDialog>
</template>

<script>
import { markRaw } from 'vue'
import { Empty } from 'ant-design-vue'
import { getAPI, postAPI } from '@/api'
import MoldDialog from '@/components/view/MoldDialog.vue'
import MoldListTable from '@/components/view/MoldListTable.vue'
import MoldListPagination from '@/components/view/MoldListPagination.vue'
import TableOverflowText from '@/components/view/TableOverflowText.vue'
import Status from '@/components/widgets/Status.vue'
import MigrationSourceCredentialEditor from './MigrationSourceCredentialEditor.vue'

export default {
  name: 'MigrationSourceCredentialManager',
  components: { Empty, MoldDialog, MoldListTable, MoldListPagination, TableOverflowText, Status, MigrationSourceCredentialEditor },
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
      deleteOpen: false,
      action: ''
    }
  },
  computed: {
    columns () {
      return [
        ['label.name', 'name'], ['label.migration.source.provider', 'provider', 170],
        ['label.source.credential.address', 'endpoint', 290], ['label.source.credential.usage', 'active', 100],
        ['label.source.credential.last.check', 'checkstatus', 216]
      ].map(([label, key, width]) => ({ title: this.$t(label), dataIndex: key, key, ...(width ? { width } : {}) }))
    },
    providerOptions () {
      return [{ value: '', label: this.$t('label.all') }, ...['vmware', 'nutanix', 'kvm'].map(value => ({
        value, label: this.$t('label.source.credential.provider.' + value)
      }))]
    },
    selected () { return this.rows.find(record => record.id === this.selectedIds[0]) }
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
    async refresh (selectId) {
      const params = { page: this.page, pagesize: this.pageSize }
      if (this.provider) params.provider = this.provider
      if (this.search.trim()) params.keyword = this.search.trim()
      const key = JSON.stringify(params)
      if (this.request?.key === key && !selectId) return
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
      const button = this.editorRecord ? 'edit' : 'register'
      this.editorOpen = false
      this.editorRecord = null
      this.$nextTick(() => this.$refs[button]?.$el?.focus())
    },
    saved (record) {
      this.closeEditor()
      this.refresh(record.id)
    },
    async runAction (kind, options = {}) {
      if (!this.selected || this.action) return
      const { id, revision } = this.selected
      this.action = kind
      try {
        await postAPI(kind + 'MigrationSourceCredential', { id, revision, ...(this.zoneId ? { zoneid: this.zoneId } : {}), ...options })
        if (kind === 'delete') this.deleteOpen = false
        this.refresh(id)
      } catch (error) {
        this.$notifyError(error)
      } finally {
        this.action = ''
      }
    }
  }
}
</script>

<style>
.source-profile-toolbar, .source-profile-row-actions { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; margin-block-end: 12px; }
.source-profile-toolbar > .ant-select { width: 160px; }
.source-profile-toolbar > .ant-input-search { width: min(240px, 100%); }
.source-profile-toolbar > .ant-btn { margin-inline-start: auto; }
.source-credential-list { min-height: 220px; }
.source-credential-table { border: 1px solid var(--ui-border); border-radius: 4px; }
.migration-credential-manager .ant-modal-body { min-height: min(340px, 52vh); }
@media (max-width: 600px) { .source-profile-toolbar > .ant-btn { margin-inline-start: 0; } }
</style>
