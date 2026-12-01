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

const assert = require('node:assert/strict')
const { chromium } = require(process.env.DR_PLAYWRIGHT_MODULE || 'playwright')
const [base, role] = process.argv.slice(2)
const browserArgs = ['--disable-dev-shm-usage', '--disable-gpu']

async function verifyMoldMenu () {
  assert.ok(['target', 'source-relay'].includes(role))
  assert.ok(process.env.DR_MOLD_PW)
  const browser = await chromium.launch({ args: browserArgs })
  try {
    const page = await browser.newPage({ viewport: { width: 1450, height: 960 }, locale: 'ko-KR' })
    page.setDefaultTimeout(20000)
    await page.goto(base, { waitUntil: 'domcontentloaded' })
    await page.locator('input:visible').first().fill(process.env.DR_MOLD_USER || 'admin')
    const domain = process.env.DR_MOLD_DOMAIN || '/'
    if (domain !== '/') {
      await page.locator('input[name="domain"]:visible').fill(domain)
    }
    const password = page.locator('input[type=password]:visible')
    await password.fill(process.env.DR_MOLD_PW)
    await password.press('Enter')
    await page.waitForURL(url => url.hash.length > 2 && !url.hash.includes('login'))
    if (role === 'source-relay') {
      await page.locator('.ant-menu:visible').first().waitFor()
      console.log('PASS authenticated Mold navigation on source relay')
      return
    }
    const recoveryMenu = page.getByText(/^(재해\s?복구|Disaster Recovery)$/).first()
    const planLink = page.locator('.ant-menu').first().locator('a[href="#/drplan"]')
    if (!await planLink.isVisible()) {
      await recoveryMenu.click()
    }
    await planLink.waitFor()
    await page.locator('.ant-menu').first().locator('a[href="#/drsite"]').waitFor()
    const list = page.waitForResponse(response => {
      const url = new URL(response.url())
      const data = new URLSearchParams(response.request().postData() || '')
      return (data.get('command') || url.searchParams.get('command')) === 'listDrPlans'
    })
    await planLink.click()
    const response = await list
    assert.equal(response.status(), 200)
    const data = await response.json()
    assert.ok(data.listdrplansresponse && !data.listdrplansresponse.errorcode)
    await page.waitForURL(url => url.hash.startsWith('#/drplan'))
    await page.getByRole('button', { name: /DR 계획 추가|Add DR Plan/ }).first().waitFor()
    console.log('PASS DR Sites and DR Plans menu, Plan navigation and authenticated listDrPlans')
  } finally {
    await browser.close()
  }
}

verifyMoldMenu().catch(error => {
  console.error(error.message)
  process.exitCode = 1
})
