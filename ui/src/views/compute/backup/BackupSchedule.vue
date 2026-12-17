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
  <div class="list-schedule">
    <a-table
      size="small"
      :columns="columns"
      :dataSource="dataSchedules"
      :rowKey="record => record.intervaltype"
      :pagination="false"
      :scroll="{ x: 800 }"
      :loading="loading">
      <template #bodyCell="{ column, text, record }">
        <template v-if="column.key === 'intervaltype'" :name="text">
          {{ intervalText(record.intervaltype) }}
        </template>
        <template v-if="column.key === 'time'" :name="text">
          {{ scheduleText(record) }}
        </template>
        <template v-if="column.key === 'quiescevm'" :name="text">
          <label>
            <check-outlined v-if="record.quiescevm" />
            <close-outlined v-else />
          </label>
        </template>
        <template v-if="column.key === 'timezone'" :name="text">
          <label>{{ getTimeZone(record.timezone) }}</label>
        </template>
        <template v-if="column.key === 'isolated'" :name="text">
          <label>{{ record.isolated ? $t('label.yes') : $t('label.no') }}</label>
        </template>
        <template v-if="column.key === 'actions'" class="account-button-action" :name="text">
          <span class="schedule-actions">
            <tooltip-button
              v-if="editable"
              tooltipPlacement="top"
              :tooltip="$t('label.edit')"
              type="primary"
              icon="edit-outlined"
              size="small"
              @onClick="$emit('edit', record)"/>
            <tooltip-button
              tooltipPlacement="top"
              :tooltip="$t('label.delete')"
              type="primary"
              :danger="true"
              icon="close-outlined"
              size="small"
              :loading="actionLoading"
              @onClick="handleClickDelete(record)"/>
          </span>
        </template>
      </template>
    </a-table>
  </div>
</template>

<script>
import { postAPI } from '@/api'
import { timeZoneName } from '@/utils/timezone'
import { policyInterval } from '@/utils/snapshotPolicyPresentation'
import TooltipButton from '@/components/widgets/TooltipButton'

export default {
  name: 'BackupSchedule',
  components: {
    TooltipButton
  },
  props: {
    loading: {
      type: Boolean,
      default: false
    },
    dataSource: {
      type: Array,
      required: true
    },
    deleteFn: {
      type: Function,
      default: null
    },
    editable: {
      type: Boolean,
      default: false
    },
    showRetention: {
      type: Boolean,
      default: true
    }
  },
  data () {
    return {
      actionLoading: false,
      dataSchedules: [],
      listDayOfWeek: ['sunday', 'monday', 'tuesday', 'wednesday', 'thursday', 'friday', 'saturday']
    }
  },
  computed: {
    columns () {
      const cols = [
        {
          key: 'intervaltype',
          title: this.$t('label.intervaltype'),
          dataIndex: 'intervaltype',
          width: 100
        },
        {
          key: 'time',
          title: this.$t('label.time'),
          dataIndex: 'schedule',
          width: 160
        }
      ]
      if (this.showRetention && !this.dataSource.some(item => item.retentionmanagedexternally)) {
        cols.push({ key: 'keep', title: this.$t('label.keep'), dataIndex: 'maxbackups', width: 70 })
      }
      const hasQuiesce = this.dataSource.some(item => 'quiescevm' in item)
      if (hasQuiesce) {
        cols.push({
          key: 'quiescevm',
          title: this.$t('label.quiescevm'),
          dataIndex: 'quiescevm',
          width: 110
        })
      }
      cols.push(
        {
          key: 'timezone',
          title: this.$t('label.timezone'),
          dataIndex: 'timezone'
        },
        {
          key: 'isolated',
          title: this.$t('label.backup.isolated'),
          dataIndex: 'isolated',
          width: 100
        },
        {
          key: 'actions',
          title: this.$t('label.actions'),
          dataIndex: 'actions',
          width: this.editable ? 90 : 80
        }
      )
      return cols
    }
  },
  mounted () {
    this.dataSchedules = []
    if (this.dataSource && Object.keys(this.dataSource).length > 0) {
      this.dataSchedules = this.dataSource
    }
  },
  inject: {
    refreshSchedule: {
      from: 'refreshSchedule'
    }
  },
  watch: {
    actionLoading (busy) { this.$emit('busy-change', busy) },
    dataSource: {
      deep: true,
      handler (newData) {
        this.dataSchedules = newData
      }
    }
  },
  methods: {
    intervalText (value) { return policyInterval(value, this.$t) },
    scheduleText (record) {
      const parts = String(record.schedule ?? '').split(':')
      if (record.intervaltype === 'HOURLY') return parts[0] + this.$t('label.min.past.hour')
      if (parts.length < 2) return '—'
      const time = parts[1].padStart(2, '0') + ':' + parts[0].padStart(2, '0')
      if (record.intervaltype === 'WEEKLY') return time + ' · ' + this.$t('label.every') + ' ' + this.$t('label.' + this.listDayOfWeek[Number(parts[2]) - 1])
      if (record.intervaltype === 'MONTHLY') return time + ' · ' + this.$t('label.backup.schedule.month.day', { day: Number(parts[2]) })
      return time
    },
    handleClickDelete (record) {
      if (this.deleteFn) {
        this.deleteFn(record)
        return
      }
      const params = {}
      params.id = record.id
      this.actionLoading = true
      postAPI('deleteBackupSchedule', params).then(json => {
        if (json.deletebackupscheduleresponse.success) {
          this.$notification.success({
            message: this.$t('label.scheduled.backups'),
            description: this.$t('message.success.delete.backup.schedule')
          })
        }
        this.refreshSchedule()
      }).catch(error => {
        this.$notifyError(error)
      }).finally(() => {
        this.actionLoading = false
      })
    },
    getTimeZone (timeZone) {
      return timeZoneName(timeZone)
    }
  }
}
</script>

<style scoped lang="less">
.list-schedule { min-width: 0; }

.schedule-actions {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
</style>
