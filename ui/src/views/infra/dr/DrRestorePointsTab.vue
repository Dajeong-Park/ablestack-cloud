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
  <div>
    <div class="detail-tab-toolbar">
      <a-button :loading="loading || !!listRefreshing" @click="fetchData">
        <template #icon><ReloadOutlined /></template>
        {{ $t('label.refresh') }}
      </a-button>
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
      v-if="!loadError || listLastUpdated"
      size="middle"
      :loading="loading"
      :scroll="{ x: 'max-content' }"
      :columns="columns"
      :dataSource="restorePoints"
      :rowKey="record => record.id"
      :pagination="{ pageSize: 10 }">
      <template #bodyCell="{ column, text }">
        <template v-if="column.key === 'state'">
          <dr-status-pill v-if="hasDrValue(text)" :status="text" />
          <span v-else>{{ $t('label.dr.value.unreported') }}</span>
        </template>
        <template v-else-if="column.key === 'targetreadyrposeconds' || column.key === 'sourcerposeconds'">
          {{ hasDrValue(text) ? text + ' s' : $t('label.dr.value.unmeasured') }}
        </template>
        <template v-else>{{ hasDrValue(text) ? text : $t('label.dr.value.unreported') }}</template>
      </template>
    </mold-list-table>
  </div>
</template>

<script>
import MoldListTable from '@/components/view/MoldListTable.vue'
import { DR_CHECKPOINT_SEQUENCE_COLUMN } from '@/utils/dr/historyColumns'
import { hasDrValue } from '@/utils/dr/displayValue'
import { listRefreshMixin } from '@/utils/listRefreshMixin'
import DrStatusPill from '@/components/dr/DrStatusPill.vue'
import { listDrRestorePoints } from '@/api/dr'

export default {
  mixins: [listRefreshMixin(['fetchData'])],
  name: 'DrRestorePointsTab',
  components: {
    MoldListTable,
    DrStatusPill
  },
  props: {
    planId: {
      type: String,
      required: true
    },
    refreshKey: { type: Number, default: 0 }
  },
  data () {
    return {
      loading: false,
      loadError: '',
      restorePoints: [],
      columns: [
        { ...DR_CHECKPOINT_SEQUENCE_COLUMN, title: this.$t('label.dr.checkpoint.sequence') },
        { key: 'id', title: this.$t('label.id'), dataIndex: 'id' },
        { key: 'state', title: this.$t('label.state'), dataIndex: 'state' },
        { key: 'restorepointtype', title: this.$t('label.dr.restore.point.type'), dataIndex: 'restorepointtype' },
        { key: 'consistencylevel', title: this.$t('label.dr.consistency'), dataIndex: 'consistencylevel' },
        { key: 'sourcecreated', title: this.$t('label.dr.source.created'), dataIndex: 'sourcecreated' },
        { key: 'targetreadyat', title: this.$t('label.dr.target.ready.at'), dataIndex: 'targetreadyat' },
        { key: 'sourcerposeconds', title: this.$t('label.dr.source.rpo'), dataIndex: 'sourcerposeconds' },
        { key: 'targetreadyrposeconds', title: this.$t('label.dr.target.rpo'), dataIndex: 'targetreadyrposeconds' }
      ]
    }
  },
  watch: {
    planId () {
      this.restorePoints = []
      this.listLastUpdated = null
      this.loadError = ''
      this.fetchData()
    },
    refreshKey () {
      this.fetchData()
    }
  },
  created () {
    this.fetchData()
  },
  methods: {
    hasDrValue,
    fetchData () {
      const listRequest = this.listRequestToken('fetchData')
      if (!this.planId || !('listDrRestorePoints' in this.$store.getters.apis)) {
        this.restorePoints = []
        return
      }
      this.loading = !listRequest.loaded
      return listDrRestorePoints({ planid: this.planId }).then(result => {
        if (!this.isListRequestCurrent('fetchData', listRequest)) return
        this.restorePoints = result.items || []
        this.loadError = ''
      }).catch(error => {
        if (!this.isListRequestCurrent('fetchData', listRequest)) return
        listRequest.failed = true
        this.listRefreshFailed = true
        this.loadError = error?.response?.data?.errorresponse?.errortext || error?.message || this.$t('message.error')
      }).finally(() => {
        if (this.isListRequestCurrent('fetchData', listRequest)) this.loading = false
      })
    }
  }
}
</script>
