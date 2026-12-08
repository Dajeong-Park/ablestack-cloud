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
  <a-tooltip :title="$t('label.dr.sync.history.retention')">
    <a-button :aria-label="$t('label.dr.sync.history.retention')" @click="open">
      <template #icon><SettingOutlined /></template>
      <span class="dr-history-retention-label">{{ $t('label.dr.sync.history.retention') }}</span>
    </a-button>
  </a-tooltip>
  <MoldDialog
    v-if="visible"
    size="sm"
    :title="$t('label.dr.sync.history.retention')"
    form-actions
    focus-guard
    initial-focus="#dr-history-retention-days"
    @cancel="close">
    <a-spin :spinning="loading">
      <a-form layout="vertical" @submit.prevent="save">
        <a-form-item :label="$t('label.dr.sync.history.retention.days')" html-for="dr-history-retention-days" required>
          <a-input-number
            id="dr-history-retention-days"
            v-model:value="policy.retentiondays"
            :min="1"
            :precision="0"
            :disabled="!loaded || saving" />
        </a-form-item>
        <a-form-item :label="$t('label.dr.sync.history.retention.max.entries')" html-for="dr-history-retention-entries" required>
          <a-input-number
            id="dr-history-retention-entries"
            v-model:value="policy.maxentries"
            :min="1"
            :precision="0"
            :disabled="!loaded || saving" />
        </a-form-item>
      </a-form>
    </a-spin>
    <a-alert v-if="error" type="error" show-icon :message="error" />
    <a-alert v-else type="info" show-icon :message="$t('message.dr.sync.history.retention')" />
    <MoldDialogActions :busy="saving">
      <a-button :disabled="saving" @click="close">{{ $t('label.cancel') }}</a-button>
      <a-button type="primary" :loading="saving" :disabled="!valid" @click="save">{{ $t('label.save') }}</a-button>
    </MoldDialogActions>
  </MoldDialog>
</template>

<script>
import MoldDialog from '@/components/view/MoldDialog'
import MoldDialogActions from '@/components/view/MoldDialogActions'
import { getDrSyncHistoryRetention, saveDrSyncHistoryRetention } from '@/api/dr'
import { detailTabError } from '@/utils/detailTabData'

export default {
  components: { MoldDialog, MoldDialogActions },
  props: { planId: { type: String, required: true } },
  emits: ['saved'],
  data () {
    return {
      visible: false,
      loading: false,
      loaded: false,
      saving: false,
      policy: { retentiondays: null, maxentries: null },
      error: '',
      requestId: 0
    }
  },
  computed: {
    valid () {
      return this.loaded && Object.values(this.policy).every(value => Number.isInteger(value) && value > 0)
    }
  },
  beforeUnmount () {
    this.requestId++
  },
  methods: {
    async open () {
      const request = ++this.requestId
      this.visible = true
      this.loading = true
      this.loaded = false
      this.error = ''
      this.policy = { retentiondays: null, maxentries: null }
      try {
        const { retentiondays, maxentries } = await getDrSyncHistoryRetention(this.planId)
        if (this.requestId !== request) return
        this.policy = { retentiondays, maxentries }
        this.loaded = true
      } catch (error) {
        if (this.requestId === request) this.error = this.$t(detailTabError(error))
      } finally {
        if (this.requestId === request) this.loading = false
      }
    },
    close () {
      if (this.saving) return
      this.requestId++
      this.visible = false
    },
    async save () {
      if (!this.valid || this.saving) return
      const request = this.requestId
      this.saving = true
      this.error = ''
      try {
        await saveDrSyncHistoryRetention(this.planId, this.policy)
        if (this.requestId !== request) return
        this.visible = false
        this.$emit('saved')
      } catch (error) {
        if (this.requestId === request) this.error = this.$t(detailTabError(error))
      } finally {
        if (this.requestId === request) this.saving = false
      }
    }
  }
}
</script>

<style scoped>
@media (max-width: 575px) {
  .dr-history-retention-label {
    display: none;
  }
}
</style>
