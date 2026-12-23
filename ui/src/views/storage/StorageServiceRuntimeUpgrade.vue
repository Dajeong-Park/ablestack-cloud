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
  <div class="runtime-upgrade">
    <a-space class="runtime-toolbar" wrap>
      <a-button type="primary" :disabled="loading || submitting || !capability.available || running" @click="openPreparation">
        <CloudUploadOutlined />{{ canObserve ? '기존 작업 계속' : '업그레이드 준비' }}
      </a-button>
      <a-button :loading="loading" :disabled="submitting" @click="fetchData"><template #icon><ReloadOutlined /></template>{{ $t('label.refresh') }}</a-button>
      <a-button :disabled="!canRollback" @click="rollbackDialog = true"><RollbackOutlined />{{ $t('label.storage.runtime.restore.previous.runtime') }}</a-button>
    </a-space>
    <a-alert
type="info"
show-icon
message="Storage Service 관리 코드만 갱신합니다."
      :description="$t('label.storage.runtime.the.os.kernel.shared.libraries')" />
    <a-alert v-if="readError" type="error" show-icon :message="readError" />
    <a-alert
v-if="!capability.available && readComplete"
type="warning"
show-icon
      message="현재 VM의 런타임을 조회할 수 없습니다."
:description="capability.details || 'VM 실행 상태와 QGA 연결을 확인한 뒤 업데이트하십시오.'" />
    <a-alert
v-else-if="bundles.length === 0 && readComplete"
type="warning"
show-icon
      :message="$t('message.runtime.catalog.no.published')"
      :description="$t('label.storage.runtime.register.the.approved.signed.bundle')" />
    <a-alert
v-if="canObserve"
type="warning"
show-icon
message="같은 작업의 결과 확인 또는 복구가 필요합니다."
      :description="$t('label.storage.runtime.check.the.current.status.before')" />
    <a-descriptions bordered size="small" :column="1">
      <a-descriptions-item :label="$t('label.storage.runtime.template')">{{ resource.templatename || '-' }}</a-descriptions-item>
      <a-descriptions-item :label="$t('label.storage.runtime.current.runtime')">{{ capability.currentversion || '-' }}</a-descriptions-item>
      <a-descriptions-item :label="$t('label.storage.runtime.previous.runtime')">{{ capability.previousversion || '-' }}</a-descriptions-item>
      <a-descriptions-item :label="$t('label.storage.runtime.support.status')">{{ supportDescription }}</a-descriptions-item>
      <a-descriptions-item :label="$t('label.storage.runtime.executable.verification')">{{ integrity.verified ? '일치' : (integrity.reason || '준비 단계에서 승인 기준 확인 필요') }}</a-descriptions-item>
      <a-descriptions-item :label="$t('label.storage.runtime.abi.configuration.schema')">{{ capability.runtimeabiversion || '-' }} / {{ capability.desiredstateschemaversion || '-' }}</a-descriptions-item>
    </a-descriptions>
    <a-collapse v-if="integrity.files && integrity.files.length">
      <a-collapse-panel key="files" header="실제 적용 파일 · SHA-256">
        <a-table :columns="fileColumns" :data-source="integrity.files" :pagination="false" :scroll="{ x: 800 }" size="small" row-key="path" />
      </a-collapse-panel>
    </a-collapse>
    <a-table :columns="historyColumns" :data-source="upgrades" :pagination="false" :scroll="{ x: 760 }" size="small" row-key="id">
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'state'"><a-tag :color="stateColor(record.state)">{{ record.state }}</a-tag></template>
        <template v-else-if="column.key === 'view'"><a-button size="small" @click="detail = record">{{ $t('label.storage.runtime.details') }}</a-button></template>
      </template>
    </a-table>
    <MoldDialog class="sharedfs-standard-dialog" v-if="dialog" :visible="dialog" :title="$t('label.storage.runtime.storage.service.runtime.upgrade')" size="lg" form-actions @cancel="dialog = false">
      <a-alert type="info" show-icon message="전송·스테이징·서명 검증 후 명시적으로 적용합니다." />
      <router-link to="/runtimebundle">{{ $t('label.runtime.catalog') }}</router-link>
      <a-form layout="vertical">
        <a-form-item required :label="$t('label.runtime.catalog.selection')">
          <a-select v-model:value="selectedBundleId" :disabled="submitting || !!prepared">
            <a-select-option v-for="bundle in bundles" :key="bundle.id" :value="bundle.id" :disabled="!bundle.eligible">
              {{ bundle.version }} · {{ bundle.state }} · {{ bundle.compatibility }} · {{ bundle.eligibilityreason }}
            </a-select-option>
          </a-select>
        </a-form-item>
      </a-form>
      <a-descriptions bordered size="small" :column="1">
        <a-descriptions-item :label="$t('label.storage.runtime.current.version')">{{ capability.currentversion || '-' }}</a-descriptions-item>
        <a-descriptions-item :label="$t('label.storage.runtime.target.version')">{{ selectedBundle && selectedBundle.version }}</a-descriptions-item>
        <a-descriptions-item :label="$t('label.storage.runtime.service.impact')">{{ selectedBundle && selectedBundle.serviceimpact }}</a-descriptions-item>
        <a-descriptions-item :label="$t('label.storage.runtime.signing.key.id')">{{ selectedBundle && selectedBundle.signingkeyid }}</a-descriptions-item>
      </a-descriptions>
      <a-alert
v-if="latestUpgrade"
:type="latestUpgrade.state === 'FAILED' ? 'error' : 'info'"
show-icon
        :message="latestUpgrade.phase"
:description="latestUpgrade.errormessage || latestUpgrade.transactionid" />
      <a-descriptions v-if="prepared" bordered size="small" :column="1">
        <a-descriptions-item v-for="(value, key) in preflightDetails" :key="key" :label="key">{{ value }}</a-descriptions-item>
      </a-descriptions>
      <a-table v-if="preparedFiles.length" :columns="fileColumns" :data-source="preparedFiles" :pagination="false" :scroll="{ x: 800 }" size="small" row-key="path" />
      <a-checkbox v-if="prepared" v-model:checked="acknowledged">{{ $t('label.storage.runtime.i.have.checked.the.version') }}</a-checkbox>
      <MoldDialogActions :busy="submitting">
        <a-button @click="dialog = false">{{ $t('label.storage.runtime.cancel') }}</a-button>
        <a-button :loading="loading" :disabled="submitting || loading" @click="fetchData"><template #icon><ReloadOutlined /></template>{{ $t('label.refresh') }}</a-button>
        <a-button v-if="prepared" type="primary" :disabled="!acknowledged" :loading="submitting" @click="runUpgrade">{{ $t('label.storage.runtime.apply') }}</a-button>
        <a-button v-else type="primary" :disabled="!canPreflight" :loading="submitting" @click="runPreflight">{{ $t('label.storage.runtime.download.and.verify') }}</a-button>
      </MoldDialogActions>
    </MoldDialog>
    <MoldDialog class="sharedfs-standard-dialog" v-if="rollbackDialog" :visible="true" :title="$t('label.storage.runtime.restore.previous.runtime')" size="md" form-actions @cancel="rollbackDialog = false">
      <a-alert
type="warning"
show-icon
message="검증된 이전 코드로 복구합니다."
        :description="$t('label.storage.runtime.current.shares.and.data.are')" />
      <p>{{ capability.currentversion }} → {{ capability.previousversion }}</p>
      <MoldDialogActions :busy="submitting">
        <a-button @click="rollbackDialog = false">{{ $t('label.storage.runtime.cancel') }}</a-button>
        <a-button type="primary" :disabled="!canRollback" :loading="submitting" @click="runRollback">{{ $t('label.storage.runtime.restore') }}</a-button>
      </MoldDialogActions>
    </MoldDialog>
    <MoldDialog class="sharedfs-standard-dialog" v-if="detail" :visible="true" :title="$t('label.storage.runtime.runtime.operation.details')" size="lg" @cancel="detail = null">
      <a-descriptions bordered size="small" :column="1">
        <a-descriptions-item v-for="key in ['transactionid','bundleversion','state','phase','errorcode','errormessage']" :key="key" :label="key">{{ detail[key] || '-' }}</a-descriptions-item>
      </a-descriptions>
      <pre>{{ detail.preflightjson }}</pre><pre>{{ detail.verificationjson }}</pre><pre>{{ detail.rollbackresultjson }}</pre>
    </MoldDialog>
  </div>
</template>
<script>
import { getAPI, postAPI } from '@/api'
import { creationRequestId } from '@/utils/sharedFsBacking'
import { CloudUploadOutlined, ReloadOutlined, RollbackOutlined } from '@ant-design/icons-vue'
import MoldDialog from '@/components/view/MoldDialog'
import MoldDialogActions from '@/components/view/MoldDialogActions'

export default {
  name: 'StorageServiceRuntimeUpgrade',
  components: { MoldDialog, MoldDialogActions, CloudUploadOutlined, ReloadOutlined, RollbackOutlined },
  props: { resource: { type: Object, required: true } },
  data () {
    return {
      loading: false,
      readComplete: false,
      submitting: false,
      capability: {},
      bundles: [],
      upgrades: [],
      selectedBundleId: undefined,
      dialog: false,
      rollbackDialog: false,
      detail: null,
      acknowledged: false,
      requestid: null,
      epoch: 0,
      readError: ''
    }
  },
  computed: {
    preparedFiles () { return this.parse(this.prepared?.preflightjson).verifiedFiles || [] },
    latestUpgrade () { return this.upgrades[0] || null },
    prepared () { return this.latestUpgrade?.state === 'PREFLIGHT_READY' ? this.latestUpgrade : null },
    selectedBundle () { return this.bundles.find(x => x.id === this.selectedBundleId) },
    integrity () { return this.parse(this.capability.integrityjson) },
    preflightDetails () {
      const result = this.parse(this.prepared?.preflightjson)
      return {
        서명·해시·경로·소유자·권한·호환성: result.phase === 'PREFLIGHT_OK' ? '검증 완료' : '확인 필요',
        '원복 버전': result.previousVersion || '-',
        '필요 공간(bytes)': result.requiredBytes || '-',
        '가용 공간(bytes)': result.availableBytes || '-'
      }
    },
    running () { return this.latestUpgrade?.state === 'RUNNING' && !this.canObserve },
    canObserve () { return this.latestUpgrade?.state === 'OBSERVATION_PENDING' || (this.latestUpgrade?.state === 'RUNNING' && ['ACTIVATING', 'VERIFYING', 'ROLLING_BACK'].includes(this.latestUpgrade.phase)) },
    canPreflight () { return !this.loading && !this.submitting && !!this.selectedBundleId && this.selectedBundle?.eligible === true && this.selectedBundle?.version !== this.capability.currentversion && !this.prepared && !this.running && !this.canObserve },
    canRollback () { return !this.loading && !this.submitting && ['COMPLETE', 'OBSERVATION_PENDING'].includes(this.latestUpgrade?.state) && !!this.capability.previousversion },
    supportDescription () {
      if (!this.capability.available) return '조회 불가'
      if ((this.capability.hosttransportversion || 1) < 2) return '안전한 전송을 위해 호스트 모듈 갱신 필요'
      return this.integrity.verified ? '검증 지원' : '준비 단계에서 승인된 기준 코드 대조 필요'
    },
    historyColumns () {
      return [
        { title: this.$t('label.storage.runtime.start.time'), dataIndex: 'started', width: 180 },
        { title: this.$t('label.storage.runtime.target.version'), dataIndex: 'bundleversion', width: 180 },
        { title: this.$t('label.storage.runtime.phase'), dataIndex: 'phase', width: 160 },
        { title: this.$t('label.storage.runtime.state'), key: 'state', width: 160 }, { title: this.$t('label.storage.runtime.actions'), key: 'view', width: 70 }
      ]
    },
    fileColumns () {
      return [{ title: this.$t('label.storage.runtime.file'), dataIndex: 'path', width: 310 }, { title: this.$t('label.storage.runtime.actual.sha.256'), dataIndex: 'sha256', width: 490 }]
    }
  },
  watch: {
    'resource.id' () {
      this.epoch++; this.readComplete = false; this.loading = false; this.submitting = false
      this.capability = {}; this.upgrades = []; this.bundles = []
      this.dialog = false; this.rollbackDialog = false; this.requestid = null
      this.selectedBundleId = undefined; this.fetchData()
    }
  },
  created () { this.fetchData() },
  beforeUnmount () { this.epoch++ },
  methods: {
    parse (value) { try { return JSON.parse(value || '{}') } catch (_) { return {} } },
    async fetchData () {
      if (this.loading) return
      const epoch = this.epoch
      this.loading = true
      this.readError = ''
      try {
        const responses = await Promise.all([
          getAPI('getStorageServiceRuntimeUpgradeCapabilities', { sharedfilesystemid: this.resource.id }),
          getAPI('listStorageServiceRuntimeBundles', { purpose: 'apply', sharedfilesystemid: this.resource.id, page: 1, pagesize: 100 }),
          getAPI('listStorageServiceRuntimeUpgrades', { sharedfilesystemid: this.resource.id, listall: true })
        ])
        if (this.epoch !== epoch) return
        this.capability = responses[0].getstorageserviceruntimeupgradecapabilitiesresponse?.storageserviceruntimecapability || {}
        this.bundles = responses[1].liststorageserviceruntimebundlesresponse?.storageserviceruntimebundle || []
        this.upgrades = (responses[2].liststorageserviceruntimeupgradesresponse?.storageserviceruntimeupgrade || [])
          .sort((a, b) => String(b.started || '').localeCompare(String(a.started || '')))
        if (['COMPLETE', 'ROLLED_BACK', 'FAILED'].includes(this.latestUpgrade?.state)) this.requestid = null
        if (['COMPLETE', 'ROLLED_BACK'].includes(this.latestUpgrade?.state)) { this.dialog = false; this.rollbackDialog = false }
        if (this.prepared) this.selectedBundleId = this.prepared.bundleid
        else if (!this.selectedBundleId && this.bundles.length) this.selectedBundleId = this.bundles.find(x => x.eligible)?.id
      } catch (error) {
        if (this.epoch === epoch) { this.readError = '런타임 조회에 실패했습니다. 업데이트로 다시 확인하십시오.'; this.$notifyError(error) }
      } finally { if (this.epoch === epoch) { this.loading = false; this.readComplete = true } }
    },
    openPreparation () {
      if (this.canObserve) { this.runUpgrade(); return }
      this.acknowledged = false; this.dialog = true
    },
    runPreflight () {
      if (!this.canPreflight) return
      if (!this.requestid) this.requestid = 'runtime-' + creationRequestId()
      this.startAsync('preflightStorageServiceRuntimeUpgrade', {
        sharedfilesystemid: this.resource.id, bundleid: this.selectedBundleId, requestid: this.requestid
      })
    },
    runUpgrade () {
      if ((!this.prepared || !this.acknowledged) && !this.canObserve) return
      this.startAsync('upgradeStorageServiceRuntime', { upgradeid: this.latestUpgrade.id })
    },
    runRollback () {
      if (this.canRollback) this.startAsync('rollbackStorageServiceRuntimeUpgrade', { upgradeid: this.latestUpgrade.id })
    },
    async startAsync (api, params) {
      if (this.submitting) return
      this.submitting = true
      const epoch = this.epoch
      const finish = () => {
        if (this.epoch !== epoch) return
        this.submitting = false
        this.acknowledged = false
        this.fetchData()
      }
      try {
        const wire = await postAPI(api, params, { preserveOnFailure: true })
        if (this.epoch !== epoch) return
        const root = wire[api.toLowerCase() + 'response'] || {}
        if (!root.jobid) { finish(); return }
        this.$pollJob({
          jobId: root.jobid,
          title: this.$t('label.storage.runtime.storage.service.runtime'),
          description: this.resource.name,
          showLoading: false,
          resourceId: this.resource.id,
          successMethod: finish,
          errorMethod: finish,
          catchMethod: finish
        })
      } catch (error) {
        if (this.epoch === epoch) { this.$notifyError(error); finish() }
      }
    },
    stateColor (state) {
      if (state === 'COMPLETE') return 'green'
      if (['FAILED', 'MANUAL_RECOVERY'].includes(state)) return 'red'
      if (['OBSERVATION_PENDING', 'ROLLED_BACK'].includes(state)) return 'orange'
      return 'blue'
    }
  }
}
</script>
<style scoped>
.runtime-upgrade { display: flex; flex-direction: column; gap: 16px; min-width: 0; color: var(--ui-text); }
.runtime-toolbar { justify-content: flex-start; margin-bottom: 0; }
.runtime-upgrade :deep(.ant-descriptions-item-content) { overflow-wrap: anywhere; }
.runtime-upgrade pre { white-space: pre-wrap; overflow-wrap: anywhere; background: var(--ui-bg); border: 1px solid var(--ui-border); padding: 16px; color: var(--ui-text); }
</style>
