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
    <a-alert v-if="restoredVolume" type="success" show-icon :message="$t('message.ftctl.change.restore.complete')">
      <template #description>
        <router-link :to="'/volume/' + restoredVolume.id">{{ restoredVolume.name }}</router-link>
      </template>
    </a-alert>
    <a-form-item :label="$t('label.ftctl.change.restore.copy')" name="copy">
      <a-select id="ft-restore-copy" v-model:value="form.copy" :options="copyOptions" :disabled="submitting" @change="selectCopy" />
    </a-form-item>
    <a-form-item :label="$t('label.volume')" name="disk">
      <a-select id="ft-restore-disk" v-model:value="form.disk" :options="disks" :disabled="submitting" />
    </a-form-item>
    <a-form-item :label="$t('label.storagepool')" name="pool">
      <a-select id="ft-restore-pool" v-model:value="form.pool" :options="pools" :disabled="submitting" :loading="loading" @change="selectPool" />
    </a-form-item>
    <a-form-item :label="$t('label.diskoffering')" name="offering">
      <a-select id="ft-restore-offering" v-model:value="form.offering" :options="eligibleOfferings" :disabled="submitting || !form.pool" :loading="loading" />
    </a-form-item>
  </a-form>
</template>

<script>
import { getAPI, postAPI } from '@/api'
import { v4 as uuid } from 'uuid'

export default {
  name: 'FtctlRestoreVolume',
  props: {
    vmId: { type: String, required: true },
    zoneId: { type: String, default: undefined },
    copies: { type: Array, required: true },
    failbackCopy: { type: Boolean, default: false }
  },
  emits: ['status'],
  data () {
    return {
      form: {},
      pools: [],
      offerings: [],
      loading: false,
      submitting: false,
      error: '',
      disposed: false,
      requestId: null,
      requestKey: '',
      restoredVolume: null
    }
  },
  computed: {
    copyOptions () {
      return this.copies.map(copy => ({
        label: new Date(copy.created).toLocaleString() + ' · ' +
          this.$t(copy.scope === 'volume' ? 'label.volume' : 'label.ftctl.change.snapshot.all.disks'),
        value: copy.id
      }))
    },
    disks () {
      return (this.copies.find(copy => copy.id === this.form.copy)?.disks || [])
        .map(disk => ({ label: disk.name, value: disk.id }))
    },
    eligibleOfferings () {
      const pool = this.pools.find(item => item.value === this.form.pool)
      return pool ? this.offerings.filter(offering => offering.local === pool.local) : []
    },
    ready () {
      return Boolean(this.form.copy && this.form.disk && this.form.pool && this.form.offering) && !this.submitting
    }
  },
  watch: {
    ready: { immediate: true, handler () { this.emitStatus() } },
    submitting () { this.emitStatus() }
  },
  async mounted () {
    this.loading = true
    try {
      const args = this.zoneId ? { zoneid: this.zoneId } : {}
      const [pools, offerings] = await Promise.all([
        getAPI('listStoragePools', args), getAPI('listDiskOfferings', args)
      ])
      if (this.disposed) return
      this.pools = (pools.liststoragepoolsresponse?.storagepool || [])
        .filter(pool => pool.state === 'Up' && ['Filesystem', 'SharedMountPoint'].includes(pool.type))
        .map(pool => ({ value: pool.id, label: pool.name, local: pool.scope === 'HOST' }))
      this.offerings = (offerings.listdiskofferingsresponse?.diskoffering || [])
        .map(offering => ({ value: offering.id, label: offering.name, local: offering.storagetype === 'local' }))
    } catch (exception) {
      if (!this.disposed) this.error = this.reason(exception)
    } finally {
      if (!this.disposed) this.loading = false
    }
  },
  beforeUnmount () {
    this.disposed = true
  },
  methods: {
    emitStatus () { this.$emit('status', { ready: this.ready, loading: this.submitting }) },
    reason (exception) {
      const data = exception?.response?.data
      return Object.values(data || {}).find(item => item?.errortext)?.errortext || exception?.message || this.$t('message.error')
    },
    selectCopy () {
      this.form.disk = this.disks.length === 1 ? this.disks[0].value : undefined
      this.restoredVolume = null
    },
    selectPool () {
      this.form.offering = undefined
      this.restoredVolume = null
    },
    async submit () {
      if (!this.ready) return
      this.submitting = true
      this.error = ''
      const target = [this.form.copy, this.form.disk, this.form.pool, this.form.offering]
      const key = JSON.stringify(target)
      if (key !== this.requestKey) {
        this.requestKey = key
        this.requestId = uuid()
      }
      try {
        const result = await postAPI('restoreFtctlSnapshotVolume', {
          virtualmachineid: this.vmId,
          snapshotid: target[0],
          diskvolumeid: target[1],
          ...(this.failbackCopy ? { failbackcopy: true } : {}),
          storageid: target[2],
          diskofferingid: target[3],
          requestid: this.requestId
        })
        const jobId = result.restoreftctlsnapshotvolumeresponse?.jobid
        if (!jobId) throw new Error(this.$t('message.ftctl.change.job.missing'))
        while (!this.disposed) {
          const result = await getAPI('queryAsyncJobResult', { jobid: jobId })
          const job = result.queryasyncjobresultresponse
          if (Number(job?.jobstatus) === 1) {
            this.restoredVolume = job.jobresult?.volume
            return
          }
          if (Number(job?.jobstatus) === 2) throw new Error(job.jobresult?.errortext || this.$t('message.error'))
          await new Promise(resolve => setTimeout(resolve, 3500))
        }
      } catch (exception) {
        if (!this.disposed) this.error = this.reason(exception)
      } finally {
        if (!this.disposed) this.submitting = false
      }
    }
  }
}
</script>
