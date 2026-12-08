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

const VM_OPERATIONS = Object.freeze({
  startVirtualMachine: 'start',
  stopVirtualMachine: 'stop',
  rebootVirtualMachine: 'reboot',
  destroyVirtualMachine: 'destroy',
  expungeVirtualMachine: 'expunge',
  restoreVirtualMachine: 'restore',
  recoverVirtualMachine: 'restore',
  scaleVirtualMachine: 'change_offering',
  changeServiceForVirtualMachine: 'change_offering',
  migrateVirtualMachine: 'migrate',
  migrateVirtualMachineWithVolume: 'migrate_storage',
  migrateVmStorageOnSameHost: 'migrate_storage',
  migrateVirtualMachineStorage: 'migrate_storage',
  createVMSnapshot: 'snapshot_disk',
  createSnapshotFromVMSnapshot: 'snapshot_disk',
  deleteVMSnapshot: 'snapshot_delete',
  revertToVMSnapshot: 'snapshot_revert',
  addNicToVirtualMachine: 'change_nic',
  removeNicFromVirtualMachine: 'change_nic',
  updateDefaultNicForVirtualMachine: 'change_nic',
  updateVmNic: 'change_nic',
  updateVmNicIp: 'change_nic',
  createNetwork: 'change_nic',
  addIpToNic: 'change_nic',
  removeIpFromNic: 'change_nic'
})

export function drVmOperationReason (resource, api) {
  const operation = VM_OPERATIONS[api]
  const restrictions = resource?.drvmoperationrestrictions
  const reason = restrictions?.[operation] || (operation === 'migrate_storage' && restrictions?.migrate)
  if (!reason) return ''
  return 'message.dr.vm.operation.' + reason.toLowerCase().replace(/_/g, '.')
}
