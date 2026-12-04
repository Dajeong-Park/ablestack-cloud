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
  <span v-if="inline && status" class="rack-host-led-inline">
    <span aria-hidden="true" class="rack-host-led-dot" :class="`is-${status}`"></span>
    {{ statusLabel }}
  </span>
  <a-tooltip v-else-if="status" :title="tooltip" :trigger="['hover', 'focus']">
    <span class="rack-host-led" role="img" tabindex="0" :aria-label="tooltip" :data-host-status="status" :style="{ '--rack-led-delay': normalBlinkDelay }">
      <span aria-hidden="true" class="rack-host-led-dot" :class="`is-${status}`"></span>
    </span>
  </a-tooltip>
</template>

<script setup>
/* global defineProps */
import { computed, getCurrentInstance, inject } from 'vue'
import { rackHostStatusesKey } from '../rackHostStatus'

const props = defineProps({
  hostId: { type: String, required: true },
  inline: { type: Boolean, default: false }
})

const { statuses } = inject(rackHostStatusesKey)
const { proxy } = getCurrentInstance()
const entry = computed(() => statuses.get(props.hostId))
const status = computed(() => entry.value?.kind)
const normalBlinkDelay = computed(() => {
  // Use a stable phase per host, including after a status change or a rerender.
  let hash = 0
  for (const character of props.hostId) {
    hash = (Math.imul(hash, 31) + character.charCodeAt(0)) >>> 0
  }
  return `${-(hash % 3000)}ms`
})
const statusLabel = computed(() => proxy.$t(`rackDiagram.hostStatus.${status.value}`))
const tooltip = computed(() => {
  const { state, resourcestate } = entry.value || {}
  return state || resourcestate
    ? `${statusLabel.value} · ${state || '–'} / ${resourcestate || '–'}`
    : statusLabel.value
})
</script>

<style scoped>
.rack-host-led {
  position: absolute;
  top: 50%;
  right: 25px;
  transform: translateY(-50%);
  z-index: 4;
  display: grid;
  place-items: center;
  width: 24px;
  height: 24px;
  border-radius: 50%;
}

.rack-host-led:focus-visible {
  outline: 2px solid var(--ui-link, #1677ff);
  outline-offset: 1px;
}

.rack-host-led-inline {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}

.rack-host-led-dot {
  --led-color: #708197;
  box-sizing: border-box;
  width: 10px;
  height: 10px;
  flex: none;
  border: 1px solid var(--led-color);
  border-radius: 50%;
  background-color: var(--led-color);
  box-shadow: 0 0 0 2px color-mix(in srgb, var(--led-color) 18%, transparent);
}

.rack-host-led-inline .rack-host-led-dot {
  width: 7px;
  height: 7px;
  box-shadow: none;
}

.rack-host-led-dot.is-normal { --led-color: #199957; }
.rack-host-led-dot.is-maintenance,
.rack-host-led-dot.is-preparing,
.rack-host-led-dot.is-degraded { --led-color: #c99108; }
.rack-host-led-dot.is-connecting { --led-color: #3084e7; }
.rack-host-led-dot.is-error,
.rack-host-led-dot.is-disconnected { --led-color: #e0444c; }

.rack-host-led-dot.is-unknown,
.rack-host-led-dot.is-unavailable {
  background-color: transparent;
  box-shadow: none;
}

.rack-host-led .is-normal {
  animation: rack-host-led-normal-blink 3s steps(1, end) var(--rack-led-delay) infinite;
}

.rack-host-led .is-preparing { --rack-led-blink-period: 2s; }
.rack-host-led .is-error { --rack-led-blink-period: 1s; }

.rack-host-led .is-preparing,
.rack-host-led .is-connecting,
.rack-host-led .is-disconnected,
.rack-host-led .is-error {
  animation: rack-host-led-blink var(--rack-led-blink-period, 1.5s) steps(1, end) infinite;
}

@keyframes rack-host-led-normal-blink {
  0%, 100% { opacity: 1; }
  85% { opacity: 0.25; }
}

@keyframes rack-host-led-blink {
  50% { opacity: 0.35; }
}

@media (prefers-reduced-motion: reduce) {
  .rack-host-led .rack-host-led-dot { animation: none; }
}
</style>
