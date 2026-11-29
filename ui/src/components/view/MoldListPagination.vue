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
  <a-pagination
    class="row-element"
    style="margin-top: 10px"
    size="small"
    :current="total === 0 && !loading ? 1 : page"
    :page-size="pageSize"
    :total="total"
    :show-total="showTotal"
    :page-size-options="pageSizeOptions"
    show-size-changer
    :show-quick-jumper="total > 0"
    @change="(current, size) => $emit('change', current, size)"
    @show-size-change="(current, size) => $emit('show-size-change', current, size)">
    <template #buildOptionText="option">
      <span>{{ option.value }} / {{ $t('label.page') }}</span>
    </template>
  </a-pagination>
</template>

<script>
export default {
  name: 'MoldListPagination',
  props: {
    page: { type: Number, required: true },
    pageSize: { type: Number, required: true },
    total: { type: Number, required: true },
    loading: Boolean
  },
  emits: ['change', 'show-size-change'],
  computed: {
    pageSizeOptions () {
      const sizes = [20, 50, 100, 200, this.$store.getters.defaultListViewPageSize]
      if (this.$store.getters.device !== 'desktop') sizes.unshift(10)
      return [...new Set(sizes)].sort((a, b) => a - b).map(String)
    }
  },
  methods: {
    showTotal (total) {
      const first = Math.min(total, 1 + (this.page - 1) * this.pageSize)
      const last = Math.min(total, this.page * this.pageSize)
      if (this.$localStorage.get('LOCALE') === 'ko_KR') {
        return `${this.$t('label.total')} ${total} ${this.$t('label.items')} ${this.$t('label.of')} ${first}-${last} ${this.$t('label.showing')}`
      }
      return `${this.$t('label.showing')} ${first}-${last} ${this.$t('label.of')} ${total} ${this.$t('label.items')}`
    }
  }
}
</script>
