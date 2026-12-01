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
  <mold-dialog size="lg" focus-guard form-actions :visible="true" :title="$t('label.host.gpu.usage')" @cancel="$emit('close')">
    <a-descriptions :column="{ xs: 1, sm: 2 }" size="small" bordered>
      <a-descriptions-item :label="$t('label.busaddress')">{{ device.busaddress }}</a-descriptions-item>
      <a-descriptions-item :label="$t('label.gpucardname')">{{ device.gpucardname }}</a-descriptions-item>
      <a-descriptions-item v-if="device.vgpuprofilename" :label="$t('label.vgpu.profile')">{{ device.vgpuprofilename }}</a-descriptions-item>
      <a-descriptions-item v-if="device.virtualmachinename" :label="$t('label.virtualmachine')">{{ device.virtualmachinename }}</a-descriptions-item>
    </a-descriptions>
    <a-alert
      v-if="status !== 'available'"
      class="gpu-usage-state"
      show-icon
      :type="['failed', 'stale'].includes(status) ? 'warning' : 'info'"
      :message="$t('message.host.gpu.usage.' + status)" />
    <template v-if="metrics">
      <div class="gpu-usage-observed" role="status">{{ $t('label.host.gpu.usage.observed', { time: observedAt }) }}</div>
      <dl class="gpu-usage-snapshot">
        <div v-for="metric in rows" :key="metric.label">
          <dt>{{ $t(metric.label) }}</dt><dd>{{ metric.value }}</dd>
        </div>
      </dl>
      <div class="gpu-usage-trend-heading">
        <strong>{{ $t('label.host.gpu.usage.trend') }}</strong>
        <label for="host-gpu-usage-range">{{ $t('label.host.gpu.usage.range') }}</label>
        <a-select
          id="host-gpu-usage-range"
          v-model:value="minutes"
          :options="[5, 15].map(value => ({ value, label: $t('label.host.gpu.usage.minutes', { count: value }) }))" />
      </div>
      <div v-if="points.length" class="gpu-usage-trend">
        <div class="gpu-usage-axis" aria-hidden="true"><span>100%</span><span>50%</span><span>0%</span></div>
        <svg viewBox="0 0 420 100" preserveAspectRatio="none" role="img" :aria-label="chartDescription">
          <path class="gpu-usage-grid" d="M0 1H420 M0 50H420 M0 99H420" />
          <path v-if="line" class="gpu-usage-line" :d="line" />
          <circle v-for="point in isolatedPoints" :key="point.timestamp" class="gpu-usage-point" :cx="point.x" :cy="point.y" r="3" />
        </svg>
        <div class="gpu-usage-time"><span>{{ $t('label.host.gpu.usage.minutes.ago', { count: minutes }) }}</span><span>{{ $t('label.host.gpu.usage.latest') }}</span></div>
      </div>
      <p v-else>{{ $t('message.host.gpu.usage.no.history') }}</p>
    </template>
    <mold-dialog-actions>
      <a-button @click="$emit('close')">{{ $t('label.close') }}</a-button>
      <a-button type="primary" :loading="loading" @click="$emit('refresh')">{{ $t('label.host.gpu.usage.refresh') }}</a-button>
    </mold-dialog-actions>
  </mold-dialog>
</template>

<script>
import MoldDialog from '@/components/view/MoldDialog'
import MoldDialogActions from '@/components/view/MoldDialogActions'

const maximumGap = 75000
const format = (value, digits = 0) => Number.isFinite(value)
  ? Number(value.toFixed(digits)).toLocaleString()
  : undefined
const units = (value, unit, digits = 0) => Number.isFinite(value) ? format(value, digits) + unit : '—'

export default {
  name: 'HostGpuUsageDialog',
  components: { MoldDialog, MoldDialogActions },
  props: {
    device: { type: Object, required: true },
    reading: { type: Object, default: undefined },
    loading: Boolean,
    failed: Boolean
  },
  emits: ['close', 'refresh'],
  data () {
    return { minutes: 15 }
  },
  computed: {
    status () {
      if (this.failed) return this.metrics ? 'stale' : 'failed'
      return this.reading?.status || 'pending'
    },
    observedAt () {
      return Number.isFinite(this.reading?.observedAt) ? new Date(this.reading.observedAt).toLocaleTimeString() : '—'
    },
    metrics () {
      return this.reading?.metrics
    },
    rows () {
      if (!this.metrics) return []
      const m = this.metrics
      const rows = [
        {
          label: 'label.host.gpu.utilization',
          value: Number.isFinite(m.utilizationPercent) ? units(m.utilizationPercent, '%') : this.$t('label.host.gpu.usage.' + (m.utilizationStatus || 'pending'))
        },
        {
          label: 'label.host.gpu.usage.memory',
          value: Number.isFinite(m.memoryUsedBytes) && Number.isFinite(m.memoryTotalBytes)
            ? format(m.memoryUsedBytes / (1024 ** 3), 2) + ' / ' + units(m.memoryTotalBytes / (1024 ** 3), ' GiB', 2)
            : '—'
        }
      ]
      if (Number.isFinite(m.temperatureCelsius)) rows.push({ label: 'label.host.gpu.usage.temperature', value: units(m.temperatureCelsius, ' °C') })
      if (Number.isFinite(m.powerWatts)) rows.push({ label: 'label.host.gpu.usage.power', value: units(m.powerWatts, ' W', 1) })
      return rows
    },
    points () {
      const end = this.reading?.observedAt
      if (!Number.isFinite(end)) return []
      const windowMs = this.minutes * 60000
      const start = end - windowMs
      return (this.reading.history || [])
        .filter(sample => sample.observedAt >= start && sample.observedAt <= end && Number.isFinite(sample.utilizationPercent))
        .map(sample => ({
          timestamp: sample.observedAt,
          x: (sample.observedAt - start) / windowMs * 420,
          y: 99 - sample.utilizationPercent * 0.98
        }))
    },
    line () {
      return this.points.map((point, index) => {
        const joined = index > 0 && point.timestamp - this.points[index - 1].timestamp <= maximumGap
        return (joined ? 'L' : 'M') + point.x + ' ' + point.y
      }).join(' ')
    },
    isolatedPoints () {
      return this.points.filter((point, index, points) =>
        (!points[index - 1] || point.timestamp - points[index - 1].timestamp > maximumGap) &&
        (!points[index + 1] || points[index + 1].timestamp - point.timestamp > maximumGap))
    },
    chartDescription () {
      return this.$t('label.host.gpu.usage.trend.range', { minutes: this.minutes })
    }
  }
}
</script>

<style scoped>
.gpu-usage-state, .gpu-usage-observed, .gpu-usage-snapshot, .gpu-usage-trend-heading {
  margin: 12px 0;
}
.gpu-usage-observed, .gpu-usage-axis, .gpu-usage-time, .gpu-usage-snapshot dt {
  color: var(--ui-text-secondary);
  font-size: 12px;
}
.gpu-usage-snapshot {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(125px, 1fr));
  gap: 8px;
}
.gpu-usage-snapshot > div {
  padding: 8px 10px;
  border: 1px solid var(--ui-border);
  border-radius: 4px;
}
.gpu-usage-snapshot dd {
  font-weight: 600;
  margin: 0;
}
.gpu-usage-trend-heading, .gpu-usage-time {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.gpu-usage-trend {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr);
  gap: 4px 8px;
}
.gpu-usage-axis {
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  align-items: flex-end;
  line-height: 1;
}
.gpu-usage-trend svg {
  width: 100%;
  height: 100px;
  overflow: visible;
}
.gpu-usage-time {
  grid-column: 2;
}
.gpu-usage-grid {
  stroke: var(--ui-border);
  vector-effect: non-scaling-stroke;
}
.gpu-usage-line, .gpu-usage-point {
  stroke: var(--ui-primary, #096acb);
  vector-effect: non-scaling-stroke;
}
.gpu-usage-line {
  fill: none;
  stroke-width: 2;
}
.gpu-usage-point {
  fill: var(--ui-primary, #096acb);
}
</style>
