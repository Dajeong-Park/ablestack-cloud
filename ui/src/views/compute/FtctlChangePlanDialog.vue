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
    <a-radio-group v-if="canRestore || canRestoreMemory || canSchedule" v-model:value="view" class="ft-change-view">
      <a-radio-button value="capture">{{ $t('label.ftctl.change.snapshot') }}</a-radio-button>
      <a-radio-button v-if="canRestore" value="restore">{{ $t('label.ftctl.change.restore') }}</a-radio-button>
      <a-radio-button v-if="canRestoreMemory" value="memory">{{ $t('label.ftctl.change.memory.restore') }}</a-radio-button>
      <a-radio-button v-if="canSchedule" value="schedule">{{ $t('label.ftctl.change.schedule') }}</a-radio-button>
    </a-radio-group>
    <a-spin v-if="view === 'capture'" :spinning="loading">
      <a-descriptions :column="1" size="small">
        <a-descriptions-item :label="$t('label.virtualmachine')">{{ vmName }}</a-descriptions-item>
        <a-descriptions-item v-if="plan.operation_id" :label="$t('label.ftctl.change.operation')">{{ plan.operation_id }}</a-descriptions-item>
        <a-descriptions-item v-if="plan.phase" :label="$t('label.state')">
          {{ $t('label.ftctl.change.phase.' + plan.phase) }}
        </a-descriptions-item>
        <a-descriptions-item v-if="plan.memory_pause_ms !== undefined" :label="$t('label.ftctl.change.memory.pause')">
          {{ plan.memory_pause_ms }} ms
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
      <a-form-item v-if="!active && info.available" :label="$t('label.ftctl.change.snapshot.scope')" class="ft-change-approval">
        <a-select v-model:value="target" :options="snapshotTargets" />
      </a-form-item>
      <a-form-item v-if="!active && info.available && target === 'all'" class="ft-change-approval">
        <a-checkbox v-model:checked="includeMemory" :disabled="!info.memoryavailable">
          {{ $t('label.ftctl.change.memory.include') }}
        </a-checkbox>
        <div v-if="!info.memoryavailable">{{ info.memoryreason || $t('message.ftctl.change.memory.unavailable') }}</div>
        <div v-else-if="includeMemory">{{ $t('message.ftctl.change.memory.pause') }}</div>
      </a-form-item>
      <a-checkbox v-if="!active && info.available" v-model:checked="acknowledged" class="ft-change-approval">
        {{ $t('message.ftctl.change.approve') }}
      </a-checkbox>
    </a-spin>
    <FtctlRestoreVolume
      v-else-if="view === 'restore'"
      ref="restore"
      :vm-id="vmId"
      :zone-id="zoneId"
      :copies="info.copies || []"
      @status="restoreStatus = $event" />
    <div v-else-if="view === 'memory'">
      <a-alert type="info" show-icon :message="$t('message.ftctl.change.memory.isolated')" />
      <a-form-item :label="$t('label.ftctl.change.restore')" class="ft-change-approval">
        <a-select v-model:value="memoryCopy" :options="memoryCopies" :disabled="submitting" />
      </a-form-item>
      <a-alert v-if="error" type="error" show-icon :message="error" />
      <a-alert v-if="memoryResult" type="success" show-icon :message="$t('message.ftctl.change.memory.restored')">
        <template #description>{{ memoryResult.name }} · {{ memoryResult.host }}</template>
      </a-alert>
    </div>
    <FtctlSnapshotPolicyApproval v-else :vm-id="vmId" :volumes="info.volumes || []" :eligible="info.available === true" />
    <template #footer>
      <a-button :loading="loading" @click="refresh()">{{ $t('label.refresh') }}</a-button>
      <a-button @click="$emit('closed')">{{ $t('label.close') }}</a-button>
      <a-button
        v-if="view === 'capture' && (active || info.available)"
        type="primary"
        :loading="submitting"
        :disabled="loading || (!active && !acknowledged)"
        @click="submit">
        {{ $t(active ? 'label.ftctl.change.retry' : 'label.ftctl.change.snapshot') }}
      </a-button>
      <a-button
        v-if="view === 'memory'"
        type="primary"
        :loading="submitting"
        :disabled="!memoryCopy || !!memoryResult"
        @click="restoreMemory">
        {{ $t('label.ftctl.change.memory.restore') }}
      </a-button>
      <a-button
        v-if="view === 'restore'"
        type="primary"
        :loading="restoreStatus.loading"
        :disabled="!restoreStatus.ready"
        @click="$refs.restore.submit()">
        {{ $t('label.ftctl.change.restore.volume') }}
      </a-button>
    </template>
  </MoldDialog>
</template>

<script>
import { getAPI, postAPI } from '@/api'
import MoldDialog from '@/components/view/MoldDialog'
import FtctlRestoreVolume from '@/views/compute/FtctlRestoreVolume.vue'
import FtctlSnapshotPolicyApproval from '@/views/compute/FtctlSnapshotPolicyApproval.vue'
import { v4 as uuid } from 'uuid'

export default {
  name: 'FtctlChangePlanDialog',
  components: { MoldDialog, FtctlRestoreVolume, FtctlSnapshotPolicyApproval },
  props: {
    vmId: { type: String, required: true },
    vmName: { type: String, required: true },
    zoneId: { type: String, default: undefined },
    initialView: { type: String, default: 'capture' }
  },
  emits: ['closed', 'updated'],
  data () {
    return {
      info: {},
      loading: false,
      submitting: false,
      acknowledged: false,
      includeMemory: false,
      memoryCopy: null,
      memoryRequest: null,
      memoryResult: null,
      target: 'all',
      error: '',
      disposed: false,
      timer: null,
      submittedId: null,
      fetchVersion: 0,
      view: this.initialView,
      restoreStatus: {}
    }
  },
  computed: {
    plan () { return this.info.plan || {} },
    active () { return !!this.plan.operation_id && this.plan.phase !== 'completed' },
    snapshotTargets () {
      return [{ label: this.$t('label.ftctl.change.snapshot.all.disks'), value: 'all' },
        ...(this.info.volumes || []).map(volume => ({ label: volume.name, value: volume.id }))]
    },
    canSchedule () {
      const apis = this.$store.getters.apis
      return !!(apis?.approveFtctlSnapshotPolicy && apis?.listSnapshotPolicies && this.info.volumes?.length)
    },
    memoryCopies () {
      return (this.info.copies || []).filter(copy => copy.memory).map(copy => ({
        label: new Date(copy.created).toLocaleString() + ' · ' + copy.id,
        value: copy.id
      }))
    },
    canRestoreMemory () {
      return !!(this.$store.getters.apis?.restoreFtctlMemorySnapshot && this.memoryCopies.length)
    },
    canRestore () {
      const apis = this.$store.getters.apis
      return !!(apis?.restoreFtctlSnapshotVolume && apis?.listStoragePools && apis?.listDiskOfferings && this.info.copies?.length)
    }
  },
  watch: {
    memoryCopy () {
      this.memoryRequest = null
      this.memoryResult = null
      this.error = ''
    }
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
        const volumeid = this.active ? this.plan.volumeid : this.target !== 'all' ? this.target : null
        const result = await postAPI('executeFtctlChangePlan', {
          ...(volumeid ? { volumeid } : {}),
          virtualmachineid: this.vmId,
          operationid: this.submittedId,
          includememory: this.active ? this.plan.include_memory === true : !volumeid && this.info.memoryavailable && this.includeMemory,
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
            this.includeMemory = false
            this.submittedId = null
          }
          this.$emit('updated')
        }
      }
    },
    async restoreMemory () {
      if (this.submitting || !this.memoryCopy) return
      this.submitting = true
      this.error = ''
      this.memoryRequest = this.memoryRequest || uuid()
      try {
        const result = await postAPI('restoreFtctlMemorySnapshot', {
          virtualmachineid: this.vmId,
          snapshotid: this.memoryCopy,
          requestid: this.memoryRequest
        })
        const jobId = result.restoreftctlmemorysnapshotresponse?.jobid
        if (!jobId) throw new Error(this.$t('message.ftctl.change.job.missing'))
        const output = await this.waitForJob(jobId)
        if (!this.disposed) this.memoryResult = output?.ftctlmemoryrecovery || output
      } catch (exception) {
        if (!this.disposed) this.error = this.reason(exception)
      } finally {
        if (!this.disposed) this.submitting = false
      }
    },
    async waitForJob (jobId) {
      while (!this.disposed) {
        const result = await getAPI('queryAsyncJobResult', { jobid: jobId })
        const job = result.queryasyncjobresultresponse
        if (Number(job?.jobstatus) === 1) return job.jobresult
        if (Number(job?.jobstatus) === 2) throw new Error(job.jobresult?.errortext || this.$t('message.error'))
        await new Promise(resolve => setTimeout(resolve, 3500))
      }
    }
  }
}
</script>

<style scoped>
.ft-change-view {
  margin-bottom: 16px;
}

.ft-change-approval {
  margin-top: 16px;
}
</style>
