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
  <div class="cross-dr-history">
    <a-radio-group :value="mode" @update:value="changeMode" button-style="solid" size="small" class="cross-dr-history__mode">
      <a-radio-button value="checkpoints">{{ $t('label.dr.sync.history') }}</a-radio-button>
      <a-radio-button v-if="hasRestorePoints" value="restorepoints">{{ $t('label.dr.restore.points') }}</a-radio-button>
      <a-radio-button value="operations">{{ $t('label.dr.operation.history') }}</a-radio-button>
    </a-radio-group>
    <dr-sync-checkpoints-tab v-if="mode === 'checkpoints'" :planId="planId" :refreshKey="refreshKey" />
    <dr-restore-points-tab v-else-if="mode === 'restorepoints'" :planId="planId" :refreshKey="refreshKey" />
    <dr-runs-tab v-else :planId="planId" :refreshKey="refreshKey" />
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
    refreshKey: { type: Number, default: 0 }
  },
  computed: {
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

<style lang="less">
.cross-dr-history {
  display: grid;
  gap: 12px;
}

.cross-dr-history__mode {
  justify-self: start;
  display: flex;
  flex-wrap: wrap;
}
</style>
