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
  <a-form layout="vertical">
    <a-alert v-if="error" type="error" show-icon :message="error" />
    <a-alert v-if="saved" type="success" show-icon :message="$t('message.ftctl.change.schedule.saved')" />
    <a-form-item :label="$t('label.volume')">
      <a-select
        id="ft-schedule-volume"
        v-model:value="volume"
        :options="volumeOptions"
        :disabled="saving"
        @change="findPolicies" />
    </a-form-item>
    <a-form-item :label="$t('label.snapshotpolicy')">
      <a-select id="ft-schedule-policy" v-model:value="policy" :options="policies" :disabled="!volume || saving" :loading="loading" />
    </a-form-item>
    <a-form-item>
      <a-checkbox v-model:checked="acknowledged" :disabled="saving">{{ $t('message.ftctl.change.schedule.approve') }}</a-checkbox>
    </a-form-item>
    <a-space>
      <a-button type="primary" :disabled="!eligible || !policy || !acknowledged || saving" :loading="saving" @click="change(true)">
        {{ $t('label.ftctl.change.schedule.enable') }}
      </a-button>
      <a-button :disabled="!policy || saving" @click="change(false)">
        {{ $t('label.ftctl.change.schedule.disable') }}
      </a-button>
    </a-space>
  </a-form>
</template>

<script>
import { getAPI, postAPI } from '@/api'

export default {
  name: 'FtctlSnapshotPolicyApproval',
  props: {
    vmId: { type: String, required: true },
    volumes: { type: Array, required: true },
    eligible: { type: Boolean, default: false }
  },
  data () {
    return { volume: null, policy: null, policies: [], acknowledged: false, loading: false, saving: false, error: '', saved: false }
  },
  computed: {
    volumeOptions () { return this.volumes.map(item => ({ value: item.id, label: item.name })) }
  },
  methods: {
    reason (exception) {
      const data = exception?.response?.data
      return Object.values(data || {}).find(item => item?.errortext)?.errortext || exception?.message || this.$t('message.error')
    },
    async findPolicies () {
      const volume = this.volume
      this.policy = null
      this.policies = []
      this.acknowledged = false
      this.saved = false
      this.error = ''
      if (!volume) return
      this.loading = true
      try {
        const result = await getAPI('listSnapshotPolicies', { volumeid: volume })
        if (volume !== this.volume) return
        const names = ['hourly', 'daily', 'weekly', 'monthly']
        this.policies = (result.listsnapshotpoliciesresponse?.snapshotpolicy || []).map(item => ({
          value: item.id,
          label: this.$t('label.' + names[Number(item.intervaltype)]) + ' · ' + item.schedule + ' · ' + item.timezone
        }))
      } catch (exception) {
        if (volume === this.volume) this.error = this.reason(exception)
      } finally {
        if (volume === this.volume) this.loading = false
      }
    },
    async change (enabled) {
      if (!this.policy || this.saving || (enabled && !this.acknowledged)) return
      this.saving = true
      this.saved = false
      this.error = ''
      try {
        await postAPI('approveFtctlSnapshotPolicy', {
          virtualmachineid: this.vmId, snapshotpolicyid: this.policy, enabled, confirm: this.acknowledged
        })
        this.saved = true
      } catch (exception) {
        this.error = this.reason(exception)
      } finally {
        this.saving = false
      }
    }
  }
}
</script>
