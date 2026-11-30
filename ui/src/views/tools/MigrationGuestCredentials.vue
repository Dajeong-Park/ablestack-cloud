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
  <section class="migration-guest-credentials">
    <h4>{{ $t('label.migration.source.guest.credentials') }}</h4>
    <p>{{ $t(optional ? 'message.migration.source.guest.optional' : 'message.migration.source.guest.credentials') }}</p>
    <a-form-item :label="$t('label.username')" :required="!optional">
      <a-input v-model:value="username" autocomplete="off" />
    </a-form-item>
    <a-form-item :label="$t('label.password')" :required="!optional">
      <a-input-password v-model:value="password" autocomplete="new-password" />
    </a-form-item>
    <template v-if="nutanix">
      <a-form-item :label="$t('label.os')" :required="!optional">
        <a-select v-model:value="os">
          <a-select-option value="linux">Linux (SSH)</a-select-option>
          <a-select-option value="windows">Windows (WinRM)</a-select-option>
        </a-select>
      </a-form-item>
      <a-form-item :label="$t('label.migration.source.guest.host')" :required="!optional">
        <a-input v-model:value="host" autocomplete="off" />
      </a-form-item>
      <a-form-item v-if="os === 'linux'" class="migration-guest-fingerprint" :label="$t('label.migration.source.guest.ssh.fingerprint')" :required="!optional">
        <a-input v-model:value="fingerprint" autocomplete="off" :maxlength="64" />
      </a-form-item>
    </template>
    <a-alert v-if="invalid" type="error" show-icon :message="$t('message.migration.source.guest.invalid')" />
  </section>
</template>

<script>
export default {
  name: 'MigrationGuestCredentials',
  props: {
    nutanix: { type: Boolean, default: false },
    optional: { type: Boolean, default: false }
  },
  data () {
    return {
      username: '',
      password: '',
      os: undefined,
      host: '',
      fingerprint: '',
      invalid: false
    }
  },
  methods: {
    reset () {
      Object.assign(this.$data, this.$options.data())
    },
    parameters () {
      const username = this.username.trim()
      const host = this.host.trim()
      const fingerprint = this.fingerprint.trim().toLowerCase()
      this.invalid = false
      if (this.optional && !username && !this.password && (!this.nutanix || (!this.os && !host && !fingerprint))) {
        return {}
      }
      this.invalid = !username || !this.password.trim() || (this.nutanix && (
        !this.os || !/^[a-z0-9][a-z0-9.-]{0,252}$/i.test(host) || (this.os === 'linux' && !/^[0-9a-f]{64}$/.test(fingerprint))
      ))
      if (this.invalid) return null
      const credentials = { sourceguestusername: username, sourceguestpassword: this.password }
      if (this.nutanix) {
        credentials.sourceguestos = this.os
        credentials.sourceguesthost = host
        if (this.os === 'linux') credentials.sourceguesthostkeysha256 = fingerprint
      }
      return credentials
    }
  }
}
</script>
