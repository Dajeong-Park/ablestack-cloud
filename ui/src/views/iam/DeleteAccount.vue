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
  <a-form
    class="form"
    :ref="formRef"
    :model="form"
    :rules="rules"
    layout="vertical"
    @finish="handleSubmit"
    v-ctrl-enter="handleSubmit"
   >
    <div style="margin-bottom: 10px">
      <a-alert type="warning">
        <template #message>
          <div v-html="$t('message.delete.account.warning')"></div>
        </template>
    </a-alert>
    </div>
    <div style="margin-bottom: 10px">
      <a-alert>
        <template #message>
          <div v-html="$t('message.delete.account.confirm')"></div>
        </template>
      </a-alert>
    </div>
    <a-form-item name="name" ref="name">
      <a-input
        v-model:value="form.name"
        :placeholder="$t('label.enter.account.name')"
        style="width: 100%"/>
    </a-form-item>
    <p v-if="error" class="error">{{ error }}</p>
    <MoldDialogActions>
      <a-button @click="closeModal">{{ $t('label.cancel') }}</a-button>
      <a-button type="primary" ref="submit" @click="handleSubmit">{{ $t('label.ok') }}</a-button>
    </MoldDialogActions>
  </a-form>
</template>

<script>
import MoldDialogActions from '@/components/view/MoldDialogActions'
import { ref, reactive } from 'vue'
import { postAPI } from '@/api'

export default {
  components: { MoldDialogActions },
  name: 'DeleteAccount',
  props: {
    resource: {
      type: Object,
      required: true
    }
  },
  data () {
    return {
      error: '',
      isDeleting: false
    }
  },
  created () {
    this.initForm()
  },
  methods: {
    initForm () {
      this.formRef = ref()
      this.form = reactive({})
      this.rules = reactive({
        name: [{ required: true, message: this.$t('label.required') }]
      })
    },
    closeModal () {
      this.$emit('close-action')
    },
    handleSubmit (e) {
      if (e && typeof e.preventDefault === 'function') {
        e.preventDefault()
      }
      if (this.isDeleting) return // Prevent double submission
      this.formRef.value.validate().then(() => {
        if (this.form.name !== this.resource.name) {
          this.error = `${this.$t('message.error.account.delete.name.mismatch')}`
          return
        }
        if (this.hasActiveResources) {
          return
        }
        this.error = ''
        this.isDeleting = true
        // Capture references and translated strings before closing the modal unmounts this component
        const accountId = this.resource.id
        const accountName = this.resource.name
        const router = this.$router
        const currentPath = this.$route ? this.$route.path : ''
        const pollJob = this.$pollJob.bind(this)
        const notifyError = this.$notifyError.bind(this)
        const title = this.$t('label.action.delete.account')
        const successMessage = `${this.$t('message.delete.account.success')} - ${accountName}`
        const errorMessage = `${this.$t('message.delete.account.failed')} - ${accountName}`
        const loadingMessage = `${this.$t('message.delete.account.processing')} - ${accountName}`
        const catchMessage = this.$t('error.fetching.async.job.result')

        const executeDelete = () => {
          return postAPI('deleteAccount', {
            id: accountId
          }).then(response => {
            pollJob({
              jobId: response.deleteaccountresponse.jobid,
              title,
              description: accountId,
              successMessage,
              errorMessage,
              loadingMessage,
              catchMessage
            })
          }).catch(error => {
            notifyError(error)
            this.isDeleting = false
          })
        }

        // Close the modal first
        this.closeModal()
        if (router && currentPath !== '/account') {
          // Immediately navigate to the accounts page to avoid "unable to find account" errors
          router.push({ path: '/account' })
            .then(() => executeDelete())
            .catch(err => {
              console.error('Navigation failed:', err)
              executeDelete()
            })
        } else {
          executeDelete()
        }
      }).catch((error) => {
        if (error && error.errorFields && error.errorFields.length > 0 && this.formRef && this.formRef.value) {
          this.formRef.value.scrollToField(error.errorFields[0].name)
        }
      })
    }
  }
}
</script>

<style lang="scss" scoped>
.form {
  width: 80vw;
  @media (min-width: 500px) {
    width: 400px;
  }
}
.actions {
  display: flex;
  justify-content: flex-end;
  margin-top: 20px;
  button {
    &:not(:last-child) {
      margin-right: 10px;
    }
  }
}
.error {
  color: red;
  margin-top: 10px;
}
</style>
