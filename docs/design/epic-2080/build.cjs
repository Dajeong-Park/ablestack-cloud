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

const fs = require('node:fs')
const os = require('node:os')
const path = require('node:path')
const { createRequire } = require('node:module')

const productUi = path.resolve(__dirname, '../../../ui')
const dependencies = path.resolve(process.argv[3] || productUi)
const output = process.argv[2]

if (!output) {
  throw new Error('Usage: node build.cjs <preview.html> [installed-ui-directory]')
}

const resolveUi = createRequire(path.join(dependencies, 'package.json'))
const webpack = resolveUi('webpack')
const { VueLoaderPlugin } = resolveUi('vue-loader')
const workspaceModules = path.join(dependencies, 'node_modules')
const temporary = fs.mkdtempSync(path.join(os.tmpdir(), 'mold-epic-2080-'))

webpack({
  mode: 'production',
  entry: path.join(__dirname, 'mold-runtime.js'),
  output: { path: temporary, filename: 'mold.js' },
  devtool: false,
  resolve: {
    alias: { '@': path.join(productUi, 'src') },
    modules: [workspaceModules, 'node_modules']
  },
  resolveLoader: { modules: [workspaceModules, 'node_modules'] },
  module: {
    rules: [
      {
        test: /\.m?js$/,
        exclude: /node_modules/,
        use: {
          loader: resolveUi.resolve('babel-loader'),
          options: {
            babelrc: false,
            configFile: false,
            presets: [[resolveUi.resolve('@babel/preset-env'), { targets: { chrome: '70' }, modules: false }]]
          }
        }
      },
      { test: /\.vue$/, loader: resolveUi.resolve('vue-loader') },
      { test: /\.css$/, use: [resolveUi.resolve('vue-style-loader'), resolveUi.resolve('css-loader')] },
      {
        test: /\.less$/,
        use: [resolveUi.resolve('vue-style-loader'), resolveUi.resolve('css-loader'), {
          loader: resolveUi.resolve('less-loader'),
          options: { javascriptEnabled: true, modifyVars: { 'root-entry-name': 'default' } }
        }]
      }
    ]
  },
  plugins: [new VueLoaderPlugin(), new webpack.DefinePlugin({
    __VUE_OPTIONS_API__: true,
    __VUE_PROD_DEVTOOLS__: false,
    __VUE_PROD_HYDRATION_MISMATCH_DETAILS__: false
  })],
  performance: { hints: false }
}, (error, stats) => {
  if (error || stats.hasErrors()) {
    console.error(error || stats.toString({ all: false, errors: true }))
    process.exitCode = 1
    return
  }

  const source = fs.readFileSync(path.join(__dirname, 'mockup.html'), 'utf8')
  const marker = '<!-- MOLD_RUNTIME -->'
  if (!source.includes(marker)) throw new Error('Mold runtime marker is missing')
  const bundle = fs.readFileSync(path.join(temporary, 'mold.js'), 'utf8')
  const note = path.join(temporary, 'mold.js.LICENSE.txt')
  const notices = fs.existsSync(note) ? fs.readFileSync(note, 'utf8') + '\n' : ''
  const rendered = source.replace(marker, () => '<script>\n' + notices + bundle.replace(/<\/script/gi, '<\\/script') + '\n</script>')
  fs.writeFileSync(output, rendered)

  if (process.argv[4]) {
    const start = rendered.indexOf('<div id="epic2080-review">')
    const end = rendered.lastIndexOf('</main>')
    const fragment = rendered.slice(start, end).trimEnd() + '\n'
    if (start < 0 || end <= start || Buffer.byteLength(fragment) >= 1000000) {
      throw new Error('Inline preview must have a comparison root and stay below 1 MB')
    }
    fs.writeFileSync(process.argv[4], fragment)
  }
  console.log('Mold comparison preview: ' + Buffer.byteLength(rendered) + ' bytes')
})
