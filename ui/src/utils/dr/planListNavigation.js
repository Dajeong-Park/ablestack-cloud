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

export const DR_PLAN_FILTER_KEYS = Object.freeze(['direction', 'enginetype', 'sourcesiteid', 'targetsiteid'])

export function drPlanListQuery (query = {}) {
  const result = {}
  const page = Number(query.page)
  const pageSize = Number(query.pagesize)
  if (Number.isSafeInteger(page) && page > 1) result.page = String(page)
  if (Number.isSafeInteger(pageSize) && pageSize > 0 && pageSize <= 200) result.pagesize = String(pageSize)
  for (const key of ['q', 'state', ...DR_PLAN_FILTER_KEYS]) {
    if (typeof query[key] === 'string' && query[key].trim()) result[key] = query[key].trim()
  }
  return result
}

// List results use the API's target-ready order, including points with no ready time.
export function latestSelectableDrRestorePoint (points = []) {
  const latest = points.find(point => point.targetreadyat)
  return latest?.id && latest.sourcesnapshotref ? latest : null
}
