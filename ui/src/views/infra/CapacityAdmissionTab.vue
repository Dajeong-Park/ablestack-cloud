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
  <a-space direction="vertical" :size="16" class="capacity-admission" v-if="capacity">
    <a-descriptions size="small" :column="{ xs: 1, sm: 2, lg: 3 }" bordered>
      <a-descriptions-item :label="$t('label.capacity.admission.mode')">
        {{ $t('label.capacity.admission.mode.' + capacity.mode) }}
      </a-descriptions-item>
      <a-descriptions-item :label="$t('label.capacity.admission.sample')">
        <a-tag :color="capacity.state === 'READY' ? 'success' : 'warning'">
          {{ $t('label.capacity.admission.state.' + capacity.state.toLowerCase()) }}
        </a-tag>
      </a-descriptions-item>
      <a-descriptions-item :label="$t('label.capacity.admission.sample.time')">
        {{ capacity.observedat ? $toLocaleDate(new Date(capacity.observedat).toISOString()) : '—' }}
      </a-descriptions-item>
      <a-descriptions-item v-if="capacity.eligiblehosts != null" :label="$t('label.capacity.admission.host.coverage')">
        {{ capacity.measuredhosts }} / {{ capacity.eligiblehosts }}
      </a-descriptions-item>
      <a-descriptions-item v-if="capacity.physicalstoragewritable != null" :label="$t('label.capacity.admission.writable')">
        {{ format('storage', capacity.physicalstoragewritable) }}
      </a-descriptions-item>
      <a-descriptions-item v-if="capacity.backendwritable === false" :label="$t('label.capacity.admission.backend')">
        <a-tag color="error">{{ $t('message.capacity.admission.backend') }}</a-tag>
      </a-descriptions-item>
    </a-descriptions>
    <a-table
      size="small"
      :columns="columns"
      :data-source="rows"
      :pagination="false"
      :scroll="{ x: 780 }"
      row-key="key" />
  </a-space>
</template>

<script>
export default {
  name: 'CapacityAdmissionTab',
  props: {
    resource: { type: Object, required: true }
  },
  computed: {
    capacity () {
      return this.resource.capacityadmission
    },
    numberLocale () {
      return this.$i18n.locale.replace('_', '-')
    },
    columns () {
      return [
        { title: this.$t('label.resource'), dataIndex: 'name' },
        { title: this.$t('label.capacity.admission.physical.used'), dataIndex: 'used', align: 'right' },
        { title: this.$t('label.capacity.admission.physical.total'), dataIndex: 'total', align: 'right' },
        { title: this.$t('label.allocated'), dataIndex: 'allocated', align: 'right' },
        { title: this.$t('label.reserved'), dataIndex: 'reserved', align: 'right' },
        { title: this.$t('label.capacity.admission.allocated.limit'), dataIndex: 'allocationLimit', align: 'right' },
        { title: this.$t('label.capacity.admission.threshold'), dataIndex: 'threshold', align: 'right' }
      ]
    },
    rows () {
      const c = this.capacity
      if (this.resource.disksizetotal != null) {
        return [{
          key: 'storage',
          name: this.$t('label.storage'),
          used: this.format('storage', c.physicalstorageused),
          total: this.format('storage', c.physicalstorage),
          allocated: this.format('storage', c.allocated),
          reserved: this.format('storage', c.reserved),
          allocationLimit: this.format('storage', c.allocatedlimit),
          threshold: this.percent(c.storagethreshold)
        }]
      }
      return ['cpu', 'memory'].map(key => {
        const factor = key === 'cpu'
          ? this.resource.cpuovercommitratio
          : this.resource.memoryovercommitratio
        const physical = c['physical' + key]
        const allocationLimit = c[key + 'allocatedlimit'] ?? (physical != null && Number(factor) > 0 ? physical * Number(factor) : null)
        return {
          key,
          name: this.$t('label.' + key),
          used: this.format(key, c['physical' + key + 'used']),
          total: this.format(key, physical),
          allocated: this.format(key, c[key + 'allocated']),
          reserved: this.format(key, c[key + 'reserved']),
          allocationLimit: this.format(key, allocationLimit),
          threshold: this.percent(c[key + 'threshold'])
        }
      })
    }
  },
  methods: {
    format (resource, value) {
      if (value == null || !Number.isFinite(Number(value))) return '—'
      const factor = resource === 'cpu' ? 1000 : 1024 ** 3
      const unit = resource === 'cpu' ? 'GHz' : 'GiB'
      return new Intl.NumberFormat(this.numberLocale, { maximumFractionDigits: 2 }).format(value / factor) + ' ' + unit
    },
    percent (value) {
      return value == null ? '—' : new Intl.NumberFormat(this.numberLocale, {
        style: 'percent',
        maximumFractionDigits: 1
      }).format(value)
    }
  }
}
</script>

<style scoped>
.capacity-admission {
  width: 100%;
}
</style>
