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
  <MoldDialog
    :visible="true"
    :title="$t('label.ftctl.change.snapshot')"
    size="md"
    focus-guard
    @cancel="$emit('closed')">
    <a-spin :spinning="loading">
      <a-descriptions :column="1" size="small">
        <a-descriptions-item :label="$t('label.virtualmachine')">{{ vmName }}</a-descriptions-item>
        <a-descriptions-item v-if="plan.operation_id" :label="$t('label.ftctl.change.operation')">{{ plan.operation_id }}</a-descriptions-item>
        <a-descriptions-item v-if="plan.phase" :label="$t('label.state')">
          {{ $t('label.ftctl.change.phase.' + plan.phase) }}
        </a-descriptions-item>
        <a-descriptions-item v-if="plan.captureddisks" :label="$t('label.ftctl.change.disks')">
          {{ plan.captureddisks }}
        </a-descriptions-item>
      </a-descriptions>
      <a-alert v-if="error || plan.error" type="error" show-icon :message="error || plan.error" />
      <a-alert
        v-if="!active && info.available"
        type="warning"
        show-icon
        :message="$t('message.ftctl.change.impact')"
        :description="$t('message.ftctl.change.impact.detail')" />
      <a-alert
        v-else-if="!active && !info.available && !loading && !error"
        type="info"
        show-icon
        :message="$t('message.ftctl.change.unavailable')" />
      <a-checkbox v-if="!active && info.available" v-model:checked="acknowledged" class="ft-change-approval">
        {{ $t('message.ftctl.change.approve') }}
      </a-checkbox>
    </a-spin>
    <template #footer>
      <a-button :loading="loading" @click="refresh()">{{ $t('label.refresh') }}</a-button>
      <a-button @click="$emit('closed')">{{ $t('label.close') }}</a-button>
      <a-button
        v-if="active || info.available"
        type="primary"
        :loading="submitting"
        :disabled="loading || (!active && !acknowledged)"
        @click="submit">
        {{ $t(active ? 'label.ftctl.change.retry' : 'label.ftctl.change.snapshot') }}
      </a-button>
    </template>
  </MoldDialog>
</template>

<script>
import { getAPI, postAPI } from '@/api'
import MoldDialog from '@/components/view/MoldDialog'
import { v4 as uuid } from 'uuid'

export default {
  name: 'FtctlChangePlanDialog',
  components: { MoldDialog },
  props: {
    vmId: { type: String, required: true },
    vmName: { type: String, required: true }
  },
  emits: ['closed', 'updated'],
  data () {
    return { info: {}, loading: false, submitting: false, acknowledged: false, error: '', disposed: false, timer: null, submittedId: null, fetchVersion: 0 }
  },
  computed: {
    plan () { return this.info.plan || {} },
    active () { return !!this.plan.operation_id && this.plan.phase !== 'completed' }
  },
  mounted () {
    this.refresh()
    this.timer = setInterval(() => {
      if (this.active || this.submitting) this.refresh(false)
    }, 3500)
  },
  beforeUnmount () {
    this.disposed = true
    clearInterval(this.timer)
  },
  methods: {
    reason (exception) {
      const data = exception?.response?.data
      return Object.values(data || {}).find(item => item?.errortext)?.errortext || exception?.message || this.$t('message.error')
    },
    async refresh (interactive = true) {
      if (!interactive && this.loading) return
      const version = ++this.fetchVersion
      if (interactive) this.loading = true
      try {
        const result = await getAPI('getFtctlChangePlan', { virtualmachineid: this.vmId })
        const response = result.getftctlchangeplanresponse
        if (!this.disposed && version === this.fetchVersion) this.info = response?.ftctlchangeplan || response || {}
      } catch (exception) {
        if (!this.disposed && interactive) this.error = this.reason(exception)
      } finally {
        if (!this.disposed && interactive) this.loading = false
      }
    },
    async submit () {
      if (this.submitting || (!this.active && (!this.info.available || !this.acknowledged))) return
      this.submitting = true
      this.error = ''
      this.submittedId = this.active ? this.plan.operation_id : (this.submittedId || uuid())
      try {
        const result = await postAPI('executeFtctlChangePlan', {
          virtualmachineid: this.vmId,
          operationid: this.submittedId,
          generation: this.active ? this.plan.generation : this.info.generation,
          confirm: true
        })
        if (this.disposed) return
        const jobId = result.executeftctlchangeplanresponse?.jobid
        if (!jobId) throw new Error(this.$t('message.ftctl.change.job.missing'))
        await this.waitForJob(jobId)
      } catch (exception) {
        if (!this.disposed) this.error = this.reason(exception)
      } finally {
        if (!this.disposed) {
          await this.refresh()
          this.submitting = false
          if (this.plan.phase === 'completed') {
            this.acknowledged = false
            this.submittedId = null
          }
          this.$emit('updated')
        }
      }
    },
    async waitForJob (jobId) {
      while (!this.disposed) {
        const result = await getAPI('queryAsyncJobResult', { jobid: jobId })
        const job = result.queryasyncjobresultresponse
        if (Number(job?.jobstatus) === 1) return
        if (Number(job?.jobstatus) === 2) throw new Error(job.jobresult?.errortext || this.$t('message.error'))
        await new Promise(resolve => setTimeout(resolve, 3500))
      }
    }
  }
}
</script>

<style scoped>
.ft-change-approval {
  margin-top: 16px;
}
</style>
