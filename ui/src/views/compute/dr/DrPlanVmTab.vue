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
  <div class="cross-dr-page cross-dr-vm-plan-view">
    <resource-table-toolbar :loading="loading" @refresh="$emit('refresh')">
      <router-link
        v-if="openableAssociations.length === 1"
        class="ant-btn ant-btn-primary"
        :to="planRoute(openableAssociations[0])">
        <branches-outlined /> {{ $t('label.dr.plan.open') }}
      </router-link>
      <router-link v-else-if="canReadPlans && !loadError && view" class="ant-btn ant-btn-primary" :to="{ path: '/drplan' }">
        <branches-outlined /> {{ $t('label.dr.plan.list.open') }}
      </router-link>
    </resource-table-toolbar>

    <div class="cross-dr-vm-plan-content">
      <a-alert
        v-if="view?.relationconflict"
        type="error"
        show-icon
        :message="$t('message.dr.vm.relationship.conflict')" />

      <a-alert
        v-if="loadError"
        type="warning"
        show-icon
        :message="$t(view ? 'message.dr.vm.view.stale' : 'message.dr.vm.view.load.failed')" />

      <template v-if="view?.configured">
        <section
          v-for="association in associations"
          :key="association.planid + ':' + association.relationshiprole"
          class="cross-dr-vm-association">
        <header class="cross-dr-vm-association__header">
          <div class="cross-dr-heading">
            <span :class="['cross-dr-vm-role', roleClass(association.relationshiprole)]">
              {{ relationshipLabel(association.relationshiprole) }}
            </span>
            <router-link v-if="canOpenPlan(association)" class="cross-dr-vm-plan-link" :to="planRoute(association)">
              {{ association.planname || association.planid }}
            </router-link>
            <span v-else class="cross-dr-vm-plan-link">{{ association.planname || association.planid }}</span>
          </div>
          <div class="cross-dr-vm-association__states">
            <span class="cross-dr-vm-authority">{{ authorityLabel(association.authorityrole) }}</span>
            <dr-status-pill :status="association.protectionstate || association.planstate" />
          </div>
        </header>

        <a-alert
          v-if="association.localplan === false"
          type="info"
          show-icon
          :message="$t('message.dr.vm.remote.scope')" />
        <template v-else>
        <div class="cross-dr-vm-topology">
          <div :class="endpointClass(association, 'SOURCE')">
            <div class="cross-dr-vm-endpoint__role">{{ $t('label.dr.source.vm') }}</div>
            <div class="cross-dr-vm-endpoint__name">{{ association.sourcevmname || association.sourcevmid || '-' }}</div>
            <div class="cross-dr-vm-endpoint__meta">{{ association.sourcesitename || association.sourcesiteid || '-' }}</div>
            <dr-status-pill v-if="association.sourcevmstate" :status="association.sourcevmstate" />
          </div>

          <ArrowRightOutlined class="cross-dr-vm-topology__arrow" />

          <div :class="endpointClass(association, 'TARGET')">
            <div class="cross-dr-vm-endpoint__role">{{ targetRoleLabel(association.relationshiprole) }}</div>
            <div class="cross-dr-vm-endpoint__name">{{ association.targetvmname || association.targetvmid || $t('label.dr.target.pending') }}</div>
            <div class="cross-dr-vm-endpoint__meta">{{ association.targetsitename || association.targetsiteid || '-' }}</div>
            <dr-status-pill :status="association.targetmaterializationstate || 'PENDING'" />
          </div>
        </div>

        <div class="cross-dr-overview__kpis">
          <dr-rpo-kpi
            :label="$t('label.dr.target.rpo')"
            :seconds="association.rpoageseconds"
            :targetSeconds="association.rposeconds" />
          <div class="cross-dr-kpi">
            <div class="cross-dr-kpi__label">{{ $t('label.dr.replication.activity') }}</div>
            <div class="cross-dr-kpi__status"><dr-status-pill :status="association.replicationactivity || 'UNKNOWN'" /></div>
            <div class="cross-dr-kpi__meta">{{ association.direction ? $t(directionLabel(association.direction)) : '-' }}</div>
          </div>
          <div class="cross-dr-kpi">
            <div class="cross-dr-kpi__label">{{ $t('label.dr.last.target.durable.at') }}</div>
            <div class="cross-dr-kpi__value cross-dr-kpi__value--small">{{ association.lasttargetdurableat || '-' }}</div>
            <div class="cross-dr-kpi__meta">{{ $t('label.dr.freshness') }}: <dr-status-pill :status="association.freshnessstate || 'UNKNOWN'" /></div>
          </div>
        </div>

        <div v-if="association.recoverypointid" class="cross-dr-vm-recovery-point">
          <router-link v-if="canOpenPlan(association)" :to="planRoute(association, true)">
            {{ $t('label.dr.restore.points') }} #{{ association.checkpointsequence }}
          </router-link>
          <span v-else>{{ $t('label.dr.restore.points') }} #{{ association.checkpointsequence }}</span>
          <span>{{ association.recoverypointreadyat }}</span>
        </div>
        <a-alert
          v-if="association.projectionstate === 'UNKNOWN'"
          type="info"
          show-icon
          :message="$t('message.dr.vm.projection.pending')" />

        <div v-if="association.latestrunid" class="cross-dr-vm-latest-run">
          <span class="cross-dr-vm-latest-run__label">{{ $t('label.dr.latest.operation') }}</span>
          <span>{{ association.latestruntype || '-' }}</span>
          <dr-status-pill :status="association.latestrunstate" />
        </div>

        <footer class="cross-dr-vm-association__footer">
          <span>{{ $t('label.dr.persisted.at') }}: {{ association.dataupdatedat || '-' }}</span>
        </footer>
        </template>
        </section>
        <a-collapse v-if="restrictionSections.length" class="cross-dr-vm-restrictions" ghost>
          <a-collapse-panel v-for="section in restrictionSections" :key="section.key" :header="$t(section.label)">
            <dl class="cross-dr-vm-restriction-list">
              <div v-for="group in section.groups" :key="group.reason">
                <dt>{{ group.operations.join(' · ') }}</dt>
                <dd>{{ group.reason }}</dd>
              </div>
            </dl>
          </a-collapse-panel>
        </a-collapse>
      </template>
    </div>
  </div>
</template>

<script>
import ResourceTableToolbar from '@/components/view/ResourceTableToolbar.vue'
import DrRpoKpi from '@/components/dr/DrRpoKpi.vue'
import DrStatusPill from '@/components/dr/DrStatusPill.vue'

const VM_OPERATIONS = {
  start: 'label.action.start.instance',
  stop: 'label.action.stop.instance',
  reboot: 'label.action.reboot.instance',
  destroy: 'label.action.destroy.instance',
  expunge: 'label.action.expunge.instance',
  restore: 'label.reinstall.vm',
  change_offering: 'label.change.service.offering',
  migrate: 'label.migrate.instance.to.host',
  migrate_storage: 'label.migrate.instance.to.ps',
  snapshot_disk: 'label.action.vmsnapshot.create',
  snapshot_memory: 'label.vmsnapshot.disk.memory',
  snapshot_delete: 'label.action.vmsnapshot.delete',
  snapshot_revert: 'label.action.vmsnapshot.revert',
  change_nic: 'label.nics'
}

const VOLUME_OPERATIONS = {
  attach: 'label.action.attach.disk',
  detach: 'label.action.detach.disk',
  destroy: 'label.action.destroy.volume',
  expunge: 'label.action.delete.volume',
  resize: 'label.action.resize.volume',
  migrate: 'label.migrate.volume',
  snapshot: 'label.action.take.snapshot',
  snapshot_delete: 'label.action.delete.snapshot',
  snapshot_force_delete: 'label.vmsnapshot.force.delete',
  snapshot_policy: 'label.action.create.recurring.snapshot',
  vm_snapshot_export: 'label.action.create.snapshot.from.vmsnapshot',
  revert: 'label.action.revert.snapshot',
  replace_root: 'label.reinstall.vm'
}

export default {
  name: 'DrPlanVmTab',
  emits: ['refresh'],
  components: {
    ResourceTableToolbar,
    DrRpoKpi,
    DrStatusPill
  },
  props: {
    view: {
      type: Object,
      default: null
    },
    loading: {
      type: Boolean,
      default: false
    },
    loadError: {
      type: Boolean,
      default: false
    }
  },
  computed: {
    associations () { return this.view?.association || [] },
    canReadPlans () { return 'listDrPlans' in this.$store.getters.apis },
    openableAssociations () { return this.associations.filter(this.canOpenPlan) },
    restrictionSections () {
      return [
        { key: 'vm', label: 'label.dr.vm.restricted.vm.operations', groups: this.restrictionGroups('vm', this.view?.vmoperationrestrictions, VM_OPERATIONS) },
        { key: 'volume', label: 'label.dr.vm.restricted.volume.operations', groups: this.restrictionGroups('volume', this.view?.volumeoperationrestrictions, VOLUME_OPERATIONS) }
      ].filter(section => section.groups.length)
    }
  },
  methods: {
    canOpenPlan (association) {
      return this.canReadPlans && !this.loadError && association.localplan !== false && !!association.planid
    },
    planRoute (association, points = false) {
      const query = { ...(this.view?.virtualmachineid ? { fromvm: this.view.virtualmachineid } : {}) }
      if (points) Object.assign(query, { tab: 'history', mode: 'restorepoints' })
      return { path: '/drplan/' + association.planid, query }
    },
    restrictionGroups (resource, restrictions, operations) {
      const groups = new Map()
      for (const [operation, reasonCode] of Object.entries(restrictions || {})) {
        if (!Object.prototype.hasOwnProperty.call(operations, operation) || typeof reasonCode !== 'string' || !reasonCode.trim()) continue
        const reasonKey = 'message.dr.' + resource + '.operation.' + reasonCode.trim().toLowerCase().replace(/_/g, '.')
        const translatedReason = this.$t(reasonKey)
        const reason = translatedReason === reasonKey ? this.$t('label.unknown') : translatedReason
        if (!groups.has(reason)) groups.set(reason, [])
        groups.get(reason).push(this.$t(operations[operation]))
      }
      return Array.from(groups, ([reason, operations]) => ({ reason, operations }))
    },
    relationshipLabel (role) {
      const labels = {
        SOURCE: 'label.dr.vm.role.source',
        RECOVERY_TARGET: 'label.dr.vm.role.recovery.target',
        TEST_TARGET: 'label.dr.vm.role.test.target'
      }
      return this.$t(labels[role] || 'label.dr.vm.role.unknown')
    },
    authorityLabel (role) {
      const labels = {
        ACTIVE: 'label.dr.vm.authority.active',
        STANDBY: 'label.dr.vm.authority.standby',
        TEST_ISOLATED: 'label.dr.vm.authority.test',
        RELEASED: 'label.dr.vm.authority.released'
      }
      return this.$t(labels[role] || 'label.dr.vm.authority.unknown')
    },
    targetRoleLabel (role) {
      return this.$t(role === 'TEST_TARGET' ? 'label.dr.test.vm' : 'label.dr.target.vm')
    },
    directionLabel (direction) {
      const labels = {
        KVM_TO_KVM: 'label.dr.direction.kvm.to.kvm',
        KVM_TO_VMWARE: 'label.dr.direction.kvm.to.vmware',
        VMWARE_TO_VMWARE: 'label.dr.direction.vmware.to.vmware',
        VMWARE_TO_KVM: 'label.dr.direction.vmware.to.kvm'
      }
      return labels[String(direction || '').toUpperCase()] || direction
    },
    roleClass (role) {
      return `cross-dr-vm-role--${String(role || 'unknown').toLowerCase().replace(/_/g, '-')}`
    },
    endpointClass (association, side) {
      const viewed = (side === 'SOURCE' && association.relationshiprole === 'SOURCE') ||
        (side === 'TARGET' && ['RECOVERY_TARGET', 'TEST_TARGET'].includes(association.relationshiprole))
      return ['cross-dr-vm-endpoint', viewed ? 'cross-dr-vm-endpoint--viewed' : '']
    }
  }
}
</script>

<style lang="less">
.cross-dr-vm-plan-view {
  display: block;
  min-width: 0;
  color: var(--cross-dr-text);
}

.cross-dr-vm-plan-content {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 12px;
}

.cross-dr-vm-restriction-list {
  display: grid;
  gap: 10px;
  margin: 0;
  overflow-wrap: anywhere;
}

.cross-dr-vm-restriction-list dd {
  margin: 2px 0 0;
}

.cross-dr-vm-recovery-point {
  overflow-wrap: anywhere;
}

.cross-dr-vm-recovery-point {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 12px;
}

.cross-dr-vm-association {
  display: grid;
  gap: 14px;
  padding: 16px;
  border: 1px solid var(--cross-dr-border);
  border-radius: 6px;
  background: var(--cross-dr-surface);
}

.cross-dr-vm-association__header,
.cross-dr-vm-association__footer,
.cross-dr-vm-association__states,
.cross-dr-vm-latest-run {
  display: flex;
  align-items: center;
  gap: 10px;
}

.cross-dr-vm-association__header,
.cross-dr-vm-association__footer {
  justify-content: space-between;
}

.cross-dr-vm-role {
  display: inline-flex;
  align-items: center;
  min-height: 24px;
  padding: 2px 8px;
  border: 1px solid var(--cross-dr-info-border);
  border-radius: 4px;
  background: var(--cross-dr-info-bg);
  color: var(--cross-dr-info-text);
  font-size: 12px;
  font-weight: 600;
}

.cross-dr-vm-role--recovery-target {
  border-color: var(--cross-dr-warning-border);
  background: var(--cross-dr-warning-bg);
  color: var(--cross-dr-warning-text);
}

.cross-dr-vm-role--test-target {
  border-color: var(--cross-dr-success-border);
  background: var(--cross-dr-success-bg);
  color: var(--cross-dr-success-text);
}

.cross-dr-vm-plan-link,
.cross-dr-vm-endpoint__name {
  min-width: 0;
  overflow-wrap: anywhere;
  font-weight: 600;
}

.cross-dr-vm-authority,
.cross-dr-vm-association__footer,
.cross-dr-vm-latest-run__label,
.cross-dr-vm-endpoint__role,
.cross-dr-vm-endpoint__meta {
  color: var(--cross-dr-text-secondary);
  font-size: 12px;
}

.cross-dr-vm-topology {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 24px minmax(0, 1fr);
  align-items: stretch;
  gap: 10px;
}

.cross-dr-vm-endpoint {
  display: grid;
  align-content: start;
  gap: 6px;
  min-width: 0;
  padding: 12px;
  border: 1px solid var(--cross-dr-border);
  border-radius: 6px;
  background: var(--cross-dr-surface-muted);
}

.cross-dr-vm-endpoint--viewed {
  border-color: var(--cross-dr-info-border);
  box-shadow: inset 3px 0 0 var(--cross-dr-info-border);
}

.cross-dr-vm-topology__arrow {
  align-self: center;
  color: var(--cross-dr-text-secondary);
}

.cross-dr-vm-latest-run {
  min-height: 36px;
  padding: 7px 10px;
  border-top: 1px solid var(--cross-dr-border);
  border-bottom: 1px solid var(--cross-dr-border);
}

@media (max-width: 720px) {
  .cross-dr-vm-topology {
    grid-template-columns: minmax(0, 1fr);
  }

  .cross-dr-vm-topology__arrow {
    justify-self: center;
    transform: rotate(90deg);
  }

  .cross-dr-vm-association__header,
  .cross-dr-vm-association__footer {
    align-items: flex-start;
    flex-direction: column;
  }
}
</style>
