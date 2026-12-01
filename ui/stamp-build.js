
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

const crypto = require('crypto')
const fs = require('fs')
const path = require('path')

const distDir = path.resolve(process.argv[2])
const indexPath = path.join(distDir, 'index.html')
const versionPath = path.join(distDir, 'mold-ui-version.json')
const versionMarker = /(<meta name="mold-ui-version" content=")(?:__MOLD_UI_VERSION__|[a-f0-9]{64})(")/
const themeResources = /("(?:\.\/)?(?:color\.less|js\/less\.min\.js))(?:\?v=[a-f0-9]{64})?"/g

function listBuildFiles (dir) {
  return fs.readdirSync(dir, { withFileTypes: true }).flatMap(entry => {
    const file = path.join(dir, entry.name)
    if (entry.isDirectory()) return listBuildFiles(file)
    return entry.isFile() && !file.endsWith('.map') && file !== versionPath ? [file] : []
  })
}

const index = fs.readFileSync(indexPath, 'utf8')
if (!versionMarker.test(index)) {
  throw new Error('Missing Mold UI version marker in index.html')
}

// Normalize the previous stamp so stamping the same files twice gives the same version.
const template = index.replace(versionMarker, '$1__MOLD_UI_VERSION__$2').replace(themeResources, '$1"')
const buildHash = crypto.createHash('sha256')
for (const file of listBuildFiles(distDir).sort()) {
  const contents = file === indexPath ? template : fs.readFileSync(file)
  const hash = crypto.createHash('sha256').update(contents).digest()
  buildHash.update(path.relative(distDir, file).split(path.sep).join('/')).update('\0').update(hash)
}
const version = buildHash.digest('hex')
const stamped = template.replace(versionMarker, (_, start, end) => start + version + end)
  .replace(themeResources, '$1?v=' + version + '"')
fs.writeFileSync(indexPath, stamped)
fs.writeFileSync(versionPath, JSON.stringify({ version }) + '\n')
console.log('Mold UI version:', version)
