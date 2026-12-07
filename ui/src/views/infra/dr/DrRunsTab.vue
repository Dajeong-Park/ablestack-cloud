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
      :columns="columns"
      :scroll="{ x: 'max-content' }"
      :dataSource="runs"
      :rowKey="record => record.id"
      :pagination="{ pageSize: 10 }"
      :expandRowByClick="true">
      <template #expandedRowRender="{ record }">
        <dr-compute-specifications
          v-if="record.computespecifications"
          :specifications="record.computespecifications" />
        <dr-run-progress :run="record" :steps="record.steps || []" />
      </template>
      <template #bodyCell="{ column, record, text }">
        <template v-if="column.key === 'state'">
          <dr-status-pill v-if="hasDrValue(text)" :status="text" />
          <span v-else>{{ $t('label.dr.value.unreported') }}</span>
        </template>
        <template v-else-if="column.key === 'currentstep'">
          {{ reported(stepText(record)) }}
        </template>
        <template v-else-if="column.key === 'errorcode'">
          {{ reported(errorCode(record)) }}
        </template>
        <template v-else-if="column.key === 'progresspercent'">
          <span v-if="progressValue(record) !== null">{{ progressValue(record) }}%</span>
          <span v-else>{{ $t('label.dr.value.unmeasured') }}</span>
        </template>
        <template v-else-if="column.key === 'id'">
          <router-link :to="{ path: '/drplan/' + planId, query: { ...$route.query, tab: 'history', history: 'operations', runid: record.id } }">{{ text }}</router-link>
        </template>
        <template v-else>{{ reported(text) }}</template>
      </template>
    </mold-list-table>
  </div>
</template>

<script>
import MoldListTable from '@/components/view/MoldListTable.vue'
import { hasDrValue } from '@/utils/dr/displayValue'
import { listRefreshMixin } from '@/utils/listRefreshMixin'
import DrComputeSpecifications from '@/components/dr/DrComputeSpecifications.vue'
import DrRunProgress from '@/components/dr/DrRunProgress.vue'
import DrStatusPill from '@/components/dr/DrStatusPill.vue'
import { listDrRuns } from '@/api/dr'
import { drOperationErrorCode, drOperationProgress, drOperationStepText } from '@/utils/drProgress'
import { isActiveDrRun } from '@/utils/dr/planState'

export default {
  mixins: [listRefreshMixin(['fetchData'], {
    interval: 5000,
    active: vm => !!vm.planId && (vm.listRefreshFailed || vm.runs.some(isActiveDrRun)),
    scopeKey: vm => [vm.planId, vm.refreshKey, vm.$store.getters.userInfo?.id]
  })],
  name: 'DrRunsTab',
  inject: { readDrPlanRuns: { default: () => listDrRuns } },
  components: {
    MoldListTable,
    DrRunProgress,
    DrComputeSpecifications,
    DrStatusPill
  },
  props: {
    planId: {
      type: String,
      required: true
    },
    refreshKey: {
      type: Number,
      default: 0
    }
  },
  data () {
    return {
      loading: false,
      runs: [],
      loadError: '',
      columns: [
        { key: 'id', title: this.$t('label.id'), dataIndex: 'id' },
        { key: 'runtype', title: this.$t('label.dr.run.type'), dataIndex: 'runtype' },
        { key: 'state', title: this.$t('label.state'), dataIndex: 'state' },
        { key: 'currentstep', title: this.$t('label.dr.current.step'), dataIndex: 'currentstep' },
        { key: 'progresspercent', title: this.$t('label.progress'), dataIndex: 'progresspercent' },
        { key: 'created', title: this.$t('label.created'), dataIndex: 'created' },
        { key: 'completed', title: this.$t('label.completed'), dataIndex: 'completed' },
        { key: 'errorcode', title: this.$t('label.error.code'), dataIndex: 'errorcode' }
      ]
    }
  },
  watch: {
    planId () {
      this.runs = []
      this.loadError = ''
      this.listLastUpdated = null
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
    reported (value) {
      return hasDrValue(value) ? value : this.$t('label.dr.value.unreported')
    },
    stepText (run) {
      return drOperationStepText(run, this.$t)
    },
    errorCode: drOperationErrorCode,
    fetchData () {
      if (!this.planId || !('listDrRuns' in this.$store.getters.apis)) {
        this.runs = []
        return Promise.resolve()
      }
      const request = this.listRequestToken('fetchData')
      this.loading = !request.loaded && this.runs.length === 0
      return this.readDrPlanRuns({ planid: this.planId }).then(result => {
        if (!this.isListRequestCurrent('fetchData', request)) return
        this.loadError = ''
        this.runs = result.items || []
      }).catch(error => {
        if (!this.isListRequestCurrent('fetchData', request)) return
        request.failed = true
        this.listRefreshFailed = true
        this.loadError = error?.response?.data?.errorresponse?.errortext || error?.message || this.$t('message.error')
      }).finally(() => {
        if (this.isListRequestCurrent('fetchData', request)) this.loading = false
      })
    },
    progressValue (run) {
      const progress = drOperationProgress(run)
      return progress > 0 ? progress : null
    }
  }
}
</script>

<style lang="less">
.cross-dr-tab-toolbar {
  display: flex;
  justify-content: flex-end;
  margin-bottom: 10px;
}
</style>
