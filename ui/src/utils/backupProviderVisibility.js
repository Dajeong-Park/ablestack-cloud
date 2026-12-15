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

import { isKbossBackupProvider } from '@/utils/ablestackBackupPolicy'

export const backupRepositoryProviders = ['nas', 'bx', 'ablestack-nas']

export const configuredBackupProviders = (getters, zoneId) => {
  const zones = getters?.features?.backupProvidersByZone || {}
  return [...new Set(zoneId ? zones[zoneId] || [] : Object.values(zones).flat())]
}

export const hasConfiguredBackupProvider = (getters, providers, zoneId) =>
  configuredBackupProviders(getters, zoneId).some(provider => providers.includes(provider))

export const backupMenuVisible = (name, getters) =>
  name !== 'backuprepository' || hasConfiguredBackupProvider(getters, backupRepositoryProviders)

// listBackupProviders lists installed plugins, including plugins that are not configured.
// The Zone API also checks the effective backup.framework.enabled setting.
export async function loadBackupProvidersByZone (discover, apis, zones) {
  if (!Object.prototype.hasOwnProperty.call(apis || {}, 'listBackupProvidersForZone')) return undefined
  const entries = await Promise.all((zones || []).map(async zone => {
    const response = await discover(apis, 'listBackupProvidersForZone', { zoneid: zone.id })
    const body = response?.listbackupprovidersforzoneresponse
    const providers = !body?.errorcode && Array.isArray(body?.providers) ? body.providers : []
    return [zone.id, [...new Set(providers.map(provider => String(provider.name || '').trim().toLowerCase()).filter(Boolean))]]
  }))
  return Object.fromEntries(entries)
}

export function backupColumnVisible (column, getters, route, rows = []) {
  const key = typeof column === 'string' ? column : column.key || column.field || column.dataIndex
  if (route?.meta?.name !== 'backup' || !['compressionstatus', 'validationstatus'].includes(key)) return true
  if (getters?.features?.backupProvidersByZone !== undefined) {
    return hasConfiguredBackupProvider(getters, ['kboss'], route.query?.zoneid)
  }
  // Users without provider-discovery permission can still view their own KBOSS backups.
  return rows.some(isKbossBackupProvider)
}
