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

let catalogRequest

export function normalizeConfigurationSource (value) {
  return typeof value === 'string' ? value.replace(/\r\n?/g, '\n').trim() : ''
}

// Existing installations may retain the original Config descriptions.
const uploadDescriptions = {
  's3.singleupload.max.size': {
    legacy: 'The maximum size limit for S3 single part upload API(in GB). If it is set to 0, then it means always use multi-part upload to upload object to S3. If it is set to -1, then it means always use single-part upload to upload object to S3.',
    current: 'S3 single-part upload threshold in GiB. A negative value always uses single-part upload. Zero always uses multipart upload. For a positive threshold, only objects smaller than the threshold use single-part upload.'
  },
  'storage.max.volume.upload.size': {
    legacy: 'The maximum size for a uploaded volume(in GB).',
    current: 'Maximum size of an uploaded volume in GiB.'
  }
}

export function configurationText (record, field, locale, catalog) {
  const original = record[field]
  const source = normalizeConfigurationSource(original)
  const upload = uploadDescriptions[record.name]
  if (locale === 'en' && field === 'description' && upload?.legacy === source) return upload.current
  const fallback = source ? original : (field === 'displaytext' ? record.name : '')
  if (locale !== 'ko_KR' || !source || !catalog || !Object.prototype.hasOwnProperty.call(catalog, record.name)) {
    return fallback
  }

  const translations = catalog[record.name]?.[field]
  if (!Array.isArray(translations)) return fallback
  const entry = translations.find(translation => normalizeConfigurationSource(translation.enSource) === source)
  return normalizeConfigurationSource(entry?.ko) || fallback
}

export function loadKoreanConfigurationCatalog () {
  if (!catalogRequest) {
    catalogRequest = import(/* webpackChunkName: "configuration-ko" */ '@/locales/global-settings/ko_KR.json')
      .then(module => module.default)
      .catch(() => {
        catalogRequest = undefined
        return null
      })
  }
  return catalogRequest
}
