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
  <section class="ad-domain-progress" aria-live="polite">
    <a-descriptions :column="1" bordered size="small">
      <a-descriptions-item :label="$t('label.storage.ad.membership.stage')">{{ label(status.membership) }}</a-descriptions-item>
      <a-descriptions-item :label="$t('label.storage.ad.service.stage')">{{ label(status.serviceApply) }}</a-descriptions-item>
      <a-descriptions-item v-if="status.namesApply" :label="$t('label.smb.names.apply.service.names')">{{ status.namesApply === 'VERIFIED' ? '적용·검증 완료' : status.namesApply === 'RUNNING' ? '등록 진행 중' : '이름 단계 확인 필요' }}</a-descriptions-item>
      <a-descriptions-item v-if="status.rollback" :label="$t('label.storage.configuration.rollback')">{{ label(status.rollback) }}</a-descriptions-item>
      <a-descriptions-item v-if="status.operationid" :label="$t('label.storage.configuration.request')"><code>{{ status.operationid }}</code></a-descriptions-item>
    </a-descriptions>
    <a-alert v-if="status.namesFailureCode" type="error" show-icon :message="status.namesFailureCode" :description="$t('label.smb.names.the.domain.join.and.smb')" />
    <a-button v-if="status.namesApply && status.namesApply !== 'VERIFIED' && !busy" @click="$emit('names')">{{ $t('label.smb.names.view.name.operation') }}</a-button>
    <a-alert v-if="status.failureCode || error" type="error" show-icon :message="status.failureCode || error" />
    <a-alert v-else-if="busy" type="info" show-icon :message="$t('message.storage.ad.wait.both.stages')" />
  </section>
</template>
<script>
export default {
  name: 'AdDomainProgressPanel',
  props: { status: { type: Object, default: () => ({}) }, busy: Boolean, error: String },
  emits: ['names'],
  methods: { label (value) { return this.$t('label.storage.ad.stage.' + (value || 'WAITING')) } }
}
</script>
<style scoped>
.ad-domain-progress { margin: 0 0 16px; color: var(--ui-text-primary); }
.ad-domain-progress :deep(.ant-alert) { margin-top: 12px; }
.ad-domain-progress code { color: var(--ui-text-primary); overflow-wrap: anywhere; }
</style>
