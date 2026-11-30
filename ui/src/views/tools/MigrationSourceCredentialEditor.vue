<!--
  Licensed to the Apache Software Foundation (ASF) under one
  or more contributor license agreements.  See the NOTICE file
  distributed with this work for additional information
  regarding copyright ownership.  The ASF licenses this file
  to you under the Apache License, Version 2.0 (the
  "License"); you may not use this file except in compliance
  with the License.  You may obtain a copy of the License at

  http://www.apache.org/licenses/LICENSE-2.0

  Unless required by applicable law or agreed to in writing,
  software distributed under the License is distributed on an
  "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
  KIND, either express or implied.  See the License for the
  specific language governing permissions and limitations
  under the License.
-->

<template>
  <MoldDialog
    size="md"
    :title="$t(record ? 'label.source.credential.edit' : 'label.source.credential.register')"
    class="migration-source-credential-editor"
    focus-guard
    initial-focus="#migration-source-credential-name"
    :keyboard="!pending"
    :closable="!pending"
    @cancel="close">
    <a-form layout="vertical" autocomplete="off" class="source-credential-fields" @finish="verify">
      <div class="source-credential-grid">
        <a-form-item :label="$t('label.migration.source.provider')" html-for="migration-source-credential-provider" required>
          <a-select id="migration-source-credential-provider" v-model:value="form.provider" :options="providerOptions" :disabled="!!record || !!provider || pending" />
        </a-form-item>
        <a-form-item :label="$t('label.name')" html-for="migration-source-credential-name" required>
          <a-input id="migration-source-credential-name" v-model:value="form.name" :maxlength="80" :disabled="pending" />
        </a-form-item>
      </div>
      <a-form-item :label="$t(isKvm ? 'label.hostname' : 'label.source.credential.https')" html-for="migration-source-credential-endpoint" required>
        <a-input id="migration-source-credential-endpoint" v-model:value="form.endpoint" :placeholder="endpointExample" :disabled="pending" />
      </a-form-item>
      <div v-if="isKvm || form.provider === 'nutanix'" class="source-credential-grid">
        <a-form-item v-if="isKvm" :label="$t('label.source.credential.sshport')" html-for="migration-source-credential-port" required>
          <a-input-number id="migration-source-credential-port" v-model:value="form.sshPort" :min="1" :max="65535" :disabled="pending" />
        </a-form-item>
        <a-form-item v-else :label="$t('label.source.credential.prismtype')" html-for="migration-source-credential-prism">
          <a-select
            id="migration-source-credential-prism"
            v-model:value="form.prismType"
            :disabled="pending"
            :options="[{ value: 'central', label: 'Prism Central' }, { value: 'element', label: 'Prism Element' }]" />
        </a-form-item>
        <a-form-item v-if="isKvm" :label="$t('label.source.credential.fingerprint')" html-for="migration-source-credential-trust">
          <a-input
            id="migration-source-credential-trust"
            v-model:value="form.trust"
            :placeholder="record?.trustmode === 'ssh-fingerprint' ? $t('label.source.credential.fingerprint.keep') : 'SHA256:…'"
            :disabled="pending || form.clearHostKey" />
          <a-checkbox v-if="record?.trustmode === 'ssh-fingerprint'" v-model:checked="form.clearHostKey" :disabled="pending">
            {{ $t('label.source.credential.fingerprint.clear') }}
          </a-checkbox>
        </a-form-item>
        <a-form-item v-else :label="$t('label.source.api')">
          <a-input value="v3" readonly />
        </a-form-item>
      </div>
      <div class="source-credential-grid">
        <a-form-item :label="$t('label.username')" html-for="migration-source-credential-user" required>
          <a-input id="migration-source-credential-user" v-model:value="form.username" :maxlength="128" :disabled="pending" />
        </a-form-item>
        <a-form-item :label="$t('label.password')" html-for="migration-source-credential-password" :required="!record">
          <a-input-password
            id="migration-source-credential-password"
            v-model:value="form.password"
            autocomplete="new-password"
            :placeholder="record ? $t('label.source.credential.password.keep') : ''"
:disabled="pending" />
        </a-form-item>
      </div>
      <div v-if="!isKvm" class="source-credential-grid">
        <a-form-item v-if="form.provider === 'vmware'" :label="$t('label.vmware.datacenter')" html-for="migration-source-credential-datacenter">
          <a-input id="migration-source-credential-datacenter" v-model:value="form.datacenter" :disabled="pending" />
        </a-form-item>
        <a-form-item :label="$t('label.source.credential.trust')" html-for="migration-source-credential-trust-mode">
          <a-select id="migration-source-credential-trust-mode" v-model:value="form.trustMode" :disabled="pending" :options="trustOptions" />
        </a-form-item>
      </div>
      <a-form-item
        v-if="!isKvm && form.trustMode === 'approved-ca'"
        :label="$t('label.source.credential.ca')"
        html-for="migration-source-credential-ca"
        :required="record?.trustmode !== 'approved-ca'">
        <a-textarea id="migration-source-credential-ca" v-model:value="form.trust" :rows="3" :disabled="pending" />
      </a-form-item>
      <div class="source-credential-check">
        <a-button :loading="checking" :disabled="!ready || pending" @click="verify">{{ $t('label.source.credential.check') }}</a-button>
        <span v-if="checked" role="status" :class="checked === 'Verified' ? 'source-credential-success' : 'source-credential-error'">
          {{ $t('label.source.credential.check.' + checked) }}
        </span>
      </div>
    </a-form>
    <template #footer>
      <a-button :disabled="pending" @click="close">{{ $t('label.cancel') }}</a-button>
      <a-button type="primary" :loading="saving" :disabled="checked !== 'Verified' || pending" @click="save">
        {{ $t(record ? 'label.save' : 'label.source.credential.create') }}
      </a-button>
    </template>
  </MoldDialog>
</template>

<script>
import { postAPI } from '@/api'
import MoldDialog from '@/components/view/MoldDialog.vue'

export default {
  name: 'MigrationSourceCredentialEditor',
  components: { MoldDialog },
  props: {
    record: Object,
    provider: String,
    preferredProvider: String,
    zoneId: String
  },
  emits: ['cancel', 'saved'],
  data () {
    const record = this.record
    return {
      form: {
        provider: record?.provider || this.provider || this.preferredProvider || 'vmware',
        name: record?.name || '',
        endpoint: record?.endpoint || '',
        username: record?.username || '',
        password: '',
        datacenter: record?.datacenter || '',
        sshPort: record?.sshport || 22,
        prismType: record?.prismtype || 'central',
        trustMode: record?.trustmode || 'system',
        trust: '',
        clearHostKey: false
      },
      checking: false,
      saving: false,
      checked: ''
    }
  },
  computed: {
    isKvm () { return this.form.provider === 'kvm' },
    pending () { return this.checking || this.saving },
    ready () {
      const form = this.form
      const trusted = this.isKvm || form.trustMode !== 'approved-ca' || !!(form.trust.trim() || this.record?.trustmode === 'approved-ca')
      return !!(form.name.trim() && form.endpoint.trim() && form.username.trim() && (form.password || this.record) && trusted)
    },
    providerOptions () {
      return ['vmware', 'nutanix', 'kvm'].map(value => ({ value, label: this.$t('label.source.credential.provider.' + value) }))
    },
    trustOptions () {
      return ['system', 'approved-ca', 'insecure'].map(value => ({ value, label: this.$t('label.source.credential.' + value) }))
    },
    endpointExample () {
      return { vmware: 'https://vcenter.example.test', nutanix: 'https://prism.example.test:9440', kvm: 'kvm.example.test' }[this.form.provider]
    }
  },
  watch: {
    form: { deep: true, handler () { this.checked = '' } },
    'form.provider' () { this.form.trust = '' }
  },
  methods: {
    parameters () {
      const form = this.form
      const record = this.record
      const trust = form.clearHostKey ? '' : form.trust.trim()
      const submitTrust = form.clearHostKey || (trust && (this.isKvm || form.trustMode === 'approved-ca'))
      return {
        ...(record ? { id: record.id, revision: record.revision } : {}),
        ...(this.zoneId ? { zoneid: this.zoneId } : {}),
        name: form.name.trim(),
        provider: form.provider,
        endpoint: form.endpoint.trim(),
        username: form.username.trim(),
        ...(form.password ? { password: form.password } : {}),
        ...(form.provider === 'vmware' ? { datacenter: form.datacenter.trim() } : {}),
        ...(form.provider === 'nutanix' ? { prismtype: form.prismType } : {}),
        ...(this.isKvm ? { sshport: form.sshPort } : { trustmode: form.trustMode }),
        ...(submitTrust ? { trust } : {})
      }
    },
    async verify () {
      if (!this.ready || this.pending) return
      this.checked = ''
      this.checking = true
      try {
        const response = await postAPI('testMigrationSourceCredential', this.parameters())
        this.checked = response.testmigrationsourcecredentialresponse?.migrationsourcecredential?.checkstatus || 'ConnectionFailed'
      } catch (error) {
        this.checked = 'ConnectionFailed'
        this.$notifyError(error)
      } finally {
        this.checking = false
      }
    },
    async save () {
      if (this.checked !== 'Verified' || this.pending) return
      const api = this.record ? 'updateMigrationSourceCredential' : 'registerMigrationSourceCredential'
      this.saving = true
      try {
        const response = await postAPI(api, this.parameters())
        this.form.password = ''
        this.form.trust = ''
        this.$emit('saved', response[api.toLowerCase() + 'response'].migrationsourcecredential)
      } catch (error) {
        this.checked = ''
        this.$notifyError(error)
      } finally {
        this.saving = false
      }
    },
    close () {
      if (this.pending) return
      this.form.password = ''
      this.form.trust = ''
      this.$emit('cancel')
    }
  }
}
</script>

<style>
.source-credential-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 16px; }
.source-credential-grid .ant-input-number { width: 100%; }
.source-credential-fields .ant-form-item { margin-block-end: 16px; }
.source-credential-check { display: flex; gap: 12px; align-items: center; flex-wrap: wrap; }
.source-credential-success { color: var(--ui-success-text); }
.source-credential-error { color: var(--ui-error-text); }
@media (max-width: 600px) { .source-credential-grid { grid-template-columns: 1fr; gap: 0; } }
</style>
