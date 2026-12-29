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

import { boundConsoleProfile, consoleDigest } from '@/utils/consoleProfile'

const digest = 'a'.repeat(64)
const image = { name: 'Ubuntu', hypervisor: 'KVM', checksum: digest, details: { consoleprofile: 'ubuntu:' + digest } }

test.each([digest, '{SHA-256}' + digest])('accepts a verified profile for %s', checksum => {
  expect(consoleDigest({ ...image, checksum })).toBe(digest)
  expect(boundConsoleProfile({ ...image, checksum })).toBe('ubuntu')
})

test.each([{}, { consoleprofile: 'off' }, { consoleprofile: 'ubuntu:stale:' + digest },
  { consoleprofile: 'unknown:' + digest }, { consoleprofile: 'ubuntu:' + 'b'.repeat(64) }])('never infers support from the template name %j', details => {
  expect(boundConsoleProfile({ ...image, details })).toBe('')
})

test.each([{ passwordenabled: true }, { hypervisor: 'VMware' }, { format: 'ISO' }, { checksum: '' }, { checksum: 'x'.repeat(64) }])('excludes unsupported images %j', changes => {
  expect(boundConsoleProfile({ ...image, ...changes })).toBe('')
})
