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
  <div class="cross-dr-protection-info">
    <div v-if="hasDrValue(generated) || hasDrValue(projectionState)" class="cross-dr-tab-toolbar">
      <span v-if="hasDrValue(generated)" class="cross-dr-protection-info__cache">
        {{ $t('label.dr.protection.view.generated') }}: {{ generated }}
      </span>
      <dr-status-pill v-if="hasDrValue(projectionState)" :status="projectionState" />
    </div>

    <a-alert
      v-if="initialSyncPending"
      type="info"
      show-icon
      :message="$t('message.dr.initial.sync.pending')"
      :description="$t('message.dr.initial.sync.pending.detail')" />

    <a-alert
      v-if="sourceSnapshotWarning"
      class="cross-dr-source-snapshot-warning"
      type="warning"
      show-icon
      :message="$t(sourceSnapshotWarning.title)">
      <template #description>
        <p>{{ $t(sourceSnapshotWarning.reason) }}</p>
        <p v-if="sourceSnapshotWarning.retryable">{{ $t('message.dr.vmware.snapshot.cleanup.retry') }}</p>
        <code v-if="sourceSnapshotWarning.code">{{ sourceSnapshotWarning.code }}</code>
      </template>
    </a-alert>

    <a-alert
      v-if="displayLastError"
      type="warning"
      show-icon
      :message="$t('message.dr.protection.view.stale')"
      :description="displayLastError" />

    <a-alert
      v-if="plan.projectionintegritystate === 'INCONSISTENT'"
      type="error"
      show-icon
      :message="$t('message.dr.projection.integrity.failed')"
      :description="$t('message.dr.projection.integrity.failed.detail', {
        code: valueOrUnreported(plan.projectionintegritycode),
        sequence: valueOrUnreported(plan.projectionintegritysequence)
      })" />

    <a-alert
      v-if="cycleDataCopied && !cycleTargetDurable"
      type="warning"
      show-icon
      :message="$t('message.dr.cycle.uncommitted')" />

    <a-alert
      v-if="nbdRecoveryRequired"
      type="error"
      show-icon
      :message="$t('message.dr.nbd.recovery.required')"
      :description="nbdRecoveryMessage" />

    <a-alert
      v-if="runtimeReconciling"
      class="cross-dr-terminal-alert"
      type="info"
      show-icon
      :message="$t('message.dr.runtime.reconciliation')"
      :description="$t('message.dr.runtime.reconciliation.detail')" />

    <section class="cross-dr-protection-info__section">
      <dr-plan-overview
        :plan="protectionPlan"
        :sourceSite="sourceSite"
        :targetSite="targetSite"
        :currentRun="currentRun"
        :runtime="currentProtectionRuntime"
        :latestCheckpoint="latestCompletedCheckpoint"
        :checkpointStatusKnown="checkpointStatusKnown"
        :showDetails="false"
        :showProtectionSummary="true" />
    </section>

    <section v-if="protectionPlan.computespecifications" class="cross-dr-protection-info__section">
      <h3>{{ $t('label.dr.compute.specifications') }}</h3>
      <dr-compute-specifications :specifications="protectionPlan.computespecifications" />
    </section>

    <section v-if="hasTestCheckpointEvidence" class="cross-dr-protection-info__section">
      <h3>{{ $t('label.dr.test.checkpoint.validation') }}</h3>
      <a-descriptions size="small" :column="2" bordered>
        <a-descriptions-item v-if="hasDrValue(currentProtectionRuntime.testcheckpointsequence)" :label="$t('label.dr.test.checkpoint.sequence')">
          {{ currentProtectionRuntime.testcheckpointsequence }}
        </a-descriptions-item>
        <a-descriptions-item v-if="hasDrValue(currentProtectionRuntime.checkpointleasestate)" :label="$t('label.dr.test.checkpoint.lease')">
          <dr-status-pill :status="currentProtectionRuntime.checkpointleasestate" />
        </a-descriptions-item>
        <a-descriptions-item v-if="hasDrValue(currentProtectionRuntime.testcheckpointsealstate)" :label="$t('label.dr.test.checkpoint.seal')">
          <dr-status-pill :status="currentProtectionRuntime.testcheckpointsealstate" />
        </a-descriptions-item>
        <a-descriptions-item v-if="hasDrValue(currentProtectionRuntime.testcheckpointintegritystate)" :label="$t('label.dr.test.checkpoint.integrity')">
          <dr-status-pill :status="currentProtectionRuntime.testcheckpointintegritystate" />
        </a-descriptions-item>
      </a-descriptions>
    </section>

    <section v-if="hasCutoverState" class="cross-dr-protection-info__section">
      <h3>{{ $t('label.dr.cutover.authority') }}</h3>
      <a-descriptions size="small" :column="2" bordered>
        <a-descriptions-item v-if="operatingSide" :label="$t('label.dr.operating.side')">
          <dr-status-pill :status="operatingSide" />
        </a-descriptions-item>
        <a-descriptions-item v-if="hasDrValue(protectionPlan.protectionphase)" :label="$t('label.dr.protection.phase')">
          <dr-status-pill :status="protectionPlan.protectionphase" />
        </a-descriptions-item>
        <a-descriptions-item v-if="hasDrValue(protectionPlan.cloudpromotionstate)" :label="$t('label.dr.cloud.promotion.state')">
          <dr-status-pill :status="protectionPlan.cloudpromotionstate" />
        </a-descriptions-item>
        <a-descriptions-item v-if="hasDrValue(protectionPlan.engineackstate)" :label="$t('label.dr.engine.ack.state')">
          <dr-status-pill :status="protectionPlan.engineackstate" />
        </a-descriptions-item>
        <a-descriptions-item v-if="hasDrValue(protectionPlan.cutovercommitstate)" :label="$t('label.dr.cutover.commit.state')">
          <dr-status-pill :status="protectionPlan.cutovercommitstate" />
        </a-descriptions-item>
        <a-descriptions-item v-if="hasDrValue(protectionPlan.cutoverbootvalidationstate)" :label="$t('label.dr.boot.validation.state')">
          <dr-status-pill :status="protectionPlan.cutoverbootvalidationstate" />
        </a-descriptions-item>
        <a-descriptions-item v-if="hasDrValue(protectionPlan.cutovercompletedat)" :label="$t('label.dr.cutover.completed.at')">
          {{ protectionPlan.cutovercompletedat }}
        </a-descriptions-item>
      </a-descriptions>
    </section>

    <section v-if="failbackSession && failbackSession.state" class="cross-dr-protection-info__section">
      <h3>{{ $t('label.dr.failback.lifecycle') }}</h3>
      <a-alert
        v-if="terminalPublicationPending"
        class="cross-dr-terminal-alert"
        type="info"
        show-icon
        :message="$t('message.dr.terminal.publication.pending')"
        :description="$t('message.dr.terminal.publication.pending.detail')" />
      <a-alert
        v-if="canonicalFailbackFailure"
        class="cross-dr-terminal-alert"
        type="error"
        show-icon
        :message="canonicalFailbackFailure.code"
        :description="canonicalFailbackFailure.message" />
      <div v-if="hasFailbackFailureMetadata" class="cross-dr-failback-group">
        <h4>{{ $t('label.dr.failback.group.diagnostics') }}</h4>
        <a-descriptions size="small" :column="2" bordered>
          <a-descriptions-item v-if="hasDrValue(failbackSession.failurephase) && hasFailbackFailureMetadata" :label="$t('label.dr.failback.failure.phase')">
            {{ failbackSession.failurephase }}
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(failbackSession.failedcomponent) && hasFailbackFailureMetadata" :label="$t('label.dr.failback.failed.component')">
            {{ failbackSession.failedcomponent }}
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(failbackSession.driverexitcode) && hasFailbackFailureMetadata" :label="$t('label.dr.failback.driver.exit.code')">
            {{ failbackSession.driverexitcode }}
          </a-descriptions-item>
        </a-descriptions>
      </div>
      <div class="cross-dr-failback-group">
        <h4>{{ $t('label.dr.failback.group.baseline') }}</h4>
        <a-descriptions size="small" :column="2" bordered>
          <a-descriptions-item v-if="hasDrValue(failbackSession.state)" :label="$t('label.dr.failback.phase')">
            <dr-status-pill :status="failbackSession.state" />
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(failbackSession.acceptancestate)" :label="$t('label.dr.failback.acceptance.state')">
            <dr-status-pill :status="failbackSession.acceptancestate" />
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(failbackSession.workerpidalive)" :label="$t('label.dr.failback.worker.alive')">
            {{ failbackSession.workerpidalive ? $t('label.yes') : $t('label.no') }}
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(failbackSession.baselinefilestate)" :label="$t('label.dr.failback.baseline.file.state')">
            <dr-status-pill :status="failbackSession.baselinefilestate" />
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(failbackSession.checkpointsequence)" :label="$t('label.dr.failback.checkpoint')">
            {{ failbackSession.checkpointsequence }}
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(failbackSession.replicationdirection)" :label="$t('label.dr.replication.direction')">
            {{ failbackSession.replicationdirection }}
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(failbackSession.providerpair)" :label="$t('label.dr.provider.pair')">
            {{ failbackSession.providerpair }}
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(failbackSession.baselinegeneration)" :label="$t('label.dr.baseline.generation')">
            {{ failbackSession.baselinegeneration }}
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(failbackSession.baselinestate)" :label="$t('label.dr.baseline.state')">
            <dr-status-pill :status="failbackSession.baselinestate" />
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(failbackSession.trackerstate)" :label="$t('label.dr.tracker.state')">
            <dr-status-pill :status="failbackSession.trackerstate" />
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(failbackSession.writerstate)" :label="$t('label.dr.writer.state')">
            <dr-status-pill :status="failbackSession.writerstate" />
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(failbackSession.targetwritten) && hasDrValue(failbackSession.writeverified)" :label="$t('label.dr.target.write.verified')">
            {{ failbackSession.targetwritten === true && failbackSession.writeverified === true ? $t('label.yes') : $t('label.no') }}
          </a-descriptions-item>
        </a-descriptions>
      </div>
      <div v-if="hasFailbackBootEvidence" class="cross-dr-failback-group">
        <h4>{{ $t('label.dr.failback.group.boot') }}</h4>
        <a-descriptions size="small" :column="2" bordered>
          <a-descriptions-item v-if="hasDrValue(failbackSession.guestcompatibilitystate)" :label="$t('label.dr.guest.compatibility.state')">
            <dr-status-pill :status="failbackSession.guestcompatibilitystate" />
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(failbackSession.targetpowerstate)" :label="$t('label.dr.failback.target.power')">
            <dr-status-pill :status="failbackSession.targetpowerstate" />
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(failbackSession.sourcepowerstate)" :label="$t('label.dr.failback.source.power')">
            <dr-status-pill :status="failbackSession.sourcepowerstate" />
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(failbackSession.bootvalidationstate)" :label="$t('label.dr.boot.validation.state')">
            <dr-status-pill :status="failbackSession.bootvalidationstate" />
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(failbackSession.engineackstate)" :label="$t('label.dr.engine.ack.state')">
            <dr-status-pill :status="failbackSession.engineackstate" />
          </a-descriptions-item>
        </a-descriptions>
      </div>
      <div v-if="hasFailbackCommitEvidence" class="cross-dr-failback-group">
        <h4>{{ $t('label.dr.failback.group.commit') }}</h4>
        <a-descriptions size="small" :column="2" bordered>
          <a-descriptions-item v-if="hasDrValue(failbackSession.postfailbackcheckpointsequence)" :label="$t('label.dr.failback.post.checkpoint')">
            {{ failbackSession.postfailbackcheckpointsequence }}
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(failbackProtectionResumeState)" :label="$t('label.dr.failback.protection.resume.state')">
            <dr-status-pill :status="failbackProtectionResumeState" />
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(failbackSession.requiredpostfailbackcheckpointsequence)" :label="$t('label.dr.failback.required.post.checkpoint')">
            {{ failbackSession.requiredpostfailbackcheckpointsequence }}
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(failbackSession.protectionresumeverifiedat)" :label="$t('label.dr.failback.protection.resume.verified.at')">
            {{ failbackSession.protectionresumeverifiedat }}
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(failbackSession.commitoutcome)" :label="$t('label.dr.failback.commit.outcome')">
            <dr-status-pill :status="failbackSession.commitoutcome" />
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(generationPair(failbackSession.schedulergeneration, failbackSession.schedulerackgeneration))" :label="$t('label.dr.failback.scheduler.generation')">
            {{ generationPair(failbackSession.schedulergeneration, failbackSession.schedulerackgeneration) }}
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(failbackSession.schedulerstate)" :label="$t('label.dr.failback.scheduler.state')">
            <dr-status-pill :status="failbackSession.schedulerstate" />
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(failbackSession.rollbackstate)" :label="$t('label.dr.failback.rollback.state')">
            <dr-status-pill :status="failbackSession.rollbackstate" />
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(failbackSession.commitverifiedat)" :label="$t('label.dr.failback.commit.verified.at')">
            {{ failbackSession.commitverifiedat }}
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(failbackSession.completedat)" :label="$t('label.completed')">
            {{ failbackSession.completedat }}
          </a-descriptions-item>
        </a-descriptions>
      </div>
    </section>

    <div class="cross-dr-protection-pair">
      <section class="cross-dr-protection-info__section">
        <h3>{{ $t('label.dr.replication.activity') }}</h3>
        <a-descriptions size="small" :column="2" bordered>
          <a-descriptions-item v-if="hasDrValue(replicationActivityState)" :label="$t('label.state')">
            <dr-status-pill :status="replicationActivityState" />
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(activeCycleLabel)" :label="$t('label.dr.current.cycle')">
            {{ activeCycleLabel }}
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(displaySyncCycle.requestedmode)" :label="$t('label.dr.requested.mode')">
            {{ displaySyncCycle.requestedmode }}
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(displaySyncCycle.effectivemode)" :label="$t('label.dr.effective.mode')">
            {{ displaySyncCycle.effectivemode }}
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(formatBytes(displaySyncCycle.changedbytes))" :label="$t('label.dr.changed.bytes')">
            {{ formatBytes(displaySyncCycle.changedbytes) }}
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(displayWorkerLiveness)" :label="$t('label.dr.worker.liveness')">
            <dr-status-pill :status="displayWorkerLiveness" />
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(formatBytes(displayTransferPayloadBytes))" :label="$t('label.dr.transfer.payload.bytes')">
            {{ formatBytes(displayTransferPayloadBytes) }}
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(latestCompletedCycleSequence)" :label="$t('label.dr.latest.completed.cycle')">
            {{ latestCompletedCycleSequence }}
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(protectionPlan.freshnessstate)" :label="$t('label.dr.freshness.state')">
            <dr-status-pill :status="protectionPlan.freshnessstate" />
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(protectionPlan.lasttargetdurableat)" :label="$t('label.dr.last.target.durable')">
            {{ protectionPlan.lasttargetdurableat }}
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(protectionPlan.schedulernextrunat)" :label="$t('label.dr.scheduler.next.run.at')">
            {{ protectionPlan.schedulernextrunat }}
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(formatSeconds(protectionPlan.schedulerexecutionbudgetseconds))" :label="$t('label.dr.scheduler.execution.budget')">
            {{ formatSeconds(protectionPlan.schedulerexecutionbudgetseconds) }}
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(formatSeconds(protectionPlan.schedulercyclewalldurationseconds))" :label="$t('label.dr.scheduler.cycle.wall.duration')">
            {{ formatSeconds(protectionPlan.schedulercyclewalldurationseconds) }}
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(currentNbdTeardownState)" :label="$t('label.dr.nbd.teardown.state')">
            <dr-status-pill :status="currentNbdTeardownState" />
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(currentProtectionRuntime.nbdquarantineddevicecount)" :label="$t('label.dr.nbd.quarantined.devices')">
            {{ currentProtectionRuntime.nbdquarantineddevicecount }}
          </a-descriptions-item>
        </a-descriptions>
      </section>
      <section class="cross-dr-protection-info__section">
        <h3>{{ $t('label.dr.latest.durable.checkpoint') }}</h3>
        <a-descriptions v-if="latestCompletedCheckpoint && latestCompletedCheckpoint.id" size="small" :column="2" bordered>
          <a-descriptions-item v-if="hasDrValue(latestCompletedCheckpoint.checkpointsequence)" :label="$t('label.dr.engine.checkpoint.sequence')">
            {{ latestCompletedCheckpoint.checkpointsequence }}
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(latestCompletedCheckpoint.state)" :label="$t('label.state')">
            <dr-status-pill :status="latestCompletedCheckpoint.state" />
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(latestCompletedCheckpoint.sourcecreated)" :label="$t('label.dr.last.source.checkpoint')">
            {{ latestCompletedCheckpoint.sourcecreated }}
          </a-descriptions-item>
          <a-descriptions-item v-if="hasDrValue(latestCompletedCheckpoint.targetreadyat)" :label="$t('label.dr.last.target.durable')">
            {{ latestCompletedCheckpoint.targetreadyat }}
          </a-descriptions-item>
        </a-descriptions>
        <a-empty v-else :description="$t(checkpointStatusKnown ? 'message.dr.no.completed.checkpoint' : 'label.dr.value.unreported')" />
      </section>
    </div>

    <section v-if="plan.sourcesiteid || plan.targetsiteid" class="cross-dr-protection-info__section">
      <h3>{{ $t('label.dr.protection.topology') }}</h3>
      <dr-topology :plan="plan" :sourceSite="sourceSite" :targetSite="targetSite" />
    </section>

    <section class="cross-dr-protection-info__section">
      <h3>{{ $t('label.dr.replica') }}</h3>
      <a-table
        size="small"
        :columns="columns"
        :dataSource="replicas"
        :rowKey="record => record.uuid || record.id"
        :scroll="{ x: 520 }"
        :pagination="false">
        <template #bodyCell="{ column, record, text }">
          <template v-if="column.key === 'state' || column.key === 'powerstate'">
            <dr-status-pill v-if="hasDrValue(text)" :status="text" />
            <span v-else>{{ $t('label.dr.value.unreported') }}</span>
          </template>
          <template v-else-if="column.key === 'targetvmname'">
            {{ valueOrUnreported(text || record.targetexternalref) }}
          </template>
          <template v-else>{{ valueOrUnreported(text) }}</template>
        </template>
      </a-table>
    </section>

    <details v-if="hasControlEvidence" class="cross-dr-diagnostic">
      <summary>{{ $t('label.dr.control.coordination') }}</summary>
      <a-descriptions size="small" :column="2" bordered>
        <a-descriptions-item v-if="hasDrValue(protectionPlan.runtimecontrolprotocolversion)" :label="$t('label.dr.control.protocol')">
          {{ protectionPlan.runtimecontrolprotocolversion }}
        </a-descriptions-item>
        <a-descriptions-item v-if="hasDrValue(protectionPlan.runtimecontrolprotocolversion) && hasDrValue(protectionPlan.runtimecontrolgeneration) && hasDrValue(protectionPlan.runtimecontrolackgeneration)" :label="$t('label.dr.control.readiness')">
          <dr-status-pill :status="runtimeControlReady ? 'READY' : 'NOT_READY'" />
        </a-descriptions-item>
        <a-descriptions-item v-if="hasDrValue(protectionPlan.runtimecontrolstate)" :label="$t('label.dr.control.state')">
          <dr-status-pill :status="protectionPlan.runtimecontrolstate" />
        </a-descriptions-item>
        <a-descriptions-item v-if="hasDrValue(protectionPlan.runtimecyclestate || protectionPlan.currentcyclestate)" :label="$t('label.dr.replication.cycle.state')">
          <dr-status-pill :status="protectionPlan.runtimecyclestate || protectionPlan.currentcyclestate" />
        </a-descriptions-item>
        <a-descriptions-item v-if="hasDrValue(generationPair(protectionPlan.runtimecontrolgeneration, protectionPlan.runtimecontrolackgeneration))" :label="$t('label.dr.control.generation')">
          {{ generationPair(protectionPlan.runtimecontrolgeneration, protectionPlan.runtimecontrolackgeneration) }}
        </a-descriptions-item>
        <a-descriptions-item v-if="hasDrValue(protectionPlan.runtimetransitionstate)" :label="$t('label.dr.transition.state')">
          <dr-status-pill :status="protectionPlan.runtimetransitionstate" />
        </a-descriptions-item>
      </a-descriptions>
    </details>

    <details v-if="hasCycleCommitState" class="cross-dr-diagnostic">
      <summary>{{ $t('label.dr.cycle.commit') }}</summary>
      <a-descriptions size="small" :column="2" bordered>
        <a-descriptions-item v-if="hasDrValue(cycleCommitState)" :label="$t('label.dr.data.commit.state')">
          <dr-status-pill :status="cycleCommitState" />
        </a-descriptions-item>
        <a-descriptions-item v-if="hasDrValue(cycleRetryMode)" :label="$t('label.dr.cycle.retry.mode')">
          {{ cycleRetryMode }}
        </a-descriptions-item>
        <a-descriptions-item v-if="hasDrValue(plan.datacopied) || completedCycleDurable" :label="$t('label.dr.data.copied')">
          <dr-status-pill :status="cycleDataCopied ? 'READY' : 'NOT_READY'" />
        </a-descriptions-item>
        <a-descriptions-item v-if="hasDrValue(plan.metadatacommitted) || completedCycleDurable" :label="$t('label.dr.metadata.committed')">
          <dr-status-pill :status="cycleMetadataCommitted ? 'READY' : 'NOT_READY'" />
        </a-descriptions-item>
        <a-descriptions-item v-if="hasDrValue(plan.targetdurable) || completedCycleDurable" :label="$t('label.dr.target.durable')">
          <dr-status-pill :status="cycleTargetDurable ? 'READY' : 'NOT_READY'" />
        </a-descriptions-item>
        <a-descriptions-item v-if="hasDrValue(cycleFailedComponent)" :label="$t('label.dr.failed.component')">
          {{ cycleFailedComponent }}
        </a-descriptions-item>
      </a-descriptions>
    </details>

    <details v-if="hasSourceSnapshotState" class="cross-dr-diagnostic">
      <summary>{{ $t('label.dr.source.snapshot.lifecycle') }}</summary>
      <a-descriptions size="small" :column="2" bordered>
        <a-descriptions-item v-if="hasDrValue(plan.runtimesourcesnapshotlifecyclestate)" :label="$t('label.state')">
          <dr-status-pill :status="plan.runtimesourcesnapshotlifecyclestate" />
        </a-descriptions-item>
        <a-descriptions-item v-if="hasDrValue(plan.runtimesourcesnapshotcleanuprequired)" :label="$t('label.dr.source.snapshot.cleanup.required')">
          <dr-status-pill :status="plan.runtimesourcesnapshotcleanuprequired ? 'REQUIRED' : 'CLEAN'" />
        </a-descriptions-item>
        <a-descriptions-item v-if="plan.runtimesourcesnapshotrefpresent && hasDrValue(plan.runtimesourcesnapshotname)" :label="$t('label.dr.source.snapshot.active.reference')">
          {{ plan.runtimesourcesnapshotname }}
        </a-descriptions-item>
        <a-descriptions-item v-if="hasDrValue(plan.runtimesourcesnapshotlastref)" :label="$t('label.dr.source.snapshot.last.reference')">
          {{ plan.runtimesourcesnapshotlastref }}
        </a-descriptions-item>
        <a-descriptions-item v-if="hasDrValue(formatEpoch(plan.runtimesourcesnapshotcleanedatepochms))" :label="$t('label.dr.source.snapshot.cleaned.at')">
          {{ formatEpoch(plan.runtimesourcesnapshotcleanedatepochms) }}
        </a-descriptions-item>
      </a-descriptions>
    </details>

    <details v-if="hasNbdTeardownEvidence" class="cross-dr-diagnostic">
      <summary>{{ $t('label.dr.nbd.teardown') }}</summary>
      <a-descriptions size="small" :column="2" bordered>
        <a-descriptions-item :label="$t('label.dr.nbd.teardown.state')">
          <dr-status-pill :status="latestCompletedSyncCycle.nbdteardownstate || currentNbdTeardownState" />
        </a-descriptions-item>
        <a-descriptions-item v-if="hasDrValue(formatDuration(latestCompletedSyncCycle.nbdteardowndurationms))" :label="$t('label.dr.nbd.teardown.duration')">
          {{ formatDuration(latestCompletedSyncCycle.nbdteardowndurationms) }}
        </a-descriptions-item>
        <a-descriptions-item v-if="hasDrValue(latestCompletedSyncCycle.nbdsourcedevicecount)" :label="$t('label.dr.nbd.source.devices')">
          {{ latestCompletedSyncCycle.nbdsourcedevicecount }}
        </a-descriptions-item>
        <a-descriptions-item v-if="hasDrValue(latestCompletedSyncCycle.nbdtargetdevicecount)" :label="$t('label.dr.nbd.target.devices')">
          {{ latestCompletedSyncCycle.nbdtargetdevicecount }}
        </a-descriptions-item>
        <a-descriptions-item v-if="hasDrValue(latestCompletedSyncCycle.nbdteardowncompletedat)" :label="$t('label.dr.nbd.teardown.completed.at')">
          {{ latestCompletedSyncCycle.nbdteardowncompletedat }}
        </a-descriptions-item>
        <a-descriptions-item v-if="nbdTeardownError" :label="$t('label.dr.nbd.teardown.error')">
          {{ nbdTeardownError }}
        </a-descriptions-item>
      </a-descriptions>
    </details>

    <details v-if="hasReverseEvidence" class="cross-dr-diagnostic">
      <summary>{{ $t('label.dr.reverse.evidence') }}</summary>
      <a-descriptions size="small" :column="2" bordered>
        <a-descriptions-item v-if="hasDrValue(protectionPlan.reverseorigincheckpointsequence)" :label="$t('label.dr.reverse.origin.checkpoint')">
          {{ protectionPlan.reverseorigincheckpointsequence }}
        </a-descriptions-item>
        <a-descriptions-item v-if="hasDrValue(protectionPlan.reverseorigincheckpointref)" :label="$t('label.dr.reverse.origin.ref')">
          {{ protectionPlan.reverseorigincheckpointref }}
        </a-descriptions-item>
        <a-descriptions-item :label="$t('label.dr.reverse.verification.method')">
          {{ protectionPlan.reverseverificationmethod || $t('label.dr.evidence.unavailable') }}
        </a-descriptions-item>
        <a-descriptions-item :label="$t('label.dr.reverse.readback')">
          {{ protectionPlan.reversereadbackverified === true ? $t('label.yes') : protectionPlan.reversereadbackverified === false ? $t('label.dr.readback.not.performed') : $t('label.dr.evidence.unavailable') }}
        </a-descriptions-item>
        <a-descriptions-item v-if="hasDrValue(protectionPlan.reversereadbackverifiedbytes)" :label="$t('label.dr.reverse.readback.bytes')">
          {{ protectionPlan.reversereadbackverifiedbytes }}
        </a-descriptions-item>
      </a-descriptions>
    </details>
  </div>
</template>

<script>
import { drNumericValue, hasDrValue, resolveDrOperatingSide } from '@/utils/dr/displayValue'
import DrComputeSpecifications from '@/components/dr/DrComputeSpecifications.vue'
import DrPlanOverview from '@/views/infra/dr/DrPlanOverview.vue'
import DrStatusPill from '@/components/dr/DrStatusPill.vue'
import DrTopology from '@/components/dr/DrTopology.vue'
import { resolveDrPlanState, resolveDrTestCleanupState } from '@/utils/dr/planState'

export default {
  name: 'DrProtectionInfoTab',
  components: { DrComputeSpecifications, DrPlanOverview, DrStatusPill, DrTopology },
  props: {
    plan: { type: Object, required: true },
    sourceSite: { type: Object, default: () => ({}) },
    targetSite: { type: Object, default: () => ({}) },
    currentRun: { type: Object, default: () => ({}) },
    latestOperationRun: { type: Object, default: () => ({}) },
    currentSyncCycle: { type: Object, default: () => ({}) },
    latestCompletedSyncCycle: { type: Object, default: () => ({}) },
    currentProtectionRuntime: { type: Object, default: () => ({}) },
    failbackSession: { type: Object, default: () => ({}) },
    replicas: { type: Array, default: () => [] },
    checkpointStatusKnown: { type: Boolean, default: true },
    latestCompletedCheckpoint: { type: Object, default: () => ({}) },
    generated: { type: String, default: '' },
    projectionState: { type: String, default: '' },
    lastError: { type: String, default: '' }
  },
  data () {
    return {
      columns: [
        { key: 'targetvmname', title: this.$t('label.dr.target.vm'), dataIndex: 'targetvmname' },
        { key: 'state', title: this.$t('label.state'), dataIndex: 'state' },
        { key: 'powerstate', title: this.$t('label.dr.power.state'), dataIndex: 'powerstate' },
        { key: 'hypervisortype', title: this.$t('label.hypervisor'), dataIndex: 'hypervisortype' },
        { key: 'activeside', title: this.$t('label.ftctl.active.side'), dataIndex: 'activeside' },
        { key: 'created', title: this.$t('label.created'), dataIndex: 'created' }
      ]
    }
  },
  computed: {
    hasControlEvidence () {
      return ['runtimecontrolprotocolversion', 'runtimecontrolstate', 'runtimecyclestate', 'currentcyclestate',
        'runtimecontrolgeneration', 'runtimecontrolackgeneration', 'runtimetransitionstate']
        .some(key => hasDrValue(this.protectionPlan[key]))
    },
    hasReverseEvidence () {
      return ['reverseorigincheckpointsequence', 'reverseorigincheckpointref', 'reverseverificationmethod',
        'reversereadbackverified', 'reversereadbackverifiedbytes'].some(key => hasDrValue(this.protectionPlan[key]))
    },
    hasFailbackBootEvidence () {
      return ['guestcompatibilitystate', 'targetpowerstate', 'sourcepowerstate', 'bootvalidationstate',
        'engineackstate'].some(key => hasDrValue(this.failbackSession[key]))
    },
    hasFailbackCommitEvidence () {
      return ['postfailbackcheckpointsequence', 'protectionresumeverifiedat', 'protectionresumerequestedat',
        'requiredpostfailbackcheckpointsequence', 'commitoutcome', 'schedulergeneration', 'schedulerackgeneration',
        'schedulerstate', 'rollbackstate', 'commitverifiedat', 'completedat'].some(key => hasDrValue(this.failbackSession[key]))
    },
    initialSyncPending () {
      return String(this.plan.state || '').toUpperCase() === 'NEW' &&
        !this.currentRun.id &&
        !this.currentSyncCycle.id &&
        !this.latestCompletedCheckpoint.id &&
        this.replicas.length === 0
    },
    hasTestCheckpointEvidence () {
      return Boolean(this.currentProtectionRuntime.testcheckpointsequence ||
        this.currentProtectionRuntime.testcheckpointsealstate ||
        this.currentProtectionRuntime.testcheckpointintegritystate)
    },
    protectionPlan () {
      const merged = Object.assign({}, this.plan, this.currentProtectionRuntime)
      const action = String(this.currentRun.runtype || this.currentRun.action || this.currentRun.type || '').toUpperCase()
      const runState = String(this.currentRun.state || '').toUpperCase()
      if (action === 'FAILBACK' && runState === 'SUCCEEDED') {
        merged.state = this.plan.state || 'READY'
        merged.runtimestate = 'READY'
        merged.runtimestep = 'target-checkpoint-ready'
        merged.runtimeprogress = 100
        merged.runtimefailbackphase = 'COMPLETED'
        merged.runtimecloudlifecyclestate = 'COMPLETED'
        merged.runtimetransferactivitystate = 'IDLE'
        merged.runtimeimmediatecyclepending = false
        merged.runtimeterminalauthoritative = true
      }
      return merged
    },
    terminalPublicationPending () {
      return this.currentRun.terminalpublicationpending === true ||
        String(this.currentRun.workerstate || '').toUpperCase() === 'TERMINAL_PENDING'
    },
    failbackProtectionResumeState () {
      if (this.failbackSession.protectionresumeverifiedat) return 'READY'
      if (this.failbackSession.protectionresumerequestedat) return 'VERIFYING'
      return ''
    },
    failbackTerminalSucceeded () {
      return String(this.failbackSession.state || '').toUpperCase() === 'COMPLETED' &&
        !this.failbackSession.errorcode
    },
    hasFailbackFailureMetadata () {
      if (this.failbackTerminalSucceeded) return false
      return Boolean(this.failbackSession.failurephase || this.failbackSession.failedcomponent ||
        this.failbackSession.errorcode || this.failbackSession.errormessage ||
        (this.failbackSession.driverexitcode !== undefined && this.failbackSession.driverexitcode !== null))
    },
    canonicalFailbackFailure () {
      if (this.terminalPublicationPending) {
        return null
      }
      if (this.failbackTerminalSucceeded) {
        return null
      }
      const liveness = String(this.currentRun.workerlivenessstate || this.currentProtectionRuntime.workerlivenessstate || '').toUpperCase()
      const transfer = String(this.currentRun.transferactivitystate || this.currentProtectionRuntime.transferactivitystate || '').toUpperCase()
      if (this.runtimeReconciling || liveness === 'ALIVE' || ['COPYING', 'VERIFYING'].includes(transfer)) {
        return null
      }
      const runState = String(this.currentRun.state || '').toUpperCase()
      const runCode = this.currentRun.runtimeerrorcode || this.currentRun.errorcode
      if (runCode || ['FAILED', 'ERROR', 'ABORTED'].includes(runState)) {
        return {
          code: runCode || this.$t('label.error'),
          message: this.currentRun.errormessage || this.lastError || ''
        }
      }
      if (!this.currentRun.id && this.failbackSession.errorcode) {
        return {
          code: this.failbackSession.errorcode,
          message: this.failbackSession.errormessage || ''
        }
      }
      return null
    },
    operatingSide () {
      return resolveDrOperatingSide(this.protectionPlan)
    },
    hasCutoverState () {
      return Boolean(this.protectionPlan.currentcutoversessionid ||
        String(this.protectionPlan.authorityside || this.protectionPlan.operatingside ||
          this.protectionPlan.activeside || '').toUpperCase() === 'TARGET')
    },
    replicationActivityState () {
      if (this.placementRecoveryActive) return 'WAITING_SOURCE'
      if (this.currentRun && this.currentRun.id) {
        return this.currentRun.state
      }
      if (this.currentSyncCycle && this.currentSyncCycle.id) {
        return this.currentSyncCycle.state
      }
      return this.currentProtectionRuntime.replicationactivity
    },
    activeCycleLabel () {
      if (!this.currentSyncCycle || !this.currentSyncCycle.id) {
        return '-'
      }
      const { sequence, state } = this.currentSyncCycle
      return [hasDrValue(sequence) ? '#' + sequence : null, state].filter(hasDrValue).join(' / ')
    },
    hasActiveSyncCycle () {
      return !this.placementRecoveryActive && Boolean(this.currentSyncCycle && this.currentSyncCycle.id)
    },
    displaySyncCycle () {
      return this.hasActiveSyncCycle ? this.currentSyncCycle : (this.latestCompletedSyncCycle || {})
    },
    latestCompletedCycleSequence () {
      return this.latestCompletedSyncCycle.canonicalsequence ?? this.latestCompletedSyncCycle.sequence
    },
    displayTransferPayloadBytes () {
      if (this.hasActiveSyncCycle) {
        return this.currentProtectionRuntime.transferpayloadbytes ??
          this.currentRun.transferpayloadbytes ?? this.currentSyncCycle.transferpayloadbytes
      }
      return this.latestCompletedSyncCycle.transferpayloadbytes ??
        this.currentProtectionRuntime.transferpayloadbytes
    },
    displayWorkerLiveness () {
      if (this.placementRecoveryActive) return 'WAITING_SOURCE'
      return this.currentProtectionRuntime.workerlivenessstate ||
        this.currentRun.workerlivenessstate
    },
    runtimeControlReady () {
      const protocol = drNumericValue(this.protectionPlan.runtimecontrolprotocolversion)
      const generation = drNumericValue(this.protectionPlan.runtimecontrolgeneration)
      const acknowledged = drNumericValue(this.protectionPlan.runtimecontrolackgeneration)
      return protocol >= 2 && generation !== null && acknowledged !== null && acknowledged >= generation
    },
    hasCycleCommitState () {
      return Boolean(this.displaySyncCycle.id || this.plan.datacommitstate ||
        this.plan.cycleretrymode || this.plan.datacopied !== undefined)
    },
    hasSourceSnapshotState () {
      return Boolean(this.plan.runtimesourcesnapshotlifecyclestate || this.plan.runtimesourcesnapshotlastref)
    },
    cycleDataCopied () {
      return this.hasActiveSyncCycle ? this.plan.datacopied === true : this.completedCycleDurable
    },
    cycleMetadataCommitted () {
      return this.hasActiveSyncCycle ? this.plan.metadatacommitted === true : this.completedCycleDurable
    },
    cycleTargetDurable () {
      return this.hasActiveSyncCycle ? this.plan.targetdurable === true : this.completedCycleDurable
    },
    cycleCommitState () {
      return this.displaySyncCycle.commitstate || this.plan.datacommitstate || 'UNKNOWN'
    },
    cycleRetryMode () {
      return this.hasActiveSyncCycle ? (this.plan.cycleretrymode || '-') : '-'
    },
    cycleFailedComponent () {
      if (!this.hasActiveSyncCycle && this.completedCycleDurable) return ''
      return this.plan.failedcomponent || this.displaySyncCycle.failedcomponent || ''
    },
    completedCycleDurable () {
      if (this.hasActiveSyncCycle) return false
      const cycleState = String(this.latestCompletedSyncCycle.state || '').toUpperCase()
      const commitState = String(this.latestCompletedSyncCycle.commitstate || '').toUpperCase()
      return ['READY', 'COMPLETED', 'SUCCEEDED'].includes(cycleState) &&
        ['LOCAL_DURABLE', 'TARGET_DURABLE', 'DURABLE', 'COMMITTED'].includes(commitState)
    },
    currentNbdTeardownState () {
      if (this.placementRecoveryActive && this.latestCompletedSyncCycle.nbdteardownstate) {
        return this.latestCompletedSyncCycle.nbdteardownstate
      }
      return this.currentProtectionRuntime.nbdteardownstate ||
        this.currentSyncCycle.nbdteardownstate ||
        this.latestCompletedSyncCycle.nbdteardownstate ||
        'UNKNOWN'
    },
    nbdRecoveryRequired () {
      return String(this.currentNbdTeardownState).toUpperCase() === 'QUARANTINED' ||
        Number(this.currentProtectionRuntime.nbdquarantineddevicecount || 0) > 0
    },
    nbdRecoveryMessage () {
      return this.currentProtectionRuntime.nbdteardownerrormessage ||
        this.currentProtectionRuntime.nbdteardownerrorcode ||
        this.$t('message.dr.nbd.recovery.required.detail')
    },
    runtimeReconciling () {
      const state = String(this.currentProtectionRuntime.reconciliationstate || this.plan.reconciliationstate || '').toUpperCase()
      return ['RECONCILING', 'DEAD_CONFIRMING'].includes(state) || this.currentRun.reconciliationrequired === true
    },
    placementRecoveryActive () {
      const resolved = resolveDrPlanState(this.protectionPlan, this.currentRun)
      const schedulerHealth = String(this.currentProtectionRuntime.schedulerhealthstate ||
        this.currentProtectionRuntime.schedulerhealth || this.protectionPlan.schedulerhealth || '').toUpperCase()
      const runtimeError = String(this.currentProtectionRuntime.runtimeerrorcode ||
        this.currentProtectionRuntime.errorcode || this.protectionPlan.runtimeerrorcode ||
        this.protectionPlan.errorcode || '').toUpperCase()
      return ['WAITING_SOURCE_RECOVERY', 'RECOVERY_PENDING', 'RECOVERING'].includes(resolved) ||
        schedulerHealth === 'WAITING_SOURCE' ||
        ['DR_SOURCE_SITE_UNAVAILABLE', 'DR_QCOW2_SOURCE_RUNTIME_UNAVAILABLE',
          'DR_QCOW2_OFFLINE_SOURCE_BUSY'].includes(runtimeError)
    },
    sourceSnapshotWarning () {
      const plan = this.protectionPlan
      const cleanup = plan.runtimesourcesnapshotcleanuprequired === true
      const code = plan.runtimesourcesnapshoterrorcode
      const reasons = {
        DR_VMWARE_SNAPSHOT_OWNERSHIP_CONFLICT: 'ownership.conflict',
        DR_SOURCE_SITE_UNAVAILABLE: 'connection',
        DR_VMWARE_SNAPSHOT_ACCESS_DENIED: 'access.denied',
        DR_VMWARE_SNAPSHOT_CLEANUP_FAILED: 'delete.failed',
        DR_VMWARE_SNAPSHOT_CREATE_FAILED: 'create.failed'
      }
      const reason = Object.prototype.hasOwnProperty.call(reasons, code) ? reasons[code] : null
      if (!cleanup && !reason) return null
      return {
        title: cleanup ? 'message.dr.vmware.snapshot.cleanup.title' : 'message.dr.vmware.snapshot.create.title',
        reason: 'message.dr.vmware.snapshot.' + (reason || 'cleanup.pending'),
        retryable: cleanup && plan.runtimesourcesnapshotcleanupretryable === true,
        code
      }
    },
    displayLastError () {
      if (resolveDrTestCleanupState(this.protectionPlan, this.currentRun)) {
        return ''
      }
      if (this.placementRecoveryActive && String(this.lastError).includes('SOURCE_HARDWARE_CHANGED')) {
        return ''
      }
      return this.lastError
    },
    nbdTeardownError () {
      return [this.latestCompletedSyncCycle.nbdteardownerrorcode,
        !this.placementRecoveryActive ? this.currentProtectionRuntime.nbdteardownerrorcode : null].find(hasDrValue)
    },
    hasNbdTeardownEvidence () {
      return Boolean(this.currentProtectionRuntime.nbdteardownstate ||
        this.latestCompletedSyncCycle.nbdteardownstate)
    }
  },
  methods: {
    hasDrValue,
    valueOrUnreported (value) {
      return hasDrValue(value) ? value : this.$t('label.dr.value.unreported')
    },
    generationPair (generation, acknowledgedGeneration) {
      if (![generation, acknowledgedGeneration].some(hasDrValue)) return ''
      return [generation, acknowledgedGeneration].map(this.valueOrUnreported).join(' / ')
    },
    formatBytes (value) {
      const numeric = drNumericValue(value)
      if (numeric === null) return '-'
      if (numeric < 1024) return `${numeric} B`
      const units = ['KiB', 'MiB', 'GiB', 'TiB']
      let size = numeric
      let unit = -1
      do {
        size /= 1024
        unit += 1
      } while (size >= 1024 && unit < units.length - 1)
      return `${size.toFixed(size >= 10 ? 1 : 2)} ${units[unit]}`
    },
    formatEpoch (value) {
      const numeric = drNumericValue(value)
      if (numeric === null || numeric === 0) return '-'
      return new Date(numeric).toLocaleString()
    },
    formatDuration (value) {
      const numeric = drNumericValue(value)
      if (numeric === null) return '-'
      if (numeric < 1000) return `${numeric} ms`
      return `${(numeric / 1000).toFixed(numeric < 10000 ? 2 : 1)} s`
    },
    formatSeconds (value) {
      const numeric = drNumericValue(value)
      if (numeric === null) return '-'
      if (numeric < 60) return `${Math.round(numeric)}s`
      if (numeric < 3600) return `${Math.round(numeric / 60)}m`
      return `${Math.round(numeric / 3600)}h`
    }
  }
}
</script>

<style lang="less">
.cross-dr-protection-info {
  display: grid;
  gap: 18px;
  min-width: 0;
}

.cross-dr-protection-info__cache {
  color: var(--cross-dr-text-secondary, rgba(0, 0, 0, 0.45));
  font-size: 12px;
}

.cross-dr-protection-info__section {
  min-width: 0;
  padding-top: 4px;
  border-top: 1px solid var(--cross-dr-border, #e8e8e8);
}

.cross-dr-protection-info__section h3 {
  margin: 10px 0 14px;
  color: var(--cross-dr-text, rgba(0, 0, 0, 0.85));
  font-size: 14px;
  font-weight: 600;
}

body.dark-mode .cross-dr-protection-info {
  --cross-dr-border: rgba(255, 255, 255, 0.12);
  --cross-dr-text: rgba(255, 255, 255, 0.86);
  --cross-dr-text-secondary: rgba(255, 255, 255, 0.58);
}
</style>
