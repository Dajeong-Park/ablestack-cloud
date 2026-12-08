<!--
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
-->
<template>
  <div>
    <div class="detail-tab-toolbar">
      <a-button :loading="loading || !!listRefreshing" @click="fetchData">
        <template #icon><ReloadOutlined /></template>
        {{ $t('label.refresh') }}
      </a-button>
      <dr-sync-history-retention v-if="hasHistoryRetention" :key="planId" :plan-id="planId" @saved="refreshHistory" />
      <dr-checkpoint-manager :planId="planId" toolbar />
      <slot name="filters" />
    </div>
    <a-alert v-if="loadError" type="warning" show-icon class="detail-tab-notice" :message="loadError">
      <template #description>
        <span v-if="listLastUpdated">{{ $t('message.dr.last.successful.read', { time: $toLocaleDate(new Date(listLastUpdated).toISOString()) }) }}</span>
      </template>
    </a-alert>
    <mold-list-table
      detail-tab
      :show-selection="false"
      v-if="!loadError || loadedPage"
      size="middle"
      :loading="loading"
      :columns="columns"
      :dataSource="checkpoints"
      :rowKey="record => record.id"
      :scroll="{ x: 1320 }"
      :pagination="pagination"
      @change="changePage">
      <template #bodyCell="{ column, text, record }">
        <template v-if="column.key === 'state'">
          <dr-status-pill v-if="hasDrValue(text)" :status="text" />
          <span v-else>{{ $t('label.dr.value.unreported') }}</span>
        </template>
        <template v-else-if="column.key === 'effectivemode' && record.modedecisioncode === 'REUSED_VERIFIED'">
          {{ $t('label.dr.checkpoint.reused') }}
        </template>
        <template v-else-if="column.key === 'targetreadyrposeconds' || column.key === 'sourcerposeconds'">
          {{ formatSeconds(text) }}
        </template>
        <template v-else-if="byteColumns.includes(column.key)">
          {{ formatBytes(text) }}
        </template>
        <template v-else-if="column.key === 'durationms'">
          {{ formatDuration(text) }}
        </template>
        <template v-else-if="column.key === 'incrementalverified'">
          {{ text === true ? $t('label.yes') : text === false ? $t('label.no') : $t('label.dr.value.unreported') }}
        </template>
        <template v-else-if="column.key === 'automaticreseed'">
          {{ text === true ? $t('label.yes') : text === false ? $t('label.no') : $t('label.dr.value.unreported') }}
        </template>
        <template v-else-if="column.key === 'transferratio'">
          {{ formatTransferRatio(text) }}
        </template>
        <template v-else-if="column.key === 'metricsestimated'">
          {{ text === true ? $t('label.dr.metrics.estimated') : text === false ? $t('label.dr.metrics.measured') : $t('label.dr.value.unreported') }}
        </template>
        <template v-else>{{ hasDrValue(text) ? text : $t('label.dr.value.unreported') }}</template>
      </template>
    </mold-list-table>
    <a-alert
      type="info"
      show-icon
      class="cross-dr-checkpoint-note"
      :message="$t('message.dr.sync.checkpoint.help')" />
  </div>
</template>

<script>
import MoldListTable from '@/components/view/MoldListTable.vue'
import { DR_CHECKPOINT_SEQUENCE_COLUMN } from '@/utils/dr/historyColumns'
import { detailTabContext, detailTabDenied, detailTabError } from '@/utils/detailTabData'
import { drNumericValue, hasDrValue } from '@/utils/dr/displayValue'
import { listRefreshMixin } from '@/utils/listRefreshMixin'
import DrCheckpointManager from '@/components/dr/DrCheckpointManager.vue'
import DrStatusPill from '@/components/dr/DrStatusPill.vue'
import DrSyncHistoryRetention from '@/components/dr/DrSyncHistoryRetention.vue'
import { listDrRestorePoints, listDrSyncCheckpoints } from '@/api/dr'

export default {
  mixins: [listRefreshMixin(['fetchData'], {
    scopeKey: vm => [vm.checkpointContext, vm.requestedPage]
  })],
  name: 'DrSyncCheckpointsTab',
  components: { MoldListTable, DrStatusPill, DrCheckpointManager, DrSyncHistoryRetention },
  props: {
    planId: { type: String, required: true },
    planDirection: { type: String, default: '' },
    refreshKey: { type: Number, default: 0 }
  },
  data () {
    return {
      loading: false,
      loadedPage: false,
      page: 1,
      requestedPage: 1,
      pageSize: 10,
      total: 0,
      checkpoints: [],
      loadError: '',
      byteColumns: ['changedbytes', 'sourcereadbytes', 'targetwrittenbytes', 'transferpayloadbytes', 'throughputbps'],
      columns: [
        { ...DR_CHECKPOINT_SEQUENCE_COLUMN, title: this.$t('label.dr.checkpoint.sequence') },
        { key: 'state', title: this.$t('label.state'), dataIndex: 'state' },
        { key: 'requestedmode', title: this.$t('label.dr.requested.mode'), dataIndex: 'requestedmode' },
        { key: 'effectivemode', title: this.$t('label.dr.effective.mode'), dataIndex: 'effectivemode' },
        { key: 'automaticreseed', title: this.$t('label.dr.automatic.reseed'), dataIndex: 'automaticreseed' },
        { key: 'reseedreason', title: this.$t('label.dr.reseed.reason'), dataIndex: 'reseedreason' },
        { key: 'incrementalverified', title: this.$t('label.dr.incremental.verified'), dataIndex: 'incrementalverified' },
        { key: 'metricsestimated', title: this.$t('label.dr.metrics.kind'), dataIndex: 'metricsestimated' },
        { key: 'changedbytes', title: this.$t('label.dr.changed.bytes'), dataIndex: 'changedbytes' },
        { key: 'sourcereadbytes', title: this.$t('label.dr.source.read.bytes'), dataIndex: 'sourcereadbytes' },
        { key: 'targetwrittenbytes', title: this.$t('label.dr.target.written.bytes'), dataIndex: 'targetwrittenbytes' },
        { key: 'transferpayloadbytes', title: this.$t('label.dr.transfer.payload.bytes'), dataIndex: 'transferpayloadbytes' },
        { key: 'transferratio', title: this.$t('label.dr.transfer.ratio'), dataIndex: 'transferratio' },
        { key: 'changedextentcount', title: this.$t('label.dr.changed.extent.count'), dataIndex: 'changedextentcount' },
        { key: 'durationms', title: this.$t('label.dr.transfer.duration'), dataIndex: 'durationms' },
        { key: 'throughputbps', title: this.$t('label.dr.transfer.throughput'), dataIndex: 'throughputbps' },
        { key: 'sourcecreated', title: this.$t('label.dr.source.checkpoint.at'), dataIndex: 'sourcecreated' },
        { key: 'targetreadyat', title: this.$t('label.dr.target.ready.at'), dataIndex: 'targetreadyat' },
        { key: 'targetreadyrposeconds', title: this.$t('label.dr.target.rpo'), dataIndex: 'targetreadyrposeconds' }
      ]
    }
  },
  computed: {
    checkpointContext () {
      return JSON.stringify([detailTabContext(this, ['listDrSyncCheckpoints', 'listDrRestorePoints']), this.planId])
    },
    hasHistoryRetention () {
      return this.planDirection.toUpperCase() === 'KVM_TO_KVM' && 'manageDrSyncHistoryRetention' in this.$store.getters.apis
    },
    availableRead () {
      const apis = this.$store.getters.apis
      return 'listDrSyncCheckpoints' in apis || 'listDrRestorePoints' in apis
    },
    pagination () {
      return { current: this.page, pageSize: this.pageSize, total: this.total, showSizeChanger: false }
    }
  },
  watch: {
    checkpointContext () {
      this.checkpoints = []
      this.loadError = ''
      this.listLastUpdated = null
      this.loading = false
      this.loadedPage = false
      this.total = 0
      this.page = 1
      this.requestedPage = 1
      this.fetchData()
    },
    refreshKey () {
      this.fetchData()
    }
  },
  created () { this.fetchData() },
  methods: {
    hasDrValue,
    refreshHistory () {
      this.requestedPage = 1
      this.fetchData()
    },
    changePage ({ current }) {
      if (current === this.requestedPage) return
      this.requestedPage = current
      this.fetchData()
    },
    async fetchData () {
      const token = this.listRequestToken('fetchData')
      if (!this.planId || !this.availableRead) return
      const request = 'listDrSyncCheckpoints' in this.$store.getters.apis ? listDrSyncCheckpoints : listDrRestorePoints
      const page = this.requestedPage
      const current = () => this.isListRequestCurrent('fetchData', token)
      this.loading = !this.loadedPage || this.page !== page
      try {
        const { items, count } = await request({ planid: this.planId, page, pagesize: this.pageSize })
        if (!current()) return
        const lastPage = Math.max(1, Math.ceil(count / this.pageSize))
        if (page > lastPage) {
          this.changePage({ current: lastPage })
          return
        }
        this.checkpoints = items.map(item => ({ ...item, transferratio: this.transferRatio(item) }))
        this.page = page
        this.total = count
        this.loadedPage = true
        this.loadError = ''
      } catch (error) {
        if (!current()) return
        token.failed = true
        this.listRefreshFailed = true
        if (detailTabDenied(error)) {
          this.checkpoints = []
          this.total = 0
          this.loadedPage = false
        }
        this.loadError = this.$t(detailTabError(error))
      } finally {
        if (current()) this.loading = false
      }
    },
    formatSeconds (seconds) {
      const value = drNumericValue(seconds)
      if (value === null) return this.$t('label.dr.value.unmeasured')
      if (value < 60) return `${Math.round(value)}s`
      if (value < 3600) return `${Math.round(value / 60)}m`
      if (value < 86400) return `${Math.round(value / 3600)}h`
      return `${Math.round(value / 86400)}d`
    },
    formatBytes (bytes) {
      const value = drNumericValue(bytes)
      if (value === null) return this.$t('label.dr.value.unmeasured')
      const units = ['B', 'KiB', 'MiB', 'GiB', 'TiB']
      let amount = value
      let index = 0
      while (Math.abs(amount) >= 1024 && index < units.length - 1) {
        amount /= 1024
        index += 1
      }
      return `${amount.toFixed(index === 0 ? 0 : 1)} ${units[index]}`
    },
    formatDuration (milliseconds) {
      const value = drNumericValue(milliseconds)
      if (value === null) return this.$t('label.dr.value.unmeasured')
      return this.formatSeconds(value / 1000)
    },
    transferRatio (checkpoint) {
      const payload = drNumericValue(checkpoint.transferpayloadbytes)
      const virtual = drNumericValue(checkpoint.virtualbytes)
      return payload !== null && virtual !== null && virtual > 0 ? payload / virtual : null
    },
    formatTransferRatio (ratio) {
      const value = drNumericValue(ratio)
      return value !== null ? `${(value * 100).toFixed(2)}%` : this.$t('label.dr.value.unmeasured')
    }
  }
}
</script>

<style lang="less">
.cross-dr-checkpoint-note {
  margin-block-start: 16px;
}
</style>
