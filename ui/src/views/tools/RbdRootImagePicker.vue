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
  <section class="rbd-root-image-picker">
    <div class="rbd-root-image-tools">
      <h2 class="resource-create-section-title">{{ $t('label.image.import.rbd.select') }}</h2>
      <a-tooltip :title="$t('label.refresh')">
        <a-button size="small" :aria-label="$t('label.refresh')" :loading="loading" @click="loadInventory(true)">
          <template #icon><ReloadOutlined /></template>
        </a-button>
      </a-tooltip>
      <a-input-search
        v-model:value="searchInput"
        :aria-label="$t('label.image.import.rbd.search')"
        :placeholder="$t('label.image.import.rbd.search')"
        allow-clear
        @search="search"
        @change="event => { if (!event.target.value) search('') }" />
    </div>
    <a-alert v-if="inventoryError" show-icon type="error" :message="$t('message.image.import.rbd.unavailable')" />
    <div class="rbd-root-image-list workspace-list">
      <MoldListTable
        :data-source="visibleRows"
        :columns="columns"
        :row-selection="{ selectedRowKeys: selected ? [selected.path] : [] }"
        :pagination="false"
        :multiple="false"
        :loading="loading"
        row-key="path"
        viewport-scroll
        @change="sortImages"
        @selection-change="select">
        <template #bodyCell="{ column, record, text }">
          <a-tag v-if="column.key === 'inspection'" :color="inspectionTone(record.path)">{{ inspectionLabel(record.path) }}</a-tag>
          <TableOverflowText v-else :text="column.key === 'virtualsize' ? formatSize(text) : text" />
        </template>
        <template #emptyText>
          <Empty :description="$t(keyword ? 'message.vmware.import.search.empty' : 'message.image.import.rbd.empty')" />
        </template>
      </MoldListTable>
      <MoldListPagination :page="page" :page-size="pageSize" :total="filtered.length" :loading="loading" @change="changePage" />
    </div>
    <div class="rbd-root-image-inspection">
      <div class="rbd-root-image-inspection-heading">
        <h2 class="resource-create-section-title">{{ $t('label.image.import.checked') }}</h2>
        <a-button size="small" :loading="checking" :disabled="!selected || loading || checking || !!image" @click="inspect">
          {{ $t('label.image.import.check') }}
        </a-button>
      </div>
      <a-descriptions bordered size="small" :column="1">
        <a-descriptions-item :label="$t('label.image.import.rbd.image')">{{ selected?.name || $t('label.vmware.import.unselected') }}</a-descriptions-item>
        <a-descriptions-item :label="$t('label.image.import.virtual.size')">{{ selected ? formatSize(selected.virtualsize) : '—' }}</a-descriptions-item>
        <a-descriptions-item :label="$t('label.image.import.rbd.result')">
          <strong v-if="image">{{ $t('message.image.import.rbd.ready') }}</strong>
          <strong v-else-if="error" role="alert">{{ $t(error) }}</strong>
          <span v-else>{{ $t(checking ? 'label.in.progress' : 'label.image.import.rbd.unchecked') }}</span>
        </a-descriptions-item>
      </a-descriptions>
    </div>
  </section>
</template>

<script>
import { ReloadOutlined } from '@ant-design/icons-vue'
import { Empty } from 'ant-design-vue'
import { getAPI } from '@/api'
import MoldListTable from '@/components/view/MoldListTable.vue'
import MoldListPagination from '@/components/view/MoldListPagination.vue'
import TableOverflowText from '@/components/view/TableOverflowText.vue'

export default {
  name: 'RbdRootImagePicker',
  components: { Empty, MoldListTable, MoldListPagination, ReloadOutlined, TableOverflowText },
  props: {
    poolId: { type: String, required: true },
    active: Boolean,
    image: Object
  },
  emits: ['candidate', 'confirmed'],
  data () {
    return {
      records: [],
      loaded: false,
      inventoryRequest: null,
      inventoryError: false,
      candidate: null,
      inspectionRequest: null,
      error: '',
      searchInput: '',
      keyword: '',
      page: 1,
      pageSize: this.$store.getters.defaultListViewPageSize || 20,
      sortKey: '',
      sortOrder: ''
    }
  },
  computed: {
    loading () { return Boolean(this.inventoryRequest) },
    checking () { return Boolean(this.inspectionRequest) },
    selected () { return this.candidate },
    columns () {
      const keys = [
        ['name', 'label.image.import.rbd.name'],
        ['virtualsize', 'label.image.import.virtual.size', 136]
      ]
      return [
        ...keys.map(([key, label, width]) => {
          const order = key === this.sortKey ? this.sortOrder : null
          return {
            title: this.$t(label),
            key,
            dataIndex: key,
            width,
            sorter: true,
            sortOrder: order,
            customHeaderCell: () => ({
              tabindex: 0,
              'aria-sort': order ? (order === 'ascend' ? 'ascending' : 'descending') : undefined,
              onKeydown: event => {
                if (event.target !== event.currentTarget || !['Enter', ' '].includes(event.key)) return
                event.preventDefault()
                event.currentTarget.click()
              }
            })
          }
        }),
        { title: this.$t('label.image.import.rbd.inspection'), key: 'inspection', width: 138 }
      ]
    },
    filtered () {
      const term = this.keyword.toLowerCase()
      const rows = this.records.filter(row => row.name.toLowerCase().includes(term))
      if (!this.sortOrder) return rows
      const sign = this.sortOrder === 'ascend' ? 1 : -1
      const compare = this.sortKey === 'virtualsize'
        ? (a, b) => Number(a.virtualsize) - Number(b.virtualsize)
        : (a, b) => a.name.localeCompare(b.name)
      return rows.sort((a, b) => (sign * compare(a, b)) || a.path.localeCompare(b.path))
    },
    visibleRows () {
      const start = (this.page - 1) * this.pageSize
      return this.filtered.slice(start, start + this.pageSize)
    }
  },
  watch: {
    active: {
      immediate: true,
      handler (active) { if (active) this.loadInventory() }
    }
  },
  beforeUnmount () {
    this.inspectionRequest = this.inventoryRequest = null
  },
  methods: {
    formatSize (size) { return Number(size) > 0 ? this.$bytesToHumanReadableSize(Number(size)) : '—' },
    inspectionLabel (path) {
      if (path !== this.selected?.path) return this.$t('label.image.import.rbd.unchecked')
      if (this.image) return this.$t('label.image.import.checked')
      if (this.error) return this.$t('label.image.import.rbd.rejected')
      return this.$t(this.checking ? 'label.in.progress' : 'label.image.import.rbd.unchecked')
    },
    inspectionTone (path) {
      if (path !== this.selected?.path) return undefined
      if (this.image) return 'success'
      return this.error ? 'error' : undefined
    },
    setCandidate (candidate) {
      this.inspectionRequest = null
      this.candidate = candidate
      this.error = ''
      this.$emit('candidate', candidate)
    },
    select ([key]) {
      if (key === this.selected?.path) return
      this.setCandidate(this.visibleRows.find(row => row.path === key) || null)
    },
    search (text) {
      const next = (text || '').trim()
      if (next === this.keyword) return
      this.keyword = next
      this.page = 1
    },
    sortImages (_pagination, _filters, sorter, change) {
      if (change?.action !== 'sort') return
      this.sortKey = sorter.columnKey
      this.sortOrder = sorter.order
      this.page = 1
    },
    changePage (page, size) {
      this.page = size === this.pageSize ? page : 1
      this.pageSize = size
    },
    async loadInventory (refresh = false) {
      if (this.inventoryRequest || (this.loaded && !refresh)) return
      if (refresh) {
        this.setCandidate(null)
        this.page = 1
      }
      const token = Symbol('rbd inventory')
      this.inventoryRequest = token
      this.inventoryError = false
      try {
        const body = await getAPI('listVolumesForImport', { storageid: this.poolId }, { preserveOnFailure: true })
        if (this.inventoryRequest !== token) return
        const rows = body.listvolumesforimportresponse?.volumeforimport || []
        this.records = rows.filter(row => row.path && row.storagetype?.toUpperCase() === 'RBD')
          .map(row => ({ ...row, name: row.name || row.path }))
        this.loaded = true
      } catch (_) {
        if (this.inventoryRequest === token) {
          this.records = []
          this.loaded = false
          this.inventoryError = true
        }
      } finally {
        if (this.inventoryRequest === token) this.inventoryRequest = null
      }
    },
    invalidate (message) {
      this.inspectionRequest = null
      this.$emit('confirmed', null)
      this.error = message
    },
    async inspect () {
      const row = this.selected
      if (!row || this.inspectionRequest || this.image) return
      const token = Symbol('rbd inspection')
      this.inspectionRequest = token
      this.error = ''
      try {
        const { listvolumesforimportresponse: data } = await getAPI('listVolumesForImport', {
          storageid: this.poolId, path: row.path
        }, { preserveOnFailure: true })
        if (this.inspectionRequest !== token) return
        const images = data?.volumeforimport || []
        const [image] = images
        const details = image?.details
        if (images.length === 0) this.error = 'message.image.import.rbd.missing'
        else if (images.length !== 1 || image.path !== row.path || Number(image.virtualsize) !== Number(row.virtualsize)) {
          this.error = 'message.image.import.rbd.changed'
        } else if (String(details?.IS_LOCKED) === 'true') this.error = 'message.image.import.rbd.busy'
        else if (details?.BACKING_FILE) this.error = 'message.image.import.rbd.parent'
        else if (image.storagetype?.toUpperCase() !== 'RBD' || image.format?.toUpperCase() !== 'RAW' ||
            !details?.SOURCE_IDENTITY?.startsWith('rbd:') || Number(image.virtualsize) <= 0) {
          this.error = 'message.image.import.rbd.unavailable'
        } else this.$emit('confirmed', { ...image, format: 'RAW' })
      } catch (error) {
        if (this.inspectionRequest !== token) return
        const detail = Object.values(error.response?.data || {}).find(value => value?.errortext)?.errortext || ''
        if (/changed|mismatch/i.test(detail)) this.error = 'message.image.import.rbd.changed'
        else if (/cannot find|can't find|not found|no such file/i.test(detail)) this.error = 'message.image.import.rbd.missing'
        else this.error = 'message.image.import.rbd.unavailable'
      } finally {
        if (this.inspectionRequest === token) this.inspectionRequest = null
      }
    }
  }
}
</script>

<style scoped>
.rbd-root-image-picker { display: grid; grid-template-rows: auto minmax(10rem, 1fr) auto; gap: 12px; min-height: 24rem; height: 100%; }
.rbd-root-image-picker > .ant-alert { grid-row: 2; }
.rbd-root-image-picker:has(> .ant-alert) { grid-template-rows: auto auto minmax(10rem, 1fr) auto; }
.rbd-root-image-tools, .rbd-root-image-inspection-heading { display: flex; align-items: center; gap: 8px; }
.rbd-root-image-tools h2, .rbd-root-image-inspection-heading h2 { margin: 0; }
.rbd-root-image-tools :deep(.ant-input-search) { margin-inline-start: auto; width: min(252px, 52%); }
:global(.dark-mode) .rbd-root-image-tools :deep(.ant-input-clear-icon) { color: var(--ui-text-secondary); }
.rbd-root-image-list { min-height: 0; border: 1px solid var(--ui-border); border-radius: 4px; }
.rbd-root-image-inspection-heading { justify-content: space-between; margin-bottom: 8px; }
.rbd-root-image-inspection :deep(.ant-descriptions-item-label) { width: 132px; }
.rbd-root-image-inspection [role="alert"] { color: var(--ui-error-text); }
@media (max-width: 600px) {
  .rbd-root-image-tools { flex-wrap: wrap; }
  .rbd-root-image-tools :deep(.ant-input-search) { width: 100%; }
}
</style>
