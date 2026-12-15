// Licensed to the Apache Software Foundation (ASF) under one or more
// contributor license agreements. See the NOTICE file distributed with this
// work for additional information regarding copyright ownership. The ASF
// licenses this file to you under the Apache License, Version 2.0 (the
// "License"); you may not use this file except in compliance with the License.
// You may obtain a copy at http://www.apache.org/licenses/LICENSE-2.0 .
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS, WITHOUT
// WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the
// License for the specific language governing permissions and limitations.

// Share the same presets between the resource pages and the VM backup tab.
const sizes = {
  assignVirtualMachineToBackupOffering: 'md',
  removeVirtualMachineFromBackupOffering: 'md',
  createBackup: 'md',
  restoreBackup: 'md',
  restoreVolumeFromBackupAndAttachToVM: 'md',
  createVMFromBackup: 'xl',
  deleteBackup: 'md',
  cancelBackup: 'md',
  cancelBackupStagingJob: 'md',
  updateBackupJobBandwidth: 'md',
  finishBackupChain: 'md',
  createBackupSchedule: 'lg',
  deleteBackupSchedule: 'md',
  createBackupOffering: 'md',
  importBackupOffering: 'md',
  updateBackupOffering: 'md',
  cloneBackupOffering: 'md',
  deleteBackupOffering: 'md',
  addBackupRepository: 'md',
  updateBackupRepository: 'md',
  deleteBackupRepository: 'md',
  getBackupImageInfo: 'xl',
  getBackupStagingInfo: 'xl'
}

export const backupDialogSize = api => sizes[api] || ''
