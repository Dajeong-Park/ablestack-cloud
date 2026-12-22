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
  <div>
  <template v-if="'manageDrCheckpoints' in $store.getters.apis">
    <a-tooltip v-if="toolbar && !planId" :title="$t('label.dr.cleanup.unresolved.resources')">
      <a-button shape="circle" class="action-button-item" :aria-label="$t('label.dr.cleanup.unresolved.resources')" @click="open">
        <template #icon><FolderOpenOutlined /></template>
      </a-button>
    </a-tooltip>
    <a-tooltip v-else-if="toolbar" :title="$t('label.dr.checkpoint.management')">
      <a-button
        class="cross-dr-checkpoint-action"
        :aria-label="$t('label.dr.checkpoint.management')"
        @click="open">
        <template #icon><FolderOpenOutlined /></template>
        <span class="cross-dr-checkpoint-action__label">{{ $t('label.dr.checkpoint.management') }}</span>
      </a-button>
    </a-tooltip>
    <a-button v-else size="small" @click="open">
      {{ planId ? '체크포인트 관리' : '미정리 자원' }}
    </a-button>
  </template>
  <a-modal v-model:visible="visible" :title="planId ? '체크포인트 보존 및 정리' : '등록 해제 후 미정리 자원'" :width="1100" :footer="null">
    <a-alert type="info" show-icon :message="planId ? '최근 보존 개수나 기간에 포함된 지점, 최신 복구 지점과 사용 중인 지점은 정리에서 제외됩니다.' : '등록 해제한 계획의 원격 상태를 조회하고, 선택한 체크포인트를 정리합니다. 운영 VM과 볼륨은 보존됩니다.'" />
    <a-space v-if="planId" style="margin: 16px 0">
      <span>{{ $t('label.dr.cleanup.recent.checkpoints.to.keep') }}</span><a-input-number v-model:value="keepCount" :min="2" :max="10000" />
      <span>{{ $t('label.dr.cleanup.retention.period.days') }}</span><a-input-number v-model:value="keepDays" :min="0" :max="36500" />
      <a-select v-if="inventorySummary" v-model:value="inventoryView" :aria-label="$t('label.dr.cleanup.checkpoint.list')" @change="changeInventoryView">
        <a-select-option value="active">{{ $t('label.dr.cleanup.active.or.being.cleaned.up') }}</a-select-option>
        <a-select-option value="candidates">{{ $t('label.dr.cleanup.cleanup.candidates') }}</a-select-option>
        <a-select-option value="deleted">{{ $t('label.dr.cleanup.cleaned.up') }}</a-select-option>
      </a-select>
      <a-button :loading="loading" @click="fetch(false)">{{ $t('label.dr.cleanup.preview') }}</a-button>
      <a-button danger :disabled="!selected.length || loading" @click="confirm = true">{{ $t('label.dr.cleanup.clean.up.selected.sets') }}</a-button>
    </a-space>
    <a-card v-if="planId" size="small" style="margin-bottom: 12px">
      <a-space wrap>
        <span>{{ automaticCleanup ? '자동 정리 사용 중' : '자동 정리 중지' }}</span>
        <a-switch v-model:checked="automaticCleanup" :aria-label="$t('label.dr.cleanup.automatic.cleanup')" />
        <span>{{ $t('label.dr.cleanup.run.interval.minutes') }}</span>
        <a-input-number
          v-model:value="automaticIntervalMinutes"
          :disabled="!automaticCleanup"
          :min="1"
          :max="10080"
          :aria-label="$t('label.dr.cleanup.run.interval.minutes')" />
        <span>{{ $t('label.dr.cleanup.maximum.sets.per.run') }}</span>
        <a-input-number
          v-model:value="automaticMaxSets"
          :disabled="!automaticCleanup"
          :min="1"
          :max="10"
          :aria-label="$t('label.dr.cleanup.maximum.sets.per.run')" />
        <a-button
          :loading="loading"
          :disabled="automaticCleanup && (!automaticIntervalMinutes || !automaticMaxSets)"
          @click="fetch(true)">{{ $t('label.dr.cleanup.save.policy') }}</a-button>
        <a-button v-if="retentionPolicy.recommendedMaxSets && !automaticCleanup" @click="useRecommendedBudget">{{ $t('label.dr.cleanup.apply.recommended.budget') }}</a-button>
      </a-space>
      <a-descriptions v-if="inventorySummary" size="small" :column="{ xs: 1, sm: 2 }" style="margin-top: 12px">
        <a-descriptions-item :label="$t('label.dr.cleanup.retention.count.source')">{{ retentionPolicy.keepCountSource === 'SAVED_POLICY' ? '저장된 정리 정책' : '계획의 복제 일정' }}</a-descriptions-item>
        <a-descriptions-item :label="$t('label.dr.cleanup.estimated.cleanup.candidates')">{{ inventorySummary.candidateEstimate }}개</a-descriptions-item>
        <a-descriptions-item :label="$t('label.dr.cleanup.in.progress.cleaned.up')">{{ inventorySummary.deleting }} / {{ inventorySummary.deleted }}개</a-descriptions-item>
        <a-descriptions-item v-if="inventorySummary.oldestCandidateEpoch" :label="$t('label.dr.cleanup.oldest.candidate')">
          {{ formatCheckTime(inventorySummary.oldestCandidateEpoch * 1000) }}
        </a-descriptions-item>
        <a-descriptions-item v-if="inventorySummary.storageAvailableBytes != null" :label="$t('label.dr.cleanup.available.total.filesystem.space')">
          {{ formatBytes(inventorySummary.storageAvailableBytes) }} / {{ formatBytes(inventorySummary.storageCapacityBytes) }}
        </a-descriptions-item>
        <a-descriptions-item v-if="inventorySummary.invalidManifests" :label="$t('label.dr.cleanup.manifests.requiring.review')">{{ inventorySummary.invalidManifests }}개</a-descriptions-item>
        <a-descriptions-item v-if="inventorySummary.legacyOwnership" :label="$t('label.dr.cleanup.legacy.rbd.sets.requiring.ownership')">{{ inventorySummary.legacyOwnership }}개</a-descriptions-item>
      </a-descriptions>
      <a-alert v-if="retentionPolicy.inputCapacityInsufficient" type="warning" show-icon message="설정된 정리 예산이 복제 주기의 최대 산출량 이하입니다." />
      <a-descriptions
        v-if="lastAutomaticCleanup.state"
        size="small"
        :column="{ xs: 1, sm: 2 }"
        style="margin-top: 12px">
        <a-descriptions-item :label="$t('label.dr.cleanup.last.automatic.cleanup')">
          {{ automaticState(lastAutomaticCleanup.state) }} · {{ formatCheckTime(lastAutomaticCleanup.finishedAt || lastAutomaticCleanup.startedAt) }}
        </a-descriptions-item>
        <a-descriptions-item v-if="lastAutomaticCleanup.reason" :label="$t('label.dr.cleanup.reason.for.waiting.or.retrying')">
          {{ lastAutomaticCleanup.reason }}
        </a-descriptions-item>
        <a-descriptions-item v-if="lastAutomaticCleanup.lastFailure" :label="$t('label.dr.cleanup.most.recent.cleanup.failure')">
          {{ lastAutomaticCleanup.lastFailure }}
        </a-descriptions-item>
        <a-descriptions-item v-if="lastAutomaticCleanup.nextAttemptAt && lastAutomaticCleanup.state !== 'COMPLETED'" :label="$t('label.dr.cleanup.next.retry')">
          {{ formatCheckTime(lastAutomaticCleanup.nextAttemptAt) }}
        </a-descriptions-item>
        <a-descriptions-item v-if="lastAutomaticCleanup.receipt" :label="$t('label.dr.cleanup.result')" :span="2">
          <div>정리 {{ automaticDeletedCount }}개 / 선택 {{ lastAutomaticCleanup.receipt.selected.length }}개</div>
          <div v-for="item in lastAutomaticCleanup.receipt.results" :key="item.checkpointRef">
            {{ item.checkpointRef }} · {{ item.state === 'DELETED' ? '정리 완료' : formatProtectionReasons(item.reasons) }}
          </div>
        </a-descriptions-item>
        <a-descriptions-item v-if="automaticProtectionSummary" :label="$t('label.dr.cleanup.retention.reason')" :span="2">
          {{ automaticProtectionSummary }}
        </a-descriptions-item>
      </a-descriptions>
    </a-card>
    <a-alert v-if="error" type="error" show-icon :message="error" style="margin: 12px 0" />
    <a-alert
      v-if="lastManualCleanup.state === 'RETRY'"
      type="warning"
      show-icon
      message="선택 정리 결과를 확인 중입니다."
      :description="lastManualCleanup.lastFailure"
      style="margin: 12px 0" />
    <a-table
v-if="planId"
size="small"
:loading="loading"
:columns="columns"
:dataSource="sets"
rowKey="checkpointRef"
:row-selection="rowSelection"
:pagination="inventoryPagination"
:scroll="{ x: 900 }"
@change="changeInventoryPage">
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'bytes'">{{ formatBytes(record.logicalBytes) }} / {{ record.allocatedBytes == null ? '측정 불가' : formatBytes(record.allocatedBytes) }}</template>
        <template v-else-if="column.key === 'reason'">{{ record.protectedReasons?.length ? formatProtectionReasons(record.protectedReasons) : checkpointInventoryState(record) }}</template>
        <template v-else-if="column.key === 'disks'">
          <div v-for="disk in record.disks" :key="disk.device">
            <div>{{ disk.device }}: {{ disk.locator }}</div>
            <small v-if="disk.copyStats">
              {{ copyMethodLabel(disk.copyStats.method) }} · 복사 및 검증 {{ disk.copyStats.copyAndVerifyMillis }} ms
              <span v-if="disk.copyStats.allocatedBytes != null"> · 생성 시 할당량 {{ formatBytes(disk.copyStats.allocatedBytes) }}</span>
            </small>
          </div>
        </template>
      </template>
    </a-table>
    <a-table v-else size="small" :loading="loading" :columns="recordColumns" :dataSource="records" rowKey="id" :pagination="{ pageSize: 10 }">
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'disks'"><div v-for="disk in record.disks || []" :key="disk.device">{{ disk.device }}: {{ disk.canonicalLocator }}</div><span v-if="!record.disks">{{ $t('label.dr.cleanup.check.storage.location') }}</span></template>
        <template v-else-if="column.key === 'state'">
          <a-tag :color="cleanupState(record.state).color">{{ cleanupState(record.state).text }}</a-tag>
        </template>
        <template v-else-if="column.key === 'actions'">
          <a-button size="small" @click="openResidual(record)">{{ $t('label.dr.cleanup.details.and.retry') }}</a-button>
        </template>
      </template>
    </a-table>
    <p v-if="planId">{{ $t('label.dr.cleanup.allocated.space.may.include.shared') }}</p>
  </a-modal>
  <a-modal v-model:visible="residualVisible" :title="$t('label.dr.cleanup.resources.from.unregistered.plans')" :width="1000" :footer="null">
    <template v-if="residual">
      <a-space wrap style="margin-bottom: 12px">
        <strong>{{ residual.planName }}</strong>
        <a-tag :color="cleanupState(residual.state).color">{{ cleanupState(residual.state).text }}</a-tag>
        <span>{{ residual.planUuid }}</span>
      </a-space>
      <a-alert v-if="residualError" type="error" show-icon :message="residualError" style="margin-bottom: 12px" />
      <a-descriptions size="small" :column="{ xs: 1, sm: 2 }" bordered>
        <a-descriptions-item :label="$t('label.dr.cleanup.last.checked')">{{ formatCheckTime(residual.lastCheckedAt) }}</a-descriptions-item>
        <a-descriptions-item :label="$t('label.dr.cleanup.remote.source.worker')">{{ workerLabel(residual.sourceState) }}</a-descriptions-item>
        <a-descriptions-item :label="$t('label.dr.cleanup.storage.worker')" :span="2">
          <div v-for="worker in residual.workers || []" :key="worker.hostUuid">{{ worker.hostUuid }} · {{ workerLabel(worker.state) }}</div>
          <span v-if="!(residual.workers || []).length">{{ $t('label.dr.cleanup.no.saved.worker.details') }}</span>
        </a-descriptions-item>
        <a-descriptions-item v-if="residual.manual" :label="$t('label.dr.cleanup.record.manual.action')" :span="2">
          <div>{{ residual.manual.reason }}</div>
          <div>운영자 {{ residual.manual.operatorId }} · {{ formatCheckTime(residual.manual.updatedAt) }}</div>
        </a-descriptions-item>
      </a-descriptions>
      <a-space wrap style="margin: 16px 0">
        <a-button :loading="residualLoading" @click="reconcileResidual('inspect')">{{ $t('label.dr.cleanup.refresh.remote.status') }}</a-button>
        <a-button :disabled="residualLoading || !(residual.workers || []).length || residual.canCleanup" @click="confirmResidual('retire')">
          원격 작업 중지
        </a-button>
        <a-button danger :disabled="residualLoading || !residual.canCleanup || !residualSelected.length" @click="confirmResidual('cleanup')">
          선택한 체크포인트 정리
        </a-button>
        <a-button :disabled="residualLoading" @click="confirmResidual('manual')">{{ $t('label.dr.cleanup.record.manual.action') }}</a-button>
      </a-space>
      <a-table
        size="small"
        :columns="residualColumns"
        :loading="residualLoading"
        :dataSource="residual.sets || []"
        rowKey="checkpointRef"
        :row-selection="residualRowSelection"
        :pagination="{ pageSize: 10 }"
        :scroll="{ x: 650 }">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'state'">{{ checkpointLabel(record.state) }}</template>
          <template v-else-if="column.key === 'reasons'">{{ (record.protectedReasons || []).join(', ') || '—' }}</template>
        </template>
      </a-table>
    </template>
  </a-modal>
  <a-modal
    v-model:visible="residualConfirm"
    :title="residualActionTitle"
    :confirmLoading="residualLoading"
    :okButtonProps="{ disabled: !residualReason.trim(), danger: residualAction === 'cleanup' }"
    @ok="reconcileResidual(residualAction)">
    <p v-if="residualAction === 'retire'">{{ $t('label.dr.cleanup.stop.replication.workers.and.exports') }}</p>
    <p v-else-if="residualAction === 'cleanup'">선택한 {{ residualSelected.length }}개 체크포인트의 불변 데이터가 삭제됩니다.</p>
    <p v-else>{{ $t('label.dr.cleanup.record.the.reason.for.manual') }}</p>
    <a-input v-model:value="residualReason" :placeholder="$t('label.dr.cleanup.reason.for.intervention')" :maxlength="1024" />
  </a-modal>
  <a-modal v-model:visible="confirm" :title="$t('label.dr.cleanup.clean.up.selected.checkpoint.sets')" :confirmLoading="loading" :okButtonProps="{ danger: true, disabled: !ack || !reason.trim() }" @ok="remove">
    <p>선택한 {{ selected.length }}개 복구 지점의 불변 데이터만 삭제합니다. 원본 VM과 운영 볼륨은 삭제하지 않습니다.</p>
    <a-alert v-if="error" type="error" show-icon :message="error" style="margin-bottom: 12px" />
    <a-input v-model:value="reason" :placeholder="$t('label.dr.cleanup.reason.for.cleanup')" :maxlength="1024" />
    <a-checkbox v-model:checked="ack" style="margin-top: 16px">{{ $t('label.dr.cleanup.i.have.confirmed.that.the') }}</a-checkbox>
  </a-modal>
  </div>
</template>

<script>
import { getAPI, postAPI } from '@/api'
import { FolderOpenOutlined } from '@ant-design/icons-vue'
export default {
  name: 'DrCheckpointManager',
  components: { FolderOpenOutlined },
  props: {
    planId: { type: String, default: '' },
    toolbar: { type: Boolean, default: false }
  },
  data () {
    return {
      visible: false,
      confirm: false,
      loading: false,
      ack: false,
      reason: '',
      error: '',
      keepCount: 5,
      keepDays: 0,
      automaticCleanup: false,
      automaticIntervalMinutes: 1440,
      automaticMaxSets: 1,
      lastAutomaticCleanup: {},
      lastManualCleanup: {},
      inventoryRequest: 0,
      retentionPolicy: {},
      inventorySummary: null,
      inventoryView: 'active',
      inventoryPage: 1,
      inventoryPageSize: 10,
      sets: [],
      records: [],
      selected: [],
      residual: null,
      residualVisible: false,
      residualConfirm: false,
      residualLoading: false,
      residualAction: '',
      residualReason: '',
      residualError: '',
      residualSelected: []
    }
  },
  computed: {
    residualColumns () {
      return [
        { title: this.$t('label.dr.cleanup.checkpoint'), dataIndex: 'checkpointRef', ellipsis: true },
        { title: this.$t('label.dr.cleanup.state'), key: 'state', width: 125 },
        { title: this.$t('label.dr.cleanup.retention.reason'), key: 'reasons', width: 200 }
      ]
    },
    columns () {
      return [
        { title: this.$t('label.dr.cleanup.checkpoint'), dataIndex: 'sequence' },
        { title: this.$t('label.dr.cleanup.state'), dataIndex: 'state' },
        { title: this.$t('label.dr.cleanup.logical.allocated.size'), key: 'bytes' },
        { title: this.$t('label.dr.cleanup.retention.reason'), key: 'reason' },
        { title: this.$t('label.dr.cleanup.owned.resources'), key: 'disks' }
      ]
    },
    recordColumns () {
      return [
        { title: this.$t('label.dr.cleanup.plan.name'), dataIndex: 'planName' },
        { title: this.$t('label.dr.cleanup.plan.uuid'), dataIndex: 'planUuid' },
        { title: this.$t('label.dr.cleanup.cleanup.state'), key: 'state' },
        { title: this.$t('label.dr.cleanup.retained.resource.location'), key: 'disks' },
        { title: this.$t('label.dr.cleanup.actions'), key: 'actions', width: 155 }
      ]
    },
    inventoryPagination () {
      return this.inventorySummary
        ? { current: this.inventoryPage, pageSize: this.inventoryPageSize, total: this.inventorySummary.total, showSizeChanger: false }
        : { pageSize: 10 }
    },
    automaticDeletedCount () {
      return (this.lastAutomaticCleanup.receipt?.results || []).filter(item => item.state === 'DELETED').length
    },
    automaticProtectionSummary () {
      return Object.entries(this.lastAutomaticCleanup.receipt?.retainedByReason || {})
        .map(([reason, count]) => this.formatProtectionReasons([reason]) + ' ' + count + '개').join(', ')
    },
    residualActionTitle () {
      return {
        retire: '원격 작업 중지',
        cleanup: '선택한 체크포인트 정리',
        manual: '수동 처리 기록'
      }[this.residualAction]
    },
    residualRowSelection () {
      return {
        selectedRowKeys: this.residualSelected,
        onChange: keys => { this.residualSelected = keys },
        getCheckboxProps: item => ({ disabled: !this.residual?.canCleanup || !item.eligible || item.state === 'DELETED' })
      }
    },
    rowSelection () {
      return {
        selectedRowKeys: this.selected,
        onChange: keys => { this.selected = keys },
        getCheckboxProps: record => ({ disabled: record.eligible !== true || record.state === 'DELETED' })
      }
    }
  },
  methods: {
    openResidual (record) {
      this.residual = record
      this.residualSelected = []
      this.residualVisible = true
      this.reconcileResidual('inspect')
    },
    confirmResidual (action) {
      this.residualAction = action
      this.residualReason = ''
      this.residualConfirm = true
    },
    async reconcileResidual (action) {
      if (!this.residual || this.residualLoading) return
      this.residualLoading = true
      this.residualError = ''
      try {
        const params = { recorduuid: this.residual.id, recordaction: action }
        if (action !== 'inspect') params.reason = this.residualReason.trim()
        if (action === 'cleanup') {
          params.selection = JSON.stringify(this.residual.sets.filter(item => this.residualSelected.includes(item.checkpointRef))
            .map(item => ({ checkpointRef: item.checkpointRef, manifestSha256: item.manifestSha256 })))
        }
        const reply = await postAPI('manageDrCheckpoints', params)
        const updated = JSON.parse(reply.managedrcheckpointsresponse.checkpointmanagement.details)
        this.records = this.records.map(item => item.id === updated.id ? updated : item)
        this.residual = updated
        this.residualSelected = []
        this.residualConfirm = false
      } catch (error) {
        this.residualError = error?.response?.data?.managedrcheckpointsresponse?.errortext ||
          error?.response?.data?.errorresponse?.errortext || error.message
      } finally {
        this.residualLoading = false
      }
    },
    cleanupState (state) {
      return {
        PENDING: { text: '미정리', color: 'orange' },
        PARTIAL: { text: '부분 정리', color: 'gold' },
        COMPLETE: { text: '정리 완료', color: 'green' },
        REMOTE_CLEANUP_UNVERIFIED: { text: '확인 불가', color: 'default' }
      }[state] || { text: '확인 불가', color: 'default' }
    },
    workerLabel (state) {
      return { PENDING: '중지 대기', RETIRED: '중지 확인', UNVERIFIED: '확인 불가' }[state] || '—'
    },
    checkpointLabel (state) {
      return { DELETING: '부분 정리', DELETED: '정리 완료' }[state] || '미정리'
    },
    formatCheckTime (value) {
      return value ? new Date(value).toLocaleString() : '—'
    },
    automaticState (state) {
      return { WAITING: '대기 중', RUNNING: '실행 중', RETRY: '재시도 예정', COMPLETED: '정리 실행 완료' }[state] || state
    },
    formatProtectionReasons (reasons) {
      const labels = {
        RETENTION_COUNT: '최근 보존 개수',
        RETENTION_AGE: '보존 기간',
        ACTIVE_REFERENCE: '최신 복구 지점',
        TEST_OVERLAY: '테스트에 사용 중',
        RBD_CLONE: '복제에 사용 중',
        ARTIFACT_UNVERIFIED: '소유권 확인 불가',
        RBD_OWNERSHIP_LEGACY: '구형 RBD 스냅샷의 소유권 증거 없음',
        RECOVERABLE_FLOOR_UNVERIFIED: '최소 보존 세트 확인 대기'
      }
      return (reasons || []).map(reason => labels[reason] || reason).join(', ') || '—'
    },
    checkpointInventoryState (record) {
      if (record.state === 'DELETED') return '정리 완료'
      if (record.state === 'DELETING') return '정리 중'
      return record.eligible ? '정리 가능' : '확인 필요'
    },
    open () {
      this.visible = true
      this.inventoryPage = 1
      this.inventoryView = 'active'
      this.fetch(false, true)
    },
    changeInventoryView () {
      this.inventoryPage = 1
      this.fetch(false)
    },
    changeInventoryPage ({ current }) {
      if (!this.inventorySummary || current === this.inventoryPage) return
      this.inventoryPage = current
      this.fetch(false)
    },
    useRecommendedBudget () {
      this.automaticIntervalMinutes = this.retentionPolicy.recommendedIntervalMinutes
      this.automaticMaxSets = this.retentionPolicy.recommendedMaxSets
    },
    async fetch (savePolicy = false, initial = false) {
      const request = ++this.inventoryRequest
      this.loading = true
      this.error = ''
      this.selected = []
      try {
        const params = this.planId ? {
          planuuid: this.planId,
          ...(initial ? {} : { keepcount: this.keepCount, keepdays: this.keepDays }),
          savepolicy: savePolicy,
          inventoryview: this.inventoryView,
          inventorypage: this.inventoryPage,
          inventorypagesize: this.inventoryPageSize
        } : {}
        if (savePolicy) {
          params.automaticcleanup = this.automaticCleanup
          params.automaticintervalminutes = this.automaticIntervalMinutes || 1440
          params.automaticmaxsets = this.automaticMaxSets || 1
        }
        const response = await (savePolicy ? postAPI : getAPI)('manageDrCheckpoints', params)
        if (request !== this.inventoryRequest) return
        const details = JSON.parse(response.managedrcheckpointsresponse.checkpointmanagement.details)
        if (details.policy) {
          this.keepCount = details.policy.keepCount
          this.keepDays = details.policy.keepDays
          if (initial || savePolicy) {
            this.automaticCleanup = details.policy.automaticCleanup
            this.automaticIntervalMinutes = details.policy.automaticIntervalMinutes
            this.automaticMaxSets = details.policy.automaticMaxSets
          }
        }
        this.lastAutomaticCleanup = details.lastAutomaticCleanup || {}
        this.lastManualCleanup = details.lastManualCleanup || {}
        this.retentionPolicy = details.policy || {}
        this.inventorySummary = details.summary || null
        this.sets = details.sets || []
        this.records = details.records || []
        this.error = details.inventoryError || ''
      } catch (e) {
        if (request === this.inventoryRequest) this.error = e?.response?.data?.managedrcheckpointsresponse?.errortext || e?.response?.data?.errorresponse?.errortext || e.message || String(e)
      } finally {
        if (request === this.inventoryRequest) this.loading = false
      }
    },
    async remove () {
      this.loading = true
      this.error = ''
      try {
        const selection = this.sets.filter(item => this.selected.includes(item.checkpointRef))
          .map(item => ({ checkpointRef: item.checkpointRef, manifestSha256: item.manifestSha256 }))
        await postAPI('manageDrCheckpoints', { planuuid: this.planId, keepcount: this.keepCount, keepdays: this.keepDays, selection: JSON.stringify(selection), reason: this.reason })
        this.confirm = false
        this.ack = false
        this.reason = ''
        await this.fetch()
      } catch (e) { this.error = e?.response?.data?.managedrcheckpointsresponse?.errortext || e?.response?.data?.errorresponse?.errortext || e.message || String(e) } finally { this.loading = false }
    },
    copyMethodLabel (method) {
      return { REFLINK: 'Reflink', SPARSE_COPY: '희소 복사', FLATTEN: '독립 이미지 변환' }[method] || method
    },
    formatBytes (value) {
      const gib = Number(value) / 1073741824
      return gib >= 1 ? gib.toFixed(2) + ' GiB' : (Number(value) / 1048576).toFixed(2) + ' MiB'
    }
  }
}
</script>
