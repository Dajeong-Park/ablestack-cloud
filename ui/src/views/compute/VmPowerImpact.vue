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
  <section class="vm-power-impact" :aria-label="$t('vm.obs.power.target')">
    <a-alert type="warning" show-icon :message="$t('vm.obs.power.' + operation)" :description="$t('vm.obs.power.verify')" />
    <ul class="vm-power-targets" :class="{ 'vm-power-batch': targets.length > 1 }" :tabindex="targets.length > 1 ? 0 : undefined">
      <li v-for="row in targets" :key="row.id">
        <strong>{{ vmDisplayName(row) }}</strong>
        <span v-if="row.project || row.account"> · {{ row.project || row.account }}</span>
        <code>{{ row.id }}</code>
        <span v-if="supported">
          {{ $t('vm.obs.state.' + observationKey(row)) }} · {{ $t('vm.obs.power.when', [observed(row)]) }}
        </span>
      </li>
    </ul>
  </section>
</template>
<script>
import { vmDisplayName } from '@/utils/vmIdentity'
import { observationKey, supportsVmObservation } from '@/utils/vmObservation'

export default {
  name: 'VmPowerImpact',
  props: { targets: { type: Array, required: true }, api: { type: String, required: true } },
  computed: {
    operation () { return this.api.replace('VirtualMachine', '') },
    supported () { return supportsVmObservation(this.$store.getters) }
  },
  methods: {
    vmDisplayName,
    observationKey,
    observed (row) {
      const when = row.observation?.observedat
      return when && Number.isFinite(Date.parse(when)) ? this.$toLocaleDate(when) : this.$t('vm.obs.missing')
    }
  }
}
</script>
<style scoped>
.vm-power-impact { min-width: 0; margin-bottom: 12px; overflow-wrap: anywhere; }
.vm-power-impact :deep(.ant-alert-warning .ant-alert-icon) { color: var(--ui-warning-text) !important; }
.vm-power-targets { list-style: none; margin: 8px 0 0; padding: 0; }
.vm-power-batch { max-height: 28vh; overflow: auto; }
.vm-power-targets li + li { margin-top: 8px; }
.vm-power-targets code { display: block; white-space: normal; }
.vm-power-targets:focus-visible { outline: 2px solid var(--ui-focus); outline-offset: 1px; }
</style>
