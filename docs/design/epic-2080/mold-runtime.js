// Licensed to the Apache Software Foundation (ASF) under one
// or more contributor license agreements.  See the NOTICE file
// distributed with this work for additional information
// regarding copyright ownership.  The ASF licenses this file
// to you under the Apache License, Version 2.0 (the
// "License"); you may not use this file except in compliance with
// the License.  You may obtain a copy of the License at
//
//   http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing,
// software distributed under the License is distributed on an
// "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
// KIND, either express or implied.  See the License for the
// specific language governing permissions and limitations
// under the License.

import { createApp, h, render } from 'vue'
import { BellOutlined, ScheduleOutlined } from '@ant-design/icons-vue'
import Alert from 'ant-design-vue/es/alert'
import Badge from 'ant-design-vue/es/badge'
import Button from 'ant-design-vue/es/button'
import Input from 'ant-design-vue/es/input'
import InputNumber from 'ant-design-vue/es/input-number'
import Modal from 'ant-design-vue/es/modal'
import Progress from 'ant-design-vue/es/progress'
import Radio from 'ant-design-vue/es/radio'
import Select from 'ant-design-vue/es/select'
import Switch from 'ant-design-vue/es/switch'
import Table from 'ant-design-vue/es/table'
import MoldDialog from '@/components/view/MoldDialog.vue'

import './mold-theme.less'
import '@/style/components/view/mold-list-table.css'
import '@/style/components/view/list-status.css'

const previewApp = createApp({ render: () => null })
previewApp.component('a-modal', Modal)
previewApp.component('a-button', Button)
previewApp.mount(document.createElement('div'))

const preference = window.matchMedia('(prefers-color-scheme: dark)')
const syncTheme = () => document.body.classList.toggle('dark-mode', preference.matches)
syncTheme()
preference.addEventListener('change', syncTheme)

window.epic2080Mold = {
  Alert, Badge, BellOutlined, Button, ScheduleOutlined, Input, InputNumber, MoldDialog, Progress, Radio, Select, Switch, Table, h,
  mount(view, node) {
    if (view) view.appContext = previewApp._context
    render(view, node)
  }
}
