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

export const consoleProfiles = ['almalinux', 'cloud-user', 'debian', 'fedora', 'rocky', 'sles', 'ubuntu', 'freebsd', 'netbsd', 'openbsd', 'omnios', 'solaris10', 'solaris11']

export function consoleDigest (template) {
  if (template?.hypervisor !== 'KVM' || template.passwordenabled || template.format === 'ISO') return ''
  return /^(?:[{]SHA-256[}])?([a-fA-F0-9]{64})$/.exec(template.checksum)?.[1] || ''
}

export function boundConsoleProfile (template) {
  const digest = consoleDigest(template)
  if (!digest) return ''
  return consoleProfiles.find(name => template.details?.consoleprofile === name + ':' + digest) || ''
}
