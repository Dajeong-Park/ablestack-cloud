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
  <div class="cross-dr-events">
    <div class="detail-tab-toolbar">
      <a-button :loading="loading" @click="fetchData">
        <template #icon><ReloadOutlined /></template>
        {{ $t('label.refresh') }}
      </a-button>
    </div>
    <a-alert
      v-if="loadError"
      class="detail-tab-notice"
      type="error"
      show-icon
      :message="$t(readDenied ? 'message.detail.tab.denied' : loaded ? 'message.list.refresh.stale' : 'error.fetching.data')"
      :description="$t(loadError)" />
    <mold-list-table
      v-if="available && (!loadError || loaded)"
      detail-tab
      size="middle"
      :show-selection="false"
      :loading="loading && !loaded"
      :columns="columns"
      :dataSource="events"
      :pagination="false"
      :rowExpandable="record => hasDrValue(record.details)"
      :scroll="{ x: 760 }"
      rowKey="id">
      <template #emptyText><a-empty v-if="loaded" :description="$t('message.dr.no.events')" /></template>
      <template #bodyCell="{ column, text }">
        <dr-status-pill v-if="column.key === 'severity' && hasDrValue(text)" :status="text" />
        <table-overflow-text v-else :text="hasDrValue(text) ? String(text) : $t('label.dr.value.unreported')" />
      </template>
      <template #expandedRowRender="{ record }">
        <pre class="cross-dr-code">{{ record.details }}</pre>
      </template>
    </mold-list-table>
    <detail-tab-pagination
      v-if="loaded"
      class="detail-tab-pagination"
      size="small"
      :current="page"
      :pageSize="pageSize"
      :total="total"
      :disabled="loading"
      :showSizeChanger="false"
      @change="fetchData" />
  </div>
</template>

<script>
import DrStatusPill from '@/components/dr/DrStatusPill.vue'
import MoldListTable from '@/components/view/MoldListTable.vue'
import TableOverflowText from '@/components/view/TableOverflowText.vue'
import { listDrEvents } from '@/api/dr'
import { detailTabContext, detailTabDenied, detailTabError } from '@/utils/detailTabData'
import { hasDrValue } from '@/utils/dr/displayValue'
import { listRefreshMixin } from '@/utils/listRefreshMixin'

export default {
  name: 'DrEventsTab',
  components: { DrStatusPill, MoldListTable, TableOverflowText },
  mixins: [listRefreshMixin(['fetchData'], { scopeKey: vm => vm.eventContext })],
  props: {
    planId: { type: String, default: '' },
    runId: { type: String, default: '' }
  },
  data () {
    return { loading: false, loaded: false, loadError: '', readDenied: false, events: [], page: 1, pageSize: 20, total: 0 }
  },
  computed: {
    available () {
      return ('listDrEvents' in this.$store.getters.apis) && Boolean(this.planId || this.runId)
    },
    eventContext () {
      return JSON.stringify([detailTabContext(this, ['listDrEvents']), this.planId, this.runId])
    },
    columns () {
      return [
        ['created', 'label.created', 170],
        ['severity', 'label.level', 105],
        ['eventtype', 'label.type', 175],
        ['message', 'label.description', 285],
        ['source', 'label.source', 135],
        ['runid', 'label.dr.run', 220]
      ].filter(([key]) => this.events.some(event => hasDrValue(event[key])))
        .map(([key, label, width]) => ({ key, dataIndex: key, title: this.$t(label), width }))
    }
  },
  watch: {
    eventContext () {
      this.events = []
      this.loaded = false
      this.loading = false
      this.loadError = ''
      this.readDenied = false
      this.page = 1
      this.total = 0
      this.fetchData()
    }
  },
  created () {
    this.fetchData()
  },
  methods: {
    hasDrValue,
    async fetchData (requestedPage = this.page) {
      if (!this.available) return
      const page = Number.isInteger(requestedPage) ? requestedPage : this.page
      const token = this.listRequestToken('fetchData')
      const isCurrent = () => this.isListRequestCurrent('fetchData', token)
      const scope = this.runId ? { runid: this.runId } : { planid: this.planId }
      this.loading = true
      this.loadError = ''
      try {
        const { items, count } = await listDrEvents({ ...scope, page, pagesize: this.pageSize })
        if (!isCurrent()) return
        this.events = items
        this.total = count
        this.page = page
        this.loaded = true
        this.readDenied = false
      } catch (error) {
        if (!isCurrent()) return
        token.failed = true
        this.listRefreshFailed = true
        this.readDenied = detailTabDenied(error)
        if (this.readDenied) {
          this.events = []
          this.total = 0
          this.loaded = false
        }
        this.loadError = detailTabError(error)
      } finally {
        if (isCurrent()) this.loading = false
      }
    }
  }
}
</script>
