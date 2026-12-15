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
  <div class="backup-layout backup-schedule-wizard">
    <a-tabs :key="`tabs-${resource?.id}-${innerRenderKey}`" v-model:activeKey="activeTab" :animated="false">
      <a-tab-pane :tab="$t('label.schedule')" key="1" :disabled="saving">
        <FormSchedule
          :key="`form-${resource?.id}-${innerRenderKey}-${editingSchedule?.id || 'new'}`"
          :loading="loading"
          :resource="resource"
          :dataSource="dataSource"
          :editingSchedule="editingSchedule"
          :active="activeTab === '1'"
          @busy-change="saving = $event"
          @close-action="closeAction"
          @refresh="handleRefresh"/>
      </a-tab-pane>
      <a-tab-pane :tab="$t('label.scheduled.backups')" key="2" :disabled="saving">
        <BackupSchedule
          :key="`backup-${resource?.id}-${innerRenderKey}`"
          :loading="loading"
          :resource="resource"
          :dataSource="dataSource"
          :editable="true"
          @busy-change="saving = $event"
          @edit="handleEditSchedule"
          @refresh="handleRefresh"
          @close-action="closeAction" />
      </a-tab-pane>
    </a-tabs>
    <MoldDialogActions v-if="activeTab === '2'" :busy="saving">
      <a-button @click="closeAction">{{ $t('label.close') }}</a-button>
    </MoldDialogActions>
  </div>
</template>

<script>
import { getAPI } from '@/api'
import FormSchedule from '@views/compute/backup/FormSchedule'
import BackupSchedule from '@views/compute/backup/BackupSchedule'
import MoldDialogActions from '@/components/view/MoldDialogActions'

export default {
  name: 'BackupScheduleWizard',
  components: {
    MoldDialogActions,
    FormSchedule,
    BackupSchedule
  },
  props: {
    resource: {
      type: Object,
      required: true
    }
  },
  data () {
    return {
      loading: false,
      saving: false,
      dataSource: [],
      innerRenderKey: 0,
      activeTab: '1',
      editingSchedule: null
    }
  },
  provide () {
    return {
      refreshSchedule: () => {
        this.fetchData()
      },
      closeSchedule: this.closeAction
    }
  },
  created () {
    this.fetchData()
  },
  watch: {
    saving (busy) { this.$emit('busy-change', busy) },
    'resource.id': {
      immediate: false,
      handler () {
        this.dataSource = []
        this.activeTab = '1'
        this.editingSchedule = null
        this.innerRenderKey++
        this.fetchData()
      }
    }
  },
  methods: {
    handleEditSchedule (schedule) {
      this.editingSchedule = schedule
      this.activeTab = '1'
    },
    fetchData () {
      const params = {}
      this.dataSource = []
      this.loading = true
      params.virtualmachineid = this.resource.id || this.resource.virtualmachineid

      if (!params.virtualmachineid) {
        console.error('No VM ID found in resource:', this.resource)
        this.loading = false
        return
      }

      getAPI('listBackupSchedule', params).then(json => {
        this.dataSource = json.listbackupscheduleresponse.backupschedule || []
      }).finally(() => {
        this.loading = false
      })
    },
    handleRefresh () {
      this.fetchData()
      this.$emit('refresh')
    },
    closeAction () {
      this.$emit('refresh')
      this.$emit('close-action')
    }
  }
}
</script>

<style scoped lang="less">
  .backup-layout {
    width: 100%;
    min-width: 0;
  }
</style>
