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

const VOLUME_OPERATIONS = Object.freeze({
  attachVolume: 'attach',
  detachVolume: 'detach',
  destroyVolume: 'destroy',
  deleteVolume: 'expunge',
  resizeVolume: 'resize',
  changeOfferingForVolume: 'resize',
  migrateVolume: 'migrate',
  createSnapshot: 'snapshot',
  deleteSnapshot: 'snapshot_delete',
  forceDeleteSnapshot: 'snapshot_force_delete',
  createSnapshotPolicy: 'snapshot_policy',
  resumeSnapshotPolicy: 'snapshot_policy',
  revertSnapshot: 'revert'
})

export function drVolumeOperationReason (resource, api) {
  const reason = resource?.drvolumeoperationrestrictions?.[VOLUME_OPERATIONS[api]]
  return reason ? 'message.dr.volume.operation.' + reason.toLowerCase().replace(/_/g, '.') : ''
}
