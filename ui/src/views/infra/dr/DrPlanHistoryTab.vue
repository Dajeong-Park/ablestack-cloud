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
  <div class="cross-dr-history">
    <component
      v-if="mode !== 'operations' || planReady"
      :is="historyComponent"
      :planId="planId"
      :refreshKey="refreshKey"
      v-bind="mode === 'checkpoints' ? { planDirection } : {}">
      <template #filters>
        <a-select
          class="cross-dr-history__filter"
          :value="mode"
          :options="modes"
          :aria-label="$t('label.dr.history')"
          @change="changeMode" />
      </template>
    </component>
  </div>
</template>

<script>
import DrRestorePointsTab from '@/views/infra/dr/DrRestorePointsTab.vue'
import DrRunsTab from '@/views/infra/dr/DrRunsTab.vue'
import DrSyncCheckpointsTab from '@/views/infra/dr/DrSyncCheckpointsTab.vue'

export default {
  name: 'DrPlanHistoryTab',
  components: { DrRestorePointsTab, DrRunsTab, DrSyncCheckpointsTab },
  props: {
    planId: { type: String, required: true },
    planReady: Boolean,
    planDirection: { type: String, default: '' },
    refreshKey: { type: Number, default: 0 }
  },
  computed: {
    modes () {
      return [
        { value: 'checkpoints', label: this.$t('label.dr.sync.history') },
        ...(this.hasRestorePoints ? [{ value: 'restorepoints', label: this.$t('label.dr.restore.points') }] : []),
        { value: 'operations', label: this.$t('label.dr.operation.history') }
      ]
    },
    historyComponent () {
      return {
        checkpoints: 'DrSyncCheckpointsTab',
        restorepoints: 'DrRestorePointsTab',
        operations: 'DrRunsTab'
      }[this.mode]
    },
    hasRestorePoints () {
      return 'listDrRestorePoints' in this.$store.getters.apis
    },
    mode () {
      const mode = this.$route.query.history
      if (mode === 'operations' || (!mode && this.$route.query.tab === 'runs')) return 'operations'
      if ((mode === 'restorepoints' || (!mode && this.$route.query.tab === 'restorepoints')) && this.hasRestorePoints) return 'restorepoints'
      return 'checkpoints'
    }
  },
  methods: {
    changeMode (value) {
      if (this.mode === value) return
      this.$router.replace({
        path: this.$route.path,
        query: { ...this.$route.query, tab: 'history', history: value }
      }).catch(() => {})
    }
  }
}
</script>

<style>
.cross-dr-resource-detail .cross-dr-history .detail-tab-toolbar {
  flex-wrap: nowrap;
  margin-block-end: 20px;
}

.cross-dr-history .detail-tab-toolbar > .ant-btn {
  flex: none;
}

.cross-dr-history__filter {
  flex: 0 1 152px;
  min-inline-size: 0;
}

@media (max-width: 575px) {
  .cross-dr-history .cross-dr-checkpoint-action > .cross-dr-checkpoint-action__label {
    display: none;
  }
}

/* Let the page scroll vertically at narrow widths while the table owns horizontal overflow. */
@media (max-width: 991px) {
  .cross-dr-resource-detail .cross-dr-detail-tabs:has(.ant-tabs-tabpane-active .cross-dr-history) {
    flex: none;
    overflow: visible;
  }

  .cross-dr-resource-detail .cross-dr-detail-tabs:has(.ant-tabs-tabpane-active .cross-dr-history) > .ant-tabs-content-holder {
    flex: none;
    overflow: visible;
  }

  .cross-dr-resource-detail .cross-dr-detail-tabs.ant-tabs-left:has(.ant-tabs-tabpane-active .cross-dr-history) > .ant-tabs-content-holder {
    flex: 1 1 0;
  }

  .cross-dr-resource-detail .cross-dr-detail-tabs:has(.ant-tabs-tabpane-active .cross-dr-history) > .ant-tabs-content-holder > .ant-tabs-content {
    block-size: auto;
  }

  .cross-dr-resource-detail .cross-dr-detail-tabs:has(.ant-tabs-tabpane-active .cross-dr-history)
    :is(.ant-tabs-tabpane-active, .cross-dr-history, .cross-dr-history > div, .cross-dr-history .mold-list-table,
      .cross-dr-history .detail-tab-table, .cross-dr-history .detail-tab-table :is(.ant-table-wrapper,
        .ant-spin-nested-loading, .ant-spin-container, .ant-table, .ant-table-container, .ant-table-content)) {
    display: block;
    flex: none;
    min-inline-size: 0;
    max-inline-size: 100%;
  }
}
</style>
