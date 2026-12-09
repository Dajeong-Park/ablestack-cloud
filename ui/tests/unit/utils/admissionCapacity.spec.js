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

import { admissionCapacityError } from '@/utils/admissionCapacity'

const t = (key, params) => params ? [key, params.required, params.available].join(' ') : key

describe('admissionCapacityError', () => {
  it('distinguishes unavailable measurements from known backend shortage', () => {
    expect(admissionCapacityError('start failed: CAPACITY_ADMISSION_SAMPLE_STALE', t)).toBe('message.capacity.admission.sample')
    expect(admissionCapacityError('CAPACITY_ADMISSION_BACKEND_SPACE_UNAVAILABLE', t)).toBe('message.capacity.admission.backend')
  })

  it('shows request and available capacity in the decision unit', () => {
    expect(admissionCapacityError('CAPACITY_ADMISSION_HOST_CPU_MHZ: required 4000, available 1200', t))
      .toContain('4000 MHz 1200 MHz')
    expect(admissionCapacityError('CAPACITY_ADMISSION_POOL_STORAGE_BYTES: required 4000, available 1200', t))
      .toContain('4000 B 1200 B')
  })

  it('preserves other errors for the existing handler', () => {
    expect(admissionCapacityError('Account resource limit exceeded', t)).toBeNull()
    expect(admissionCapacityError({ message: 'other' }, t)).toBeNull()
  })
})
