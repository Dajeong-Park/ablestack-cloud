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
  <a-descriptions v-if="rows.length" size="small" :column="1" bordered>
    <a-descriptions-item
      v-for="row in rows"
      :key="row.key"
      :label="$t(row.label)">
      {{ row.details.join(' · ') }}
    </a-descriptions-item>
  </a-descriptions>
</template>

<script>
const specLabels = {
  source: 'label.dr.compute.source',
  planTarget: 'label.dr.compute.plan.target',
  operatingTarget: 'label.dr.compute.operating.target',
  executionTarget: 'label.dr.compute.execution.target',
  before: 'label.dr.compute.before',
  after: 'label.dr.compute.after'
}

export default {
  name: 'DrComputeSpecifications',
  props: {
    specifications: { type: Object, default: () => ({}) }
  },
  computed: {
    rows () {
      return Object.entries(specLabels).flatMap(([key, label]) => {
        const spec = this.specifications?.[key]
        if (!spec) return []
        const details = [
          spec.offeringName || spec.serviceOfferingId,
          spec.cpuNumber > 0 && this.$t('label.dr.compute.cpu.value', [spec.cpuNumber]),
          spec.cpuSpeed > 0 && this.$t('label.dr.compute.speed.value', [spec.cpuSpeed]),
          spec.memoryMiB > 0 && this.$t('label.dr.compute.memory.value', [spec.memoryMiB]),
          spec.diskCount > 0 && this.$t('label.dr.compute.disks.value', [spec.diskCount])
        ].filter(Boolean)
        return details.length ? [{ key, label, details }] : []
      })
    }
  }
}
</script>
