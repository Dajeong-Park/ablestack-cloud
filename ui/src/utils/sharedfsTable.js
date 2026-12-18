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

const actionKeys = new Set(['action', 'actions', 'details', 'detail', 'view'])
export const sharedfsPageSizeOptions = ['10', '20', '50', '100', '200']

export function sharedfsTableColumns (columns) {
  return columns.map((column, index) => {
    const leading = index === 0
    const action = index === columns.length - 1 && actionKeys.has(column.key || column.dataIndex)
    const classes = [column.className, leading && 'sharedfs-table-leading-cell'].filter(Boolean).join(' ')
    return {
      ...column,
      fixed: leading ? 'left' : action ? 'right' : undefined,
      width: leading ? Math.min(Number(column.width) || 200, 260) : column.width || (action ? 180 : 160),
      ...(leading ? { ellipsis: true } : {}),
      className: classes
    }
  })
}

export function sharedfsTableScroll (columns, scroll = {}) {
  const width = columns.reduce((total, column) => total + (Number(column.width) || 160), 0)
  return { ...scroll, x: Math.max(Number(scroll.x) || 0, width) }
}

export function sharedfsPaginationProps (translate) {
  return {
    size: 'small',
    hideOnSinglePage: false,
    showSizeChanger: true,
    showQuickJumper: true,
    pageSizeOptions: sharedfsPageSizeOptions,
    showTotal: (total, range) => translate('message.detail.tab.total', [total, range[0], range[1]]),
    buildOptionText: ({ value }) => value + ' / ' + translate('label.page')
  }
}

export function sharedfsTablePagination (pagination, translate) {
  if (pagination === false) return false
  const { pageSize, ...options } = pagination || {}
  return {
    ...options,
    defaultPageSize: pageSize || 10,
    ...sharedfsPaginationProps(translate),
    hideOnSinglePage: options.hideOnSinglePage === true,
    // Keep explicitly controlled/server pagination possible; callers with an
    // external server pager pass false and are never paged a second time.
    ...(options.current !== undefined && pageSize ? { pageSize } : {})
  }
}
