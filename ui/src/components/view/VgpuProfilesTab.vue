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
  <section class="gpu-profile-tab">
    <resource-table-toolbar :loading="tabLoading || loading" @refresh="fetchData">
      <template v-if="allowed('createVgpuProfile')" #actions>
        <a-button type="primary" @click="createVgpuProfile">{{ $t('label.add.vgpu.profile') }}</a-button>
      </template>
    </resource-table-toolbar>
    <p v-if="listRefreshFailed" role="status">{{ $t('message.list.refresh.stale') }}</p>
    <detail-tab-table
      :columns="columns"
:data-source="items"
row-key="id"
size="small"
      :loading="tabLoading || loading"
:pagination="{ pageSize: 10, hideOnSinglePage: true }"
:scroll="{ x: 670 }">
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'name'">
          <router-link :to="'/vgpuprofile/' + record.id">{{ record.name }}</router-link>
        </template>
        <template v-else-if="column.key === 'videoram'">{{ vram(record.videoram) }}</template>
        <template v-else-if="column.key === 'resolution'">
          {{ record.maxresolutionx && record.maxresolutiony ? record.maxresolutionx + ' × ' + record.maxresolutiony : '—' }}
        </template>
        <template v-else-if="column.key === 'availability'">{{ $t('label.vm.gpu.profile.check.host') }}</template>
        <template v-else-if="column.key === 'vgpuActions'">
          <a-dropdown :trigger="['click']">
            <a-button size="small" :aria-label="$t('label.actions')"><down-outlined /></a-button>
            <template #overlay>
              <a-menu>
                <a-menu-item v-if="allowed('updateVgpuProfile')" @click="editVgpuProfile(record)">{{ $t('label.edit') }}</a-menu-item>
                <a-menu-item v-if="allowed('deleteVgpuProfile')" danger @click="deleteTarget = record">{{ $t('label.delete') }}</a-menu-item>
              </a-menu>
            </template>
          </a-dropdown>
        </template>
      </template>
    </detail-tab-table>
    <mold-dialog v-if="deleteTarget" size="sm" focus-guard form-actions :visible="true" :title="$t('label.delete')" @cancel="deleteTarget = null">
      <p>{{ $t('message.confirm.delete.vgpu.profile') }}</p>
      <strong>{{ deleteTarget.name }}</strong>
      <mold-dialog-actions>
        <a-button @click="deleteTarget = null">{{ $t('label.cancel') }}</a-button>
        <a-button type="primary" danger @click="confirmDelete">{{ $t('label.delete') }}</a-button>
      </mold-dialog-actions>
    </mold-dialog>
    <mold-dialog
size="sm"
focus-guard
form-actions
:visible="showModal"
      :title="isEditing ? $t('label.update.vgpu.profile') : $t('label.add.vgpu.profile')"
@cancel="closeModal">
      <a-spin :spinning="actionLoading" v-ctrl-enter="handleSubmit">
        <a-form ref="vgpuForm" :model="form" :rules="rules" layout="vertical" @finish="handleSubmit">
          <a-form-item
v-for="field in formFields"
:key="field.key"
:name="field.key"
:ref="field.key"
            :label="field.key === 'videoram' ? $t('label.vm.gpu.vram.mib') : field.label">
            <a-input v-if="field.type === 'input'" v-model:value="form[field.key]" :placeholder="field.placeholder" />
            <a-input-number
v-else-if="field.type === 'number'"
v-model:value="form[field.key]"
style="width: 100%"
              :min="field.min"
:placeholder="field.placeholder" />
          </a-form-item>
        </a-form>
      </a-spin>
      <mold-dialog-actions :busy="actionLoading">
        <a-button @click="closeModal">{{ $t('label.cancel') }}</a-button>
        <a-button type="primary" ref="submit" @click="handleSubmit">{{ $t('label.ok') }}</a-button>
      </mold-dialog-actions>
    </mold-dialog>
  </section>
</template>

<script>
import { listRefreshMixin } from '@/utils/listRefreshMixin'

import { reactive, toRaw } from 'vue'
import { getAPI, postAPI } from '@/api'
import { genericCompare } from '@/utils/sort.js'
import MoldDialog from '@/components/view/MoldDialog'
import MoldDialogActions from '@/components/view/MoldDialogActions'
import ResourceTableToolbar from '@/components/view/ResourceTableToolbar'
import { profileVram } from '@/utils/gpuPresentation'
import { DownOutlined } from '@ant-design/icons-vue'

export default {
  mixins: [listRefreshMixin(['fetchVgpuProfiles'])],
  name: 'VgpuProfilesTab',
  components: { MoldDialog, MoldDialogActions, ResourceTableToolbar, DownOutlined },
  props: {
    resource: {
      type: Object,
      required: true
    },
    loading: {
      type: Boolean,
      required: true
    }
  },
  data () {
    return {
      tabLoading: false,
      columnKeys: ['name', 'videoram', 'maxheads', 'resolution', 'maxvgpuperphysicalgpu'],
      deleteTarget: null,
      columns: [],
      items: [],
      showModal: false,
      isEditing: false,
      selectedVgpuProfile: null,
      actionLoading: false,
      form: {},
      rules: {},
      formFields: [],
      createApiParams: {},
      updateApiParams: {}
    }
  },
  computed: {
    isAdmin () {
      return this.$store.getters.userInfo.roletype === 'Admin'
    }
  },
  created () {
    this.fetchApiParams()
    this.updateColumns()
    this.fetchData()
  },
  watch: {
    'resource.id' () {
      this.items = []
      this.deleteTarget = null
      this.closeModal()
      this.fetchData()
    }
  },
  methods: {
    allowed (api) { return this.isAdmin && !!this.$store.getters.apis?.[api] },
    vram: profileVram,
    confirmDelete () {
      const target = this.deleteTarget
      this.deleteTarget = null
      this.deleteVgpuProfile(target)
    },
    fetchApiParams () {
      this.createApiParams = this.$getApiParams('createVgpuProfile') || {}
      this.updateApiParams = this.$getApiParams('updateVgpuProfile') || {}
    },
    generateFormFields (isEdit = false) {
      const apiParams = isEdit ? this.updateApiParams : this.createApiParams
      const fields = []
      const fieldOrder = ['name', 'description', 'videoram', 'maxheads', 'maxresolutionx', 'maxresolutiony', 'maxvgpuperphysicalgpu']

      fieldOrder.forEach(paramName => {
        if (paramName === 'gpucardid' && !isEdit) return // Skip gpucardid for create as it's auto-populated

        const param = apiParams[paramName]
        if (!param && !isEdit) return // For create, only include params that exist in API

        const field = {
          key: paramName,
          label: this.$t(`label.${paramName}`),
          required: param?.required || (paramName === 'name' || paramName === 'maxvgpuperphysicalgpu'),
          placeholder: param?.description || this.$t(`label.${paramName}`),
          type: this.getFieldType(paramName, param)
        }

        fields.push(field)
      })

      this.formFields = fields
    },
    getFieldType (paramName, param) {
      const numberFields = ['maxvgpuperphysicalgpu']
      const selectFields = []

      if (numberFields.includes(paramName)) {
        return 'number'
      } else if (selectFields.includes(paramName)) {
        return 'select'
      } else {
        return 'input'
      }
    },
    initForm (isEdit = false, record = null) {
      const formData = {
        name: '',
        description: '',
        maxvgpuperphysicalgpu: 1
      }

      if (isEdit && record) {
        formData.name = record.name || ''
        formData.description = record.description || ''
        formData.maxvgpuperphysicalgpu = record.maxvgpuperphysicalgpu || 1
        formData.videoram = record.videoram || 0
        formData.maxheads = record.maxheads || 0
        formData.maxresolutionx = record.maxresolutionx || 0
        formData.maxresolutiony = record.maxresolutiony || 0
      }

      this.form = reactive(formData)

      const validationRules = {
        name: [{ required: true, message: this.$t('message.error.required.input') }],
        maxvgpuperphysicalgpu: [{ required: true, message: this.$t('message.error.required.input') }]
      }

      this.rules = reactive(validationRules)
    },
    createVgpuProfile () {
      this.isEditing = false
      this.selectedVgpuProfile = null
      this.generateFormFields(false)
      this.initForm(false)
      this.showModal = true
    },
    editVgpuProfile (record) {
      this.isEditing = true
      this.selectedVgpuProfile = record
      this.generateFormFields(true)
      this.initForm(true, record)
      this.showModal = true
    },
    closeModal () {
      this.showModal = false
      this.isEditing = false
      this.selectedVgpuProfile = null
      this.actionLoading = false
    },
    filterOption (input, option) {
      return option.children.toLowerCase().indexOf(input.toLowerCase()) >= 0
    },
    handleSubmit (e) {
      if (e) {
        e.preventDefault()
      }
      if (this.actionLoading) return

      this.$refs.vgpuForm.validate().then(() => {
        this.actionLoading = true
        const formRaw = toRaw(this.form)

        if (this.isEditing) {
          this.updateVgpuProfile(formRaw)
        } else {
          this.createVgpuProfileSubmit(formRaw)
        }
      }).catch((error) => {
        this.$message.error(error)
      })
    },
    createVgpuProfileSubmit (formRaw) {
      const params = {
        name: formRaw.name,
        gpucardid: this.resource.id,
        maxvgpuperphysicalgpu: formRaw.maxvgpuperphysicalgpu
      }

      if (formRaw.description) {
        params.description = formRaw.description
      }

      postAPI('createVgpuProfile', params).then(response => {
        this.$message.success(this.$t('message.success.create.vgpu.profile'))
        this.closeModal()
        this.fetchData()
      }).catch(error => {
        console.error('Error creating vGPU profile:', error)
        this.$notifyError(error)
      }).finally(() => {
        this.actionLoading = false
      })
    },
    updateVgpuProfile (formRaw) {
      const params = {
        id: this.selectedVgpuProfile.id
      }

      // Add only fields that have values
      if (formRaw.name) {
        params.name = formRaw.name
      }
      if (formRaw.description) {
        params.description = formRaw.description
      }
      if (formRaw.maxvgpuperphysicalgpu) {
        params.maxvgpuperphysicalgpu = formRaw.maxvgpuperphysicalgpu
      }

      postAPI('updateVgpuProfile', params).then(() => {
        this.$message.success(this.$t('message.success.update.vgpu.profile'))
        this.closeModal()
        this.fetchData()
      }).catch(error => {
        console.error('Error updating vGPU profile:', error)
        this.$notifyError(error)
      }).finally(() => {
        this.actionLoading = false
      })
    },
    deleteVgpuProfile (record) {
      postAPI('deleteVgpuProfile', {
        id: record.id
      }).then(() => {
        this.$message.success(this.$t('message.success.delete.vgpu.profile'))
        this.fetchData()
      }).catch(error => {
        console.error('Error deleting vGPU profile:', error)
        this.$notifyError(error)
      })
    },
    fetchData () {
      this.fetchVgpuProfiles()
    },
    updateColumns () {
      const labels = { name: 'label.vgpu.profile', maxvgpuperphysicalgpu: 'label.vm.gpu.profile.limit' }
      this.columns = this.columnKeys.map(key => ({
        key,
        title: this.$t(labels[key] || 'label.' + key),
        dataIndex: key,
        sorter: (a, b) => genericCompare(a[key] ?? '', b[key] ?? '')
      }))
      this.columns.push({ key: 'availability', title: this.$t('label.vm.gpu.profile.availability') })
      if (this.allowed('updateVgpuProfile') || this.allowed('deleteVgpuProfile')) {
        this.columns.push({ key: 'vgpuActions', title: this.$t('label.actions'), width: 85 })
      }
    },
    fetchVgpuProfiles () {
      const listRequest = this.listRequestToken('fetchVgpuProfiles')
      this.tabLoading = true
      return getAPI('listVgpuProfiles', {
        gpucardid: this.resource.id
      }).then(res => {
        if (!this.isListRequestCurrent('fetchVgpuProfiles', listRequest)) return

        this.items = res?.listvgpuprofilesresponse?.vgpuprofile || []
        this.listRefreshFailed = false
      }).catch(error => {
        if (!this.isListRequestCurrent('fetchVgpuProfiles', listRequest)) return
        listRequest.failed = true
        this.listRefreshFailed = true
        if (!listRequest.loaded) this.$notifyError(error)
      }).finally(() => {
        if (this.isListRequestCurrent('fetchVgpuProfiles', listRequest)) this.tabLoading = false
      })
    }
  }
}
</script>

<style scoped>
.gpu-profile-tab { display: grid; gap: 10px; min-width: 0; }
</style>
