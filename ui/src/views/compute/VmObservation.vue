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
  <section v-if="visible" class="vm-observation" :aria-label="$t('label.observation')">
    <a-alert :type="tone" show-icon>
      <template #message>
        <div class="vm-observation-title">
          <strong>{{ $t('vm.obs.state.' + status) }}</strong>
          <span v-if="mode">{{ $t('vm.obs.policy', [mode]) }}</span>
          <span v-if="observed">{{ $t('vm.obs.observed', [observed]) }}</span>
          <a-button v-if="showEvidence" size="small" type="link" :aria-expanded="expanded" aria-controls="vm-observation-evidence" @click="expanded = !expanded">
            {{ $t(expanded ? 'vm.obs.hide' : 'vm.obs.show') }}
          </a-button>
        </div>
      </template>
      <template v-if="hint || expanded" #description>
        <p v-if="delay">{{ delay }}</p>
        <p v-if="hint" class="vm-observation-hint">{{ $t(activity ? 'vm.obs.activity' : 'vm.obs.hint.' + status) }}</p>
        <p v-if="showEvidence && data.gap">{{ $t('vm.obs.gap') }}</p>
        <div v-if="showEvidence && expanded" id="vm-observation-evidence">
          <p v-if="historical">{{ $t('vm.obs.previous', [$t('vm.obs.state.' + previous)]) }}</p>
          <section v-for="[group, fields] in groups" :key="group">
            <h4>{{ $t('vm.obs.group.' + group) }}</h4>
            <dl class="vm-observation-fields">
              <div v-for="[field, value] in fields" :key="field">
                <dt>{{ $t('vm.obs.field.' + field) }}</dt><dd>{{ value }}</dd>
              </div>
            </dl>
          </section>
          <div v-if="reference" class="vm-observation-incident">
            {{ $t('vm.obs.incident') }} <CopyLabel :label="reference" show-icon />
          </div>
          <p v-if="reference && apis.listAnnotations && apis.addAnnotation">{{ $t('vm.obs.handoff') }}</p>
          <div class="vm-observation-links">
            <a-button v-for="entry in links" :key="entry.tab" size="small" @click="$emit('tab', entry.tab)">
              {{ $t('label.' + entry.label) }}
            </a-button>
            <a v-if="wallUrl" :href="wallUrl" target="_blank" rel="noopener noreferrer">{{ $t('label.wall.portal.vm.url') }}</a>
            <span v-else-if="wallError">{{ $t(wallError) }}</span>
          </div>
        </div>
      </template>
    </a-alert>
  </section>
</template>

<script>
import { postAPI } from '@/api'
import CopyLabel from '@/components/widgets/CopyLabel'
import { detailTabContext, detailTabDenied } from '@/utils/detailTabData'
import { observationGroups, observationKey, observationTone, observationNumber, supportsVmObservation } from '@/utils/vmObservation'
import { vmWallUrl } from '@/utils/vnfVmActions'

export default {
  name: 'VmObservation',
  components: { CopyLabel },
  emits: ['tab'],
  props: {
    resource: { type: Object, required: true },
    readFailed: Boolean
  },
  data: () => ({ expanded: false, wallUrl: '', wallError: '', request: 0 }),
  computed: {
    apis () { return this.$store.getters.apis || {} },
    visible () {
      return this.$route.meta?.name === 'vm' && supportsVmObservation(this.$store.getters) &&
        !!this.resource.id && this.resource.id === this.$route.params?.id
    },
    scope () {
      return detailTabContext(this, ['listVirtualMachines', 'listVirtualMachinesMetrics', 'listConfigurations', 'listEvents', 'listAnnotations', 'addAnnotation', 'listVirtualMachinesUsageHistory'])
    },
    data () { return this.resource.observation || {} },
    status () { return observationKey(this.resource, this.readFailed) },
    tone () { return observationTone(this.status) },
    mode () {
      return this.showEvidence && !this.historical && ['observe', 'manual', 'auto'].includes(this.data.effectivemode)
        ? this.$t('vm.obs.mode.' + this.data.effectivemode) : ''
    },
    activity () {
      return this.status === 'delayed' && !this.data.gap && (this.data.cpu === 'PROGRESS' ||
        this.data.worker === 'PROGRESS' || (this.data.net_state === 'PROGRESS' && this.data.net_rx_packets > 0))
    },
    delay () {
      if (!['delayed', 'suspect', 'detected'].includes(this.status)) return ''
      const seconds = n => observationNumber(n) ? this.$t('vm.obs.seconds', [n.toLocaleString()]) : this.$t('vm.obs.missing')
      return this.$t('vm.obs.delay', [seconds(this.data.qmp_age), seconds(this.data.stopped_age)])
    },
    showEvidence () { return !!this.data.decision && !['pending', 'disabled', 'na', 'unsupported'].includes(this.status) },
    historical () { return ['stale', 'unavailable'].includes(this.status) },
    previous () { return observationKey({ observation: { ...this.data, availability: 'AVAILABLE' } }) },
    hint () { return !['healthy', 'disabled', 'na', 'unsupported'].includes(this.status) },
    observed () {
      const when = this.data.observedat
      return this.showEvidence && when && Number.isFinite(Date.parse(when)) ? this.$toLocaleDate(when) : ''
    },
    reference () {
      const ref = this.data.incidentref
      return typeof ref === 'string' && /^[a-zA-Z0-9._:-]{1,128}$/.test(ref) ? ref : ''
    },
    groups () {
      const sample = this.readFailed ? { ...this.data, availability: 'STALE' } : this.data
      return observationGroups(sample, (...args) => this.$t(...args), value => this.$toLocaleDate(value),
        this.$store.getters.userInfo?.roletype === 'Admin')
    },
    links () {
      return [
        { tab: 'stats', label: 'metrics', api: 'listVirtualMachinesUsageHistory' },
        { tab: 'events', label: 'events', api: 'listEvents' },
        { tab: 'comments', label: 'annotations', api: 'listAnnotations' }
      ].filter(entry => this.apis[entry.api])
    }
  },
  watch: {
    scope: { flush: 'sync', handler () { this.reset() } },
    visible (value) { if (!value) this.reset() },
    showEvidence (value) { if (!value) this.reset() },
    expanded (value) { if (value && !this.wallUrl) this.loadWall() }
  },
  beforeUnmount () { this.request++ },
  methods: {
    reset () { this.request++; this.expanded = false; this.wallUrl = ''; this.wallError = '' },
    async loadWall () {
      if (!this.apis.listConfigurations) {
        this.wallError = 'vm.obs.wall.denied'
        return
      }
      const token = ++this.request
      const scope = this.scope
      this.wallError = ''
      try {
        const json = await postAPI('listConfigurations', { keyword: 'monitoring.wall.portal' }, { preserveOnFailure: true, timeout: 20000 })
        if (token !== this.request || scope !== this.scope) return
        this.wallUrl = vmWallUrl(json?.listconfigurationsresponse?.configuration || [], this.$store.getters.features.host, this.resource.id)
        if (!this.wallUrl) this.wallError = 'vm.obs.wall.missing'
      } catch (error) {
        if (token === this.request && scope === this.scope) this.wallError = detailTabDenied(error) ? 'vm.obs.wall.denied' : 'vm.obs.wall.failed'
      }
    }
  }
}
</script>

<style scoped>
.vm-observation { min-width: 0; margin-bottom: 12px; overflow-wrap: anywhere; }
.vm-observation-title, .vm-observation-links { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 12px; }
.vm-observation-title > span { font-size: 13px; }
.vm-observation p { margin: 4px 0; }
.vm-observation h4 { margin: 12px 0 4px; color: inherit; font-weight: 600; }
.vm-observation-fields {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 190px), 1fr));
  gap: 6px 16px;
  margin: 0;
}
.vm-observation-fields dt, .vm-observation-fields dd { color: inherit; margin: 0; }
.vm-observation-fields dd { font-weight: 500; font-variant-numeric: tabular-nums; }
.vm-observation-incident, .vm-observation-links { margin-top: 12px; }
.vm-observation :deep(.ant-alert .ant-alert-icon) { color: inherit !important; }
.vm-observation-links > a, .vm-observation :deep(.ant-btn-link), .vm-observation-incident :deep(a) {
  color: var(--ui-text-primary) !important;
  background: transparent !important;
  text-decoration: underline;
}
.vm-observation-links :deep(.ant-btn) {
  color: var(--ui-text-primary) !important;
  background: var(--ui-bg-surface);
  border-color: var(--ui-text-muted);
}
.vm-observation-links :deep(.ant-btn:hover) { background: var(--ui-bg-hover); }
.vm-observation :deep(a:focus-visible), .vm-observation :deep(button:focus-visible) { outline: 2px solid var(--ui-focus); outline-offset: 2px; }
</style>
