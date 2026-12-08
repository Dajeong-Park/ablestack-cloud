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
  <MoldDialog :visible="true" :title="$t('label.ftctl.shape.change')" size="md" focus-guard @cancel="$emit('closed')">
    <a-spin :spinning="loading">
      <a-alert type="warning" show-icon :message="$t('message.ftctl.shape.gap')" />
      <a-alert v-if="error || plan.error" type="error" show-icon :message="error || plan.error" />
      <a-alert v-if="plan.phase === 'completed'" type="success" show-icon :message="$t('message.ftctl.shape.complete')" />
      <a-descriptions v-if="plan.operation_id" :column="1" size="small">
        <a-descriptions-item :label="$t('label.ftctl.change.operation')">{{ plan.operation_id }}</a-descriptions-item>
        <a-descriptions-item :label="$t('label.state')">{{ $t('label.ftctl.shape.phase.' + plan.phase) }}</a-descriptions-item>
      </a-descriptions>
      <a-form v-if="!active && info.available" layout="vertical">
        <a-form-item :label="$t('label.computeoffering')">
          <a-select id="ft-shape-offering" v-model:value="desired.offering" :options="offerings" allow-clear show-search option-filter-prop="label" />
        </a-form-item>
        <a-form-item :label="$t('label.ftctl.shape.attach')">
          <a-select id="ft-shape-attach" v-model:value="desired.attach" :options="availableVolumes" allow-clear show-search option-filter-prop="label" />
        </a-form-item>
        <a-form-item :label="$t('label.ftctl.shape.detach')">
          <a-select id="ft-shape-detach" v-model:value="desired.detach" :options="attachedVolumes" allow-clear show-search option-filter-prop="label" />
        </a-form-item>
        <a-checkbox v-model:checked="acknowledged">{{ $t('message.ftctl.shape.acknowledge') }}</a-checkbox>
      </a-form>
    </a-spin>
    <template #footer>
      <a-button @click="$emit('closed')">{{ $t('label.close') }}</a-button>
      <a-button v-if="active || info.available" type="primary" :disabled="!ready" :loading="submitting" @click="submit">
        {{ $t(active ? 'label.ftctl.shape.retry' : 'label.ftctl.shape.change') }}
      </a-button>
    </template>
  </MoldDialog>
</template>

<script>
import { getAPI, postAPI } from '@/api'
import MoldDialog from '@/components/view/MoldDialog'
import { v4 as uuid } from 'uuid'

export default {
  name: 'FtctlShapePlanDialog',
  components: { MoldDialog },
  props: {
    resource: { type: Object, required: true }
  },
  emits: ['closed', 'updated'],
  data () {
    return {
      info: {},
      desired: {},
      offerings: [],
      availableVolumes: [],
      attachedVolumes: [],
      acknowledged: false,
      loading: false,
      submitting: false,
      disposed: false,
      error: '',
      proposedId: null
    }
  },
  computed: {
    plan () { return this.info.plan || {} },
    active () { return Boolean(this.plan.operation_id && this.plan.phase !== 'completed') },
    ready () {
      return !this.loading && !this.submitting &&
        (this.active || (this.info.available && this.acknowledged && Object.values(this.desired).some(Boolean)))
    }
  },
  async mounted () {
    this.loading = true
    try {
      await this.refresh()
      if (!this.active && this.info.available) {
        await this.findResources()
      }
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
    reason (exception) {
      const data = exception?.response?.data
      return Object.values(data || {}).find(item => item?.errortext)?.errortext || exception?.message || this.$t('message.error')
    },
    async refresh () {
      const result = await getAPI('getFtctlChangePlan', { virtualmachineid: this.resource.id, shape: true })
      const data = result.getftctlchangeplanresponse
      if (!this.disposed) this.info = data?.ftctlchangeplan || data || {}
    },
    async findResources () {
      const [offerings, volumes] = await Promise.all([
        getAPI('listServiceOfferings', { virtualmachineid: this.resource.id, page: 1, pagesize: 100 }),
        getAPI('listVolumes', { zoneid: this.resource.zoneid, listall: true, page: 1, pagesize: 100 })
      ])
      if (this.disposed) return
      this.offerings = (offerings.listserviceofferingsresponse?.serviceoffering || [])
        .filter(offering => offering.id !== this.resource.serviceofferingid && offering.cpunumber && offering.memory &&
          !offering.issystem && !Number(offering.gpucount || 0))
        .map(offering => ({ value: offering.id, label: offering.name }))
      const data = (volumes.listvolumesresponse?.volume || []).filter(volume => volume.type === 'DATADISK')
      this.availableVolumes = data.filter(volume => !volume.virtualmachineid && ['Allocated', 'Ready'].includes(volume.state))
        .map(volume => ({ value: volume.id, label: volume.name }))
      this.attachedVolumes = data.filter(volume => volume.virtualmachineid === this.resource.id)
        .map(volume => ({ value: volume.id, label: volume.name }))
    },
    async submit () {
      if (!this.ready) return
      this.submitting = true
      this.error = ''
      const target = this.active
        ? { offering: this.plan.offer_uuid, attach: this.plan.attach_uuid, detach: this.plan.detach_uuid }
        : this.desired
      const operationId = this.active ? this.plan.operation_id : (this.proposedId || uuid())
      this.proposedId = operationId
      try {
        const data = await postAPI('executeFtctlShapePlan', {
          virtualmachineid: this.resource.id,
          operationid: operationId,
          generation: this.active ? this.plan.generation : this.info.generation,
          confirm: true,
          ...(target.offering ? { serviceofferingid: target.offering } : {}),
          ...(target.attach ? { attachvolumeid: target.attach } : {}),
          ...(target.detach ? { detachvolumeid: target.detach } : {})
        })
        const jobId = data.executeftctlshapeplanresponse?.jobid
        if (!jobId) throw new Error(this.$t('message.ftctl.change.job.missing'))
        while (!this.disposed) {
          await this.refresh()
          const result = await getAPI('queryAsyncJobResult', { jobid: jobId })
          const job = result.queryasyncjobresultresponse
          if (Number(job?.jobstatus) === 1) {
            this.proposedId = null
            this.acknowledged = false
            return
          }
          if (Number(job?.jobstatus) === 2) throw new Error(job.jobresult?.errortext || this.$t('message.error'))
          await new Promise(resolve => setTimeout(resolve, 4000))
        }
      } catch (exception) {
        if (!this.disposed) this.error = this.reason(exception)
      } finally {
        if (!this.disposed) {
          await this.refresh().catch(() => {})
          this.submitting = false
          this.$emit('updated')
        }
      }
    }
  }
}
</script>
