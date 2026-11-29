<template>
  <div class="migration-source-picker" :class="{ 'migration-source-picker--compact': compact }">
    <a-form-item :label="$t('label.source.credential.select')" :required="!optional">
      <div class="source-credential-picker-field">
        <a-select
          ref="picker"
          :value="value?.id"
          :aria-label="$t('label.source.credential.select')"
          :placeholder="$t('label.source.credential.placeholder')"
          :loading="loading"
          :disabled="disabled"
          :options="options"
          :allow-clear="optional"
          show-search
          option-filter-prop="label"
          @change="select" />
        <a-button v-if="compact && canRegister && !sameEndpoint" ref="register" :disabled="disabled" @click="editor = true">
          <template #icon><PlusOutlined /></template>
          {{ $t('label.source.credential.register') }}
        </a-button>
      </div>
    </a-form-item>
    <a-button v-if="!compact && canRegister && !sameEndpoint" ref="register" type="link" class="source-credential-register-link" :disabled="disabled" @click="editor = true">
      {{ $t('label.source.credential.register') }}
    </a-button>
    <a-alert v-if="error" show-icon type="error" :message="$t('error.fetching.data')" />
    <a-alert v-else-if="!loading && !profiles.length && !optional" show-icon type="info" :message="$t('label.source.credential.empty.active')" />
    <a-descriptions v-if="value && !compact" bordered :column="1" size="small">
      <a-descriptions-item :label="$t('label.migration.source.provider')">{{ $t('label.source.credential.provider.' + value.provider) }}</a-descriptions-item>
      <a-descriptions-item :label="$t('label.source.credential.address')">{{ value.provider === 'kvm' ? value.endpoint + ':' + value.sshport : value.endpoint }}</a-descriptions-item>
      <a-descriptions-item v-if="value.provider !== 'kvm'" :label="$t('label.source.credential.trust')">{{ $t('label.source.credential.' + value.trustmode) }}</a-descriptions-item>
      <a-descriptions-item :label="$t('label.source.credential.last.check')">{{ $t('label.source.credential.check.' + (value.checkstatus || 'Unchecked')) }}</a-descriptions-item>
    </a-descriptions>
    <MigrationSourceCredentialEditor
      v-if="editor"
      :provider="provider"
      :zone-id="zoneId"
      @cancel="closeEditor"
      @saved="saved" />
  </div>
</template>

<script>
import { PlusOutlined } from '@ant-design/icons-vue'
import { getAPI } from '@/api'
import MigrationSourceCredentialEditor from './MigrationSourceCredentialEditor.vue'

export default {
  name: 'MigrationSourceCredentialPicker',
  components: { MigrationSourceCredentialEditor, PlusOutlined },
  props: { provider: String, value: Object, zoneId: String, disabled: Boolean, optional: Boolean, sameEndpoint: String, compact: Boolean },
  emits: ['update:value'],
  data () { return { profiles: [], sequence: 0, loading: false, error: false, editor: false } },
  computed: {
    options () { return this.profiles.map(profile => ({ value: profile.id, label: profile.name })) },
    canRegister () {
      const apis = this.$store.getters.apis || {}
      return 'registerMigrationSourceCredential' in apis && 'testMigrationSourceCredential' in apis
    }
  },
  watch: {
    provider: {
      immediate: true,
      handler () { this.refresh() }
    }
  },
  beforeUnmount () { this.sequence++ },
  methods: {
    async refresh (focusId) {
      const sequence = ++this.sequence
      this.loading = true
      this.error = false
      try {
        const response = await getAPI('listMigrationSourceCredentials', { provider: this.provider, active: true, page: 1, pagesize: 500 })
        if (sequence !== this.sequence) return
        const records = response.listmigrationsourcecredentialsresponse?.migrationsourcecredential || []
        this.profiles = this.sameEndpoint ? records.filter(row => row.endpoint === this.sameEndpoint) : records
        if (focusId) this.select(focusId)
      } catch (_) {
        if (sequence === this.sequence) this.error = true
      } finally {
        if (sequence === this.sequence) this.loading = false
      }
    },
    select (id) { this.$emit('update:value', this.profiles.find(row => row.id === id)) },
    closeEditor () {
      this.editor = false
      this.$nextTick(() => this.$refs.register?.$el?.focus())
    },
    saved (record) { this.closeEditor(); this.refresh(record.id) }
  }
}
</script>

<style scoped>
.migration-source-picker { margin-block: 12px 16px; }
.migration-source-picker .ant-form-item { margin-bottom: 4px; }
.source-credential-register-link { padding-inline: 0; margin-bottom: 8px; }
.migration-source-picker--compact { margin: 0; }
.migration-source-picker--compact .source-credential-picker-field { display: grid; grid-template-columns: minmax(0, 1fr) auto; gap: 8px; }
.migration-source-picker--compact .ant-alert { margin-top: 8px; }
@media (max-width: 480px) {
  .migration-source-picker--compact .source-credential-picker-field { grid-template-columns: minmax(0, 1fr); }
  .migration-source-picker--compact .source-credential-picker-field > .ant-btn { justify-self: start; }
}
</style>
