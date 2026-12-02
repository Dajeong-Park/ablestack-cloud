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
  <template v-if="status">
    <a-tooltip v-if="compact && status.offsiteconfigured !== false" :title="status.offsitereason || $t('message.backup.copy.native.retries')">
      <a-tag :color="color(status.offsitestate)">{{ $t('label.backup.copy.offsite') }} · {{ label(status.offsitestate) }}</a-tag>
    </a-tooltip>
    <div v-else-if="!compact" class="backup-copy-status">
      <a-descriptions :title="$t('label.backup.copy.outcomes')" bordered :column="1" size="small">
        <a-descriptions-item :label="$t('label.backup.copy.primary')">
          <a-tag :color="color(status.primarystate)">{{ label(status.primarystate) }}</a-tag>
          <small v-if="status.primaryreason">{{ status.primaryreason }}</small>
        </a-descriptions-item>
        <a-descriptions-item :label="$t('label.backup.copy.offsite')">
          <a-tag :color="color(status.offsitestate)">{{ label(status.offsitestate) }}</a-tag>
          <small v-if="status.offsitereason">{{ status.offsitereason }}</small>
          <small v-if="status.offsiteconfigured">{{ $t('message.backup.copy.native.retries') }}</small>
        </a-descriptions-item>
        <a-descriptions-item :label="$t('label.backup.copy.recovery')">
          {{ $t(recoveryAvailable ? 'message.backup.copy.recovery.verified' : 'message.backup.copy.recovery.unconfirmed') }}
          <small v-if="status.verifieduntil">{{ $t('label.backup.copy.verified.until') }}: {{ date(status.verifieduntil) }}</small>
          <small v-if="status.checkedat">{{ $t('label.backup.catalog.checked') }}: {{ date(status.checkedat) }}</small>
        </a-descriptions-item>
      </a-descriptions>
      <p v-if="status.copy?.length">{{ $t('message.backup.copy.expiration') }}</p>
      <a-table v-if="status.copy?.length" :columns="columns" :data-source="status.copy" :row-key="row => row.imageid + ':' + row.number" :pagination="{ pageSize: 10, hideOnSinglePage: true }" :scroll="{ x: 1000 }" size="small">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'image'">
            <div>{{ record.imageid }}</div>
            <small>{{ $t(record.metadata ? 'label.metadata' : 'label.volume') }} · {{ $t(record.owned ? 'label.backup.image.owned' : 'label.backup.image.inherited') }}</small>
            <small>{{ record.backupid }}</small>
          </template>
          <template v-else-if="column.key === 'storage'">
            <div>{{ roleLabel(record.role) }} · Copy {{ record.number }}</div>
            <small>{{ record.storage || '—' }}</small>
          </template>
          <template v-else-if="column.key === 'state'">
            <a-tag :color="color(record.state)">{{ label(record.state) }}</a-tag>
            <small v-if="record.nativestate">{{ record.nativestate }}</small>
            <small v-if="record.error">{{ record.error }}</small>
          </template>
          <template v-else-if="column.key === 'expiration'">
            <div>{{ $t('label.backup.copy.actual.expiration') }}: {{ date(record.expiration) }}</div>
            <small v-if="record.plannedexpiration">{{ $t('label.backup.copy.planned.expiration') }}: {{ date(record.plannedexpiration) }}</small>
            <small v-if="record.copydate">{{ $t('label.backup.copy.created') }}: {{ date(record.copydate) }}</small>
          </template>
          <template v-else>
            <div>{{ record.jobid || '—' }}<span v-if="record.jobstate"> · {{ record.jobstate }}</span><span v-if="record.jobstatus != null"> ({{ record.jobstatus }})</span></div>
            <small v-if="record.retrycount">{{ $t('label.backup.copy.retry.count') }}: {{ record.retrycount }}</small>
            <small v-if="record.lastretryat">{{ date(record.lastretryat) }}</small>
          </template>
        </template>
      </a-table>
    </div>
  </template>
</template>

<script>
const STATES = ['UNKNOWN', 'VERIFIED', 'UNPROTECTED', 'UNAVAILABLE', 'NOT_CONFIGURED', 'PENDING', 'RUNNING', 'RETRYING', 'PAUSED', 'FAILED', 'CANCELED', 'COMPLETED', 'VERIFYING', 'PARTIAL', 'EXPIRED']
export default {
  name: 'BackupCopyStatus',
  props: { status: { type: Object, default: null }, compact: { type: Boolean, default: false } },
  computed: {
    recoveryAvailable () {
      return this.status?.restoreavailable === true && Date.parse(this.status?.verifieduntil) > Date.now()
    },
    columns () {
      return [{ key: 'image', title: this.$t('label.backup.staging.catalog.reference'), width: 240 },
        { key: 'storage', title: this.$t('label.backup.copy.destination'), width: 220 },
        { key: 'state', title: this.$t('label.state'), width: 180 },
        { key: 'expiration', title: this.$t('label.backup.copy.expiration'), width: 260 },
        { key: 'job', title: this.$t('label.backup.image.netbackup.job.id'), width: 160 }]
    }
  },
  methods: {
    label (state) { return STATES.includes(state) ? state : 'UNKNOWN' },
    roleLabel (role) { return this.$t('label.backup.copy.' + (['PRIMARY', 'OFFSITE'].includes(role) ? role.toLowerCase() : 'additional')) },
    color (state) {
      if (['VERIFIED', 'COMPLETED'].includes(state)) return 'green'
      if (['FAILED', 'UNPROTECTED', 'UNAVAILABLE'].includes(state)) return 'red'
      if (['EXPIRED', 'CANCELED', 'NOT_CONFIGURED'].includes(state)) return undefined
      return 'orange'
    },
    date (value) { return value ? this.$toLocaleDate(value) : '—' }
  }
}
</script>

<style scoped>
.backup-copy-status { margin-top: 16px; }
small { display: block; overflow-wrap: anywhere; }
</style>
