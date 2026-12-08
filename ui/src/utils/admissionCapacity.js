// Licensed to the Apache Software Foundation (ASF) under one
// or more contributor license agreements. See the NOTICE file
// distributed with this work for additional information
// regarding copyright ownership. The ASF licenses this file
// to you under the Apache License, Version 2.0 (the
// "License"); you may not use this file except in compliance
// with the License. You may obtain a copy of the License at
//
//   http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing,
// software distributed under the License is distributed on an
// "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
// KIND, either express or implied. See the License for the
// specific language governing permissions and limitations
// under the License.

export function admissionCapacityError (description, translate) {
  if (typeof description !== 'string') return null
  const token = description.match(/CAPACITY_ADMISSION_(?:STORAGE_)?(SAMPLE_(?:STALE|MISSING|UNSUPPORTED)|HOST_UNAVAILABLE|CPU_INCOMPATIBLE|BACKEND_SPACE_UNAVAILABLE|(?:HOST|CLUSTER)_(?:CPU_MHZ|MEMORY_BYTES)|POOL_STORAGE_BYTES)\b/)
  if (!token) return null
  const groups = {
    SAMPLE_STALE: 'sample',
    SAMPLE_MISSING: 'sample',
    SAMPLE_UNSUPPORTED: 'unsupported',
    HOST_UNAVAILABLE: 'host',
    CPU_INCOMPATIBLE: 'host',
    BACKEND_SPACE_UNAVAILABLE: 'backend'
  }
  const kind = groups[token[1]] || 'limit'
  const reason = translate('message.capacity.admission.' + kind)
  const amounts = description.match(/required (\d+), available (\d+)/)
  if (!amounts) return reason
  const unit = token[1].endsWith('CPU_MHZ') ? 'MHz' : 'B'
  return reason + ' ' + translate('message.capacity.admission.amounts', {
    required: amounts[1] + ' ' + unit,
    available: amounts[2] + ' ' + unit
  })
}
