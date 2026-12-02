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

const gib = bytes => (bytes / (1024 ** 3)).toLocaleString(undefined, { maximumFractionDigits: 2 })

export const gpuMode = record => {
  if (record.parentgpudeviceid || record.gpudevicetype === 'MDEV') return 'vgpu'
  if (record.vgpuprofilename) return record.vgpuprofilename.toLowerCase() === 'passthrough' ? 'passthrough' : 'vgpu'
  return record.gpudevicetype === 'PCI' ? 'passthrough' : 'unknown'
}

export const gpuInventoryMode = record => {
  const mode = gpuMode(record)
  return mode === 'passthrough' && !record.virtualmachineid ? 'physical' : mode
}

export const gpuPercent = value => Number.isFinite(value) ? value.toLocaleString() + '%' : '—'

export const gpuMemory = value => Number.isFinite(value?.memoryUsedBytes)
  ? gib(value.memoryUsedBytes) + (Number.isFinite(value.memoryTotalBytes) ? ' / ' + gib(value.memoryTotalBytes) : '') + ' GiB'
  : '—'

export const profileVram = value => Number.isFinite(value) && value > 0
  ? (value / 1024).toLocaleString(undefined, { maximumFractionDigits: 2 }) + ' GiB'
  : '—'

export const makeGpuTrend = (reading, metric, max) => {
  const end = reading.observedAt
  const windowMs = 900000
  const points = Number.isFinite(end) && max > 0
    ? (reading.history || []).filter(sample => Number.isFinite(sample[metric]) && sample[metric] >= 0 &&
      sample.observedAt >= end - windowMs && sample.observedAt <= end)
      .map(sample => ({
        at: sample.observedAt,
        x: 2 + (sample.observedAt - end + windowMs) / windowMs * 296,
        y: 79 - Math.min(sample[metric] / max, 1) * 78
      }))
    : []
  const joins = (point, other) => other && Math.abs(point.at - other.at) <= 75000
  return {
    points,
    line: points.map((point, i) => (joins(point, points[i - 1]) ? 'L' : 'M') + point.x + ' ' + point.y).join(' '),
    isolated: points.filter((point, i) => !joins(point, points[i - 1]) && !joins(point, points[i + 1]))
  }
}
