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
  <a-table
    class="ftctl-event-table"
    size="small"
    table-layout="fixed"
    :columns="columns"
    :data-source="events"
    row-key="displayKey"
    :pagination="full && events.length > 10 ? { pageSize: 10, showSizeChanger: false } : false">
    <template #bodyCell="{ column, record }">
      <span v-if="column.key === 'timestamp'" class="ftctl-event-table__text" :title="record.timestamp">
        {{ eventTime(record.timestamp) }}
      </span>
      <template v-else-if="column.key === 'event'">
        <span class="ftctl-event-table__text" :title="record.event">{{ record.event || '-' }}</span>
        <small v-if="record.details" class="ftctl-event-table__text ftctl-event-table__summary" :title="summary(record.details)">
          {{ summary(record.details) }}
        </small>
      </template>
      <template v-else-if="column.key === 'result'">
        <a-tag v-if="record.result" class="ftctl-event-table__result" :color="resultColor(record.result)" :title="record.result">{{ record.result }}</a-tag>
        <span v-else>-</span>
      </template>
    </template>
    <template v-if="full" #expandedRowRender="{ record }">
      <dl class="ftctl-event-table__metadata">
        <div v-if="record.timestamp"><dt>{{ $t('label.ftctl.timestamp') }}</dt><dd>{{ record.timestamp }}</dd></div>
        <div v-if="record.stage"><dt>{{ $t('label.ftctl.stage') }}</dt><dd>{{ record.stage }}</dd></div>
        <div v-if="record.vm"><dt>{{ $t('label.virtualmachine') }}</dt><dd>{{ record.vm }}</dd></div>
        <div v-if="record.scanid"><dt>{{ $t('label.ftctl.event.scan') }}</dt><dd>{{ record.scanid }}</dd></div>
        <div v-if="record.rc !== null && record.rc !== undefined"><dt>{{ $t('label.ftctl.rc') }}</dt><dd>{{ record.rc }}</dd></div>
      </dl>
      <pre v-if="record.details" class="ftctl-event-table__details">{{ formatDetails(record.details) }}</pre>
    </template>
  </a-table>
</template>

<script>
export default {
  name: 'FtctlEventTable',
  props: {
    events: { type: Array, required: true },
    resultColor: { type: Function, required: true },
    full: { type: Boolean, default: false }
  },
  computed: {
    columns () {
      return [
        { title: this.$t('label.ftctl.timestamp'), key: 'timestamp', width: '28%' },
        { title: this.$t('label.event'), key: 'event' },
        { title: this.$t('label.ftctl.result'), key: 'result', width: '24%' }
      ]
    }
  },
  methods: {
    eventTime (value) {
      if (!value) return '-'
      return this.$toLocaleDate(value)
    },
    parseDetails (details) {
      if (typeof details !== 'string') return details
      try {
        return JSON.parse(details)
      } catch {
        return details
      }
    },
    summary (details) {
      const content = this.parseDetails(details)
      if (!content || typeof content !== 'object') return String(content ?? '')
      const message = content.reason || content.message || content.error
      if (typeof message === 'string') return message
      return Object.entries(content)
        .filter(([, value]) => value != null && typeof value !== 'object')
        .slice(0, 2)
        .map(([key, value]) => key + '=' + value)
        .join(', ')
    },
    formatDetails (details) {
      const content = this.parseDetails(details)
      return typeof content === 'object' ? JSON.stringify(content, null, 2) : String(content)
    }
  }
}
</script>

<style scoped>
.ftctl-event-table { min-width: 0; }
.ftctl-event-table :deep(.ant-table-content > table) { width: 100%; }
.ftctl-event-table :deep(.ant-table-thead > tr > th) {
  background: var(--ui-bg-page);
  color: var(--ui-text-primary);
  overflow-wrap: anywhere;
}

.ftctl-event-table :deep(.ant-table-tbody > tr > td) { color: var(--ui-text-primary); }
.ftctl-event-table :deep(.ant-table-cell) { white-space: normal; }
.ftctl-event-table__text,
.ftctl-event-table__result {
  display: block;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.ftctl-event-table__result { display: inline-block; margin-inline-end: 0; vertical-align: middle; }
.ftctl-event-table__summary { color: var(--ui-text-secondary); }
.ftctl-event-table__metadata {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 9rem), 1fr));
  gap: 8px 16px;
  margin: 0;
}

.ftctl-event-table__metadata dt { color: var(--ui-text-secondary); }
.ftctl-event-table__metadata dd { margin: 0; overflow-wrap: anywhere; }
.ftctl-event-table__details {
  margin: 12px 0 0;
  padding: 12px;
  border-radius: 6px;
  background: var(--ui-bg-page);
  color: var(--ui-text-primary);
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

@media (max-width: 576px) {
  .ftctl-event-table :deep(.ant-table-thead > tr > th),
  .ftctl-event-table :deep(.ant-table-tbody > tr > td) { padding-inline: 6px; }
}
</style>
