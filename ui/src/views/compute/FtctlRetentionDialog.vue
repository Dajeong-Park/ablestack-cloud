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
    :title="$t('label.ftctl.retention')"
    :visible="true"
    size="lg"
    focus-guard
    @cancel="$emit('closed')">
    <a-spin :spinning="loading">
      <a-alert v-if="error" type="error" show-icon :message="error" />
      <a-alert v-if="info.reason" type="warning" show-icon :message="info.reason" />
      <a-alert v-if="info.capacitywarning" type="warning" show-icon :message="$t('message.ftctl.retention.capacity')" />
      <a-radio-group v-model:value="view" class="ft-retention-block">
        <a-radio-button value="policy">{{ $t('label.ftctl.retention.policy') }}</a-radio-button>
        <a-radio-button value="restore" :disabled="!restorable.length">{{ $t('label.ftctl.change.restore') }}</a-radio-button>
      </a-radio-group>
      <template v-if="view === 'policy'">
        <a-form layout="vertical">
          <a-form-item :label="$t('label.ftctl.retention.pool')">
            <a-select id="ft-retention-pool" v-model:value="policy.pool" :options="pools" :disabled="busy" />
          </a-form-item>
          <a-row :gutter="16">
            <a-col :span="12">
              <a-form-item :label="$t('label.ftctl.retention.days')">
                <a-input-number id="ft-retention-days" v-model:value="policy.days" :min="1" :max="3650" :disabled="busy" />
              </a-form-item>
            </a-col>
            <a-col :span="12">
              <a-form-item :label="$t('label.ftctl.retention.count')">
                <a-input-number id="ft-retention-count" v-model:value="policy.count" :min="1" :max="100" :disabled="busy" />
              </a-form-item>
            </a-col>
          </a-row>
        </a-form>
        <a-alert type="info" show-icon :message="$t('message.ftctl.retention.rule')" />
        <a-table :columns="columns" :data-source="info.copies || []" row-key="id" size="small" :pagination="{ pageSize: 6 }" class="ft-retention-block">
          <template #bodyCell="{ column, record }">
            <template v-if="column.key === 'copy'">
              <div :title="record.id">{{ record.id.slice(0, 8) }}</div>
              <div>{{ record.hostname }}</div>
            </template>
            <template v-else-if="column.key === 'state'">
              <a-tag>{{ $t('label.ftctl.retention.state.' + record.state) }}</a-tag>
              <a-tag v-if="record.pinned">{{ $t('label.ftctl.retention.pinned') }}</a-tag>
            </template>
            <template v-else-if="column.key === 'expiration'">
              {{ record.completedat ? new Date((record.completedat + (info.days || 30) * 86400) * 1000).toLocaleDateString() : '—' }}
            </template>
            <template v-else-if="column.key === 'actions'">
              <a-space wrap>
                <a-button
                  size="small"
                  :disabled="busy || !['local', 'archived'].includes(record.state)"
                  @click="execute(record.pinned ? 'unpin' : 'pin', record.id)">
                  {{ $t(record.pinned ? 'label.ftctl.retention.unpin' : 'label.ftctl.retention.pin') }}
                </a-button>
                <a-popconfirm :title="$t('message.ftctl.retention.confirm')" @confirm="execute('expire', record.id)">
                  <a-button size="small" danger :disabled="busy || !info.ready || !record.eligible">{{ $t('label.delete') }}</a-button>
                </a-popconfirm>
              </a-space>
            </template>
          </template>
        </a-table>
      </template>
      <FtctlRestoreVolume
        v-else
        ref="restore"
        :vm-id="resource.id"
        :zone-id="resource.zoneid"
        :copies="restorable"
        failback-copy
        @status="restoreStatus = $event" />
    </a-spin>
    <template #footer>
      <a-button :disabled="busy" @click="refresh">{{ $t('label.refresh') }}</a-button>
      <a-button @click="$emit('closed')">{{ $t('label.close') }}</a-button>
      <template v-if="view === 'policy'">
        <a-button :disabled="busy || !info.ready || !info.storageid" @click="execute('maintain')">{{ $t('label.ftctl.retention.run') }}</a-button>
        <a-button type="primary" :disabled="busy || !policy.pool || !policy.days || !policy.count" @click="execute('configure')">{{ $t('label.save') }}</a-button>
      </template>
      <a-button v-else type="primary" :disabled="!restoreStatus.ready" :loading="restoreStatus.loading" @click="$refs.restore.submit()">
        {{ $t('label.ftctl.change.restore.volume') }}
      </a-button>
    </template>
  </MoldDialog>
</template>

<script>
import { getAPI, postAPI } from '@/api'
import MoldDialog from '@/components/view/MoldDialog'
import FtctlRestoreVolume from '@/views/compute/FtctlRestoreVolume.vue'

export default {
  name: 'FtctlRetentionDialog',
  components: { MoldDialog, FtctlRestoreVolume },
  props: { resource: { type: Object, required: true } },
  emits: ['closed'],
  data () {
    return {
      info: {},
      policy: { days: 30, count: 3 },
      pools: [],
      view: 'policy',
      restoreStatus: {},
      loading: false,
      busy: false,
      disposed: false,
      error: ''
    }
  },
  computed: {
    columns () {
      return [
        { key: 'copy', title: this.$t('label.ftctl.change.restore.copy') },
        { key: 'state', title: this.$t('label.state') },
        { key: 'expiration', title: this.$t('label.ftctl.retention.expiration') },
        { key: 'actions', title: this.$t('label.actions') }
      ]
    },
    restorable () {
      return (this.info.copies || []).filter(copy => copy.state === 'archived').map(copy => ({
        id: copy.id,
        created: copy.completedat * 1000,
        scope: 'vm',
        disks: (copy.disks || []).map(disk => ({ id: disk.target, name: disk.target }))
      }))
    }
  },
  mounted () { this.refresh() },
  beforeUnmount () { this.disposed = true },
  methods: {
    reason (err) {
      return Object.values(err?.response?.data || {}).find(item => item?.errortext)?.errortext ||
        err?.message || this.$t('message.error')
    },
    async refresh () {
      this.loading = true
      this.error = ''
      try {
        const [retention, pools] = await Promise.all([
          getAPI('getFtctlRetention', { virtualmachineid: this.resource.id }),
          getAPI('listStoragePools', { zoneid: this.resource.zoneid, type: 'SharedMountPoint' })
        ])
        if (this.disposed) return
        const result = retention.getftctlretentionresponse
        this.info = result?.ftctlretention || result || {}
        this.policy = { pool: this.info.storageid, days: this.info.days || 30, count: this.info.count || 3 }
        this.pools = (pools.liststoragepoolsresponse?.storagepool || [])
          .filter(pool => pool.type === 'SharedMountPoint' && pool.state === 'Up')
          .map(pool => ({ value: pool.id, label: pool.name }))
      } catch (err) {
        if (!this.disposed) this.error = this.reason(err)
      } finally {
        this.loading = false
      }
    },
    async execute (action, setid) {
      if (this.busy) return
      this.busy = true
      this.error = ''
      try {
        const params = { virtualmachineid: this.resource.id, action }
        if (setid) params.setid = setid
        if (action === 'configure') Object.assign(params, { storageid: this.policy.pool, days: this.policy.days, count: this.policy.count })
        const response = await postAPI('updateFtctlRetention', params)
        const id = response.updateftctlretentionresponse?.jobid
        if (!id) throw Error(this.$t('message.ftctl.change.job.missing'))
        while (!this.disposed) {
          const result = (await getAPI('queryAsyncJobResult', { jobid: id })).queryasyncjobresultresponse
          if (Number(result?.jobstatus) === 1) {
            await this.refresh()
            return
          }
          if (Number(result?.jobstatus) === 2) throw Error(result.jobresult?.errortext || this.$t('message.error'))
          await new Promise(resolve => setTimeout(resolve, 2200))
        }
      } catch (err) {
        if (!this.disposed) this.error = this.reason(err)
      } finally {
        this.busy = false
      }
    }
  }
}
</script>

<style scoped>
.ft-retention-block {
  margin: 12px 0;
}
</style>
