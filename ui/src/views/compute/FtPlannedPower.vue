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

<template>
  <a-alert v-if="ribbon && role" show-icon class="vm-summary-notice" :type="warning ? 'warning' : 'info'">
    <template #message>
      <strong>{{ t(role) }}</strong> · {{ status }}
    </template>
    <template #description>
      {{ t(ribbonHint) }}
      <a-button v-if="canNavigate" type="link" size="small" @click="navigate">{{ t(primary ? 'open' : 'original') }}</a-button>
    </template>
  </a-alert>
  <a-alert v-else-if="ribbon && failed" show-icon type="warning" :message="$t('message.vm.protection.lookup.failed')">
    <template #description><a-button size="small" @click="load">{{ $t('label.refresh') }}</a-button></template>
  </a-alert>
  <section v-else-if="!ribbon" class="ft-power-body">
    <div class="ft-power-scroll" :class="{ 'ft-power-compact': starting || verifying || (role && !primary) || unavailableStop }">
      <a-spin :spinning="loading">
        <div class="ft-power-target">
          <strong>{{ resource.displayname || resource.name }}</strong>
          <span>{{ pair.primaryvirtualmachinehostname || pair.powerhostname || resource.hostname || '—' }} → {{ pair.peerhostname || '—' }}</span>
        </div>
        <a-alert v-if="pair.mirrorstate" show-icon :type="pair.mirrorstate === 'failed' ? 'error' : (pair.mirrorstate === 'paused' ? 'warning' : 'info')" :description="pair.mirrorreason" :message="t('watch.' + pair.mirrorstate)" />
        <a-alert v-else-if="!primary || !available" type="warning" show-icon :message="role === 'replica' ? t('replicaHint') : t(unavailableStop ? 'unexpected' : 'blocked')" />
        <template v-else>
          <a-radio-group v-if="!starting && !verifying" v-model:value="choice" class="ft-power-choices" :aria-label="t('choose')" :disabled="busy">
            <a-radio v-for="item in choices" :key="item" :value="item">{{ t(item) }}</a-radio>
          </a-radio-group>
          <a-alert v-if="busy || error" :type="error ? 'error' : 'info'" :message="error || t('pending')" show-icon />
          <a-alert v-else :type="danger ? 'error' : (choice ? 'warning' : 'info')" show-icon :message="t(choice ? choice + 'Hint' : 'selectHint')" />
          <div v-if="choice === 'release'" class="ft-power-review">
            <div>{{ t('delete') }} · {{ pair.secondaryvirtualmachinedisplayname }} ({{ volumes.length }}) · {{ volumes.map(v => v.name || v.path).join(', ') }}</div>
            <a-input v-model:value="name" :disabled="busy" :aria-label="t('releaseHint')" :placeholder="resource.displayname || resource.name" />
          </div>
          <div v-else-if="choice === 'force'" class="ft-power-review">
            <a-checkbox v-model:checked="ack" :disabled="busy">{{ t('ack') }}</a-checkbox>
          </div>
          <div v-else-if="!starting && !verifying" class="ft-power-review">
            <div><strong>{{ t('impact') }}</strong>&emsp;{{ t((choice || (phase ? 'stop' : 'default')) + 'Impact') }}</div>
            <div><strong>{{ t('next') }}</strong>&emsp;{{ t((choice || (phase ? 'stop' : 'default')) + 'Next') }}</div>
          </div>
        </template>
      </a-spin>
    </div>
    <mold-dialog-actions :busy="busy">
      <a-button :disabled="busy" @click="$emit('close-action')">{{ $t('label.cancel') }}</a-button>
      <a-button class="ft-power-submit" type="primary" :danger="danger" :loading="busy" :disabled="!valid" @click="submit">{{ t(choice || (available && primary ? 'choose' : 'check')) }}</a-button>
    </mold-dialog-actions>
  </section>
</template>

<script>
import { getAPI, postAPI } from '@/api'
import MoldDialogActions from '@/components/view/MoldDialogActions'

export default {
  components: { MoldDialogActions },
  props: { resource: { type: Object, required: true }, ribbon: Boolean, showFt: Boolean },
  emits: ['tab', 'close-action', 'refresh-data'],
  data () {
    return { pair: {}, busy: false, error: '', loading: false, failed: false, choice: '', ack: false, name: '', epoch: 0 }
  },
  computed: {
    role () {
      if (this.pair.mode !== 'ft') return ''
      if (this.pair.protectionrole === 'primary' && this.pair.primaryvirtualmachineuuid === this.resource.id) return 'primary'
      if (this.pair.protectionrole === 'standby' && this.pair.secondaryvirtualmachineuuid === this.resource.id) return 'replica'
      return ''
    },
    primary () { return this.role === 'primary' },
    secondaryActive () { return this.pair.activeside === 'secondary' && this.pair.protectionstate === 'failed_over' },
    phase () { return this.pair.powerphase },
    warning () { return !!this.phase || this.secondaryActive || this.pair.transportstate !== 'mirroring' },
    primaryStopped () {
      return this.pair.primaryvirtualmachinestate === 'Stopped' || (this.primary && this.resource.state === 'Stopped' && !this.pair.primaryvirtualmachinestate)
    },
    verifying () { return this.primaryStopped && ['timeout', 'shutdown'].includes(this.phase) },
    unavailableStop () { return this.primaryStopped && !this.starting && !this.verifying },
    ribbonHint () {
      if (!this.primary) return 'replicaHint'
      if (this.secondaryActive) return 'fenced'
      if (this.verifying) return 'verifyHint'
      if (this.phase === 'stopped') return 'resumeHint'
      if (this.unavailableStop) return 'unexpected'
      if (this.starting) return 'retryHint'
      return 'primaryHint'
    },
    status () {
      if (this.verifying) return this.t('verify')
      if (this.unavailableStop && !this.secondaryActive) return this.t('check')
      if (this.phase) return this.t(this.phase)
      if (this.secondaryActive) return this.t(this.primary ? 'isolated' : 'active')
      if (this.pair.activeside !== 'primary' || this.warning) return this.t('check')
      return this.t(this.primary ? 'active' : 'standby')
    },
    canNavigate () {
      return this.primary ? this.showFt : this.pair.primaryvirtualmachineuuid && this.$store.getters.apis.listVirtualMachines
    },
    starting () { return ['stopped', 'starting', 'reprotecting'].includes(this.phase) },
    available () {
      return (!this.pair.mirrorstate || this.pair.mirrorstate === 'failed') && !this.unavailableStop && this.pair.powergeneration && (this.phase || this.pair.activeside === 'primary' &&
        this.pair.transportstate === 'mirroring' && this.pair.adminstate === 'active')
    },
    choices () {
      if (this.primaryStopped) return []
      if (this.phase === 'timeout') return ['stop', 'force']
      if (this.phase) return ['stop']
      return ['stop', ...('plannedSwitchoverFtctlProtection' in this.$store.getters.apis ? ['switch'] : []), 'release']
    },
    danger () { return ['release', 'force'].includes(this.choice) },
    volumes () {
      const value = this.pair.secondaryvolumes
      return Array.isArray(value) ? value : value?.ftctlprotectionvolume || []
    },
    valid () {
      return this.primary && this.available && !this.loading && !this.busy && !!this.choice &&
        (this.choice !== 'force' || (this.phase === 'timeout' && this.ack)) &&
        (this.choice !== 'release' || (this.volumes.length && this.name === (this.resource.displayname || this.resource.name)))
    }
  },
  watch: {
    'resource.id': { immediate: true, handler: 'load' },
    'resource.ftctlprotected': 'load'
  },
  mounted () {
    if (this.ribbon) this.refreshTimer = setInterval(() => this.load(true), 15000)
  },
  beforeUnmount () { clearInterval(this.refreshTimer); this.epoch++ },
  methods: {
    t (key) { return this.$t('ft.power.' + key) },
    navigate () {
      if (this.primary) this.$emit('tab', 'ftctl')
      else this.$router.push({ path: '/vm/' + this.pair.primaryvirtualmachineuuid, query: { tab: 'ftctl' } })
    },
    async load (quiet = false) {
      const epoch = ++this.epoch
      if (quiet !== true) this.pair = {}
      this.choice = this.name = ''
      this.ack = this.failed = false
      if (!this.resource.id || !this.$store.getters.apis.getFtctlProtection || (this.ribbon && !this.resource.ftctlprotected)) return
      this.loading = true
      try {
        const response = await getAPI('getFtctlProtection', { virtualmachineid: this.resource.id })
        if (epoch !== this.epoch) return
        const data = response.getftctlprotectionresponse || response
        const value = data.ftctlprotection || data
        this.pair = Array.isArray(value) ? value[0] || {} : value
        this.failed = this.pair.mode === 'ft' && !this.role
        if (this.verifying) this.choice = 'verify'
        else if (this.starting) this.choice = this.phase === 'stopped' ? 'start' : 'retry'
      } catch (e) {
        if (epoch === this.epoch) this.failed = true
      } finally {
        if (epoch === this.epoch) this.loading = false
      }
    },
    async submit () {
      if (!this.valid) return
      const epoch = this.epoch
      this.busy = true
      this.error = ''
      const api = this.choice === 'switch' ? 'plannedSwitchoverFtctlProtection' : 'plannedStopFtctlProtection'
      const params = { virtualmachineid: this.resource.id }
      if (!['switch', 'release'].includes(this.choice)) {
        params.poweroperation = this.starting ? 'start' : this.choice
        params.powergeneration = this.pair.powergeneration
        params.confirmedloss = this.choice === 'force' && this.ack
      }
      try {
        const response = await postAPI(api, params)
        const id = response[api.toLowerCase() + 'response']?.jobid || response.jobid
        if (!id) throw new Error(this.t('check'))
        while (epoch === this.epoch) {
          await new Promise(resolve => setTimeout(resolve, 2500))
          if (epoch !== this.epoch) return
          const res = await getAPI('queryAsyncJobResult', { jobid: id })
          const job = res.queryasyncjobresultresponse || res
          if (Number(job.jobstatus) === 0) continue
          if (Number(job.jobstatus) !== 1) throw new Error(job.jobresult?.errortext || this.t('check'))
          if (this.starting) {
            this.$message.info(this.t('watch.pending'))
          } else {
            this.$message.success(this.t(this.choice) + ' · ' + this.$t('label.succeeded'))
          }
          this.$emit('refresh-data')
          this.$emit('close-action')
          return
        }
      } catch (e) {
        if (epoch !== this.epoch) return
        await this.load()
        this.error = this.phase === 'timeout' ? this.t('timeout') : e.message || this.t('check')
        this.$emit('refresh-data')
      } finally {
        this.busy = false
      }
    }
  }
}
</script>

<style scoped>
.ft-power-body { min-width: 0; }
.ft-power-scroll {
  height: min(216px, 52vh);
  overflow: auto;
  overflow-wrap: anywhere;
  padding-inline: 2px;
}
.ft-power-compact { height: min(108px, 52vh); }
.ft-power-target, .ft-power-choices { display: flex; flex-wrap: wrap; gap: 8px 16px; margin-bottom: 14px; }
.ft-power-target { justify-content: space-between; }
.ft-power-review { display: grid; gap: 8px; margin-top: 14px; }
.ft-power-submit { min-width: min(15rem, 55vw); }
</style>
