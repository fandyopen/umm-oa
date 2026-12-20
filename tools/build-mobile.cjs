const fs = require('node:fs')
const path = require('node:path')
const { spawnSync } = require('node:child_process')
const root = path.resolve(__dirname, '..')
const mobile = path.join(root, 'mobile')
const platform = process.argv[2]
if (!['h5', 'mp-weixin'].includes(platform)) throw new Error('Usage: node tools/build-mobile.cjs h5|mp-weixin')
const config = JSON.parse(fs.readFileSync(path.join(root, 'src/config/project.json'), 'utf8'))
const api = process.env.VUE_APP_API_BASE || config.api.productionBaseUrl
const appId = process.env.UMM_OA_WECHAT_APPID || config.mobile.wechatAppId
const cli = path.join(mobile, 'node_modules/@vue/cli-service/bin/vue-cli-service.js')
if (!fs.existsSync(cli)) throw new Error('Mobile dependencies are missing. Run npm --prefix mobile ci first.')
if (!/^https:\/\//.test(api)) throw new Error('Production mobile API must use HTTPS')
if (platform === 'mp-weixin' && !/^wx[0-9a-f]{16}$/.test(appId)) throw new Error('Configure a valid WeChat AppID in src/config/project.json')
const input = fs.mkdtempSync(path.join(mobile, '.build-src-'))
try {
  fs.cpSync(path.join(mobile, 'src'), input, { recursive: true })
  const file = path.join(input, 'manifest.json')
  const manifest = JSON.parse(fs.readFileSync(file, 'utf8'))
  manifest['mp-weixin'].appid = appId
  manifest.h5.router.base = config.mobile.h5PublicPath
  fs.writeFileSync(file, JSON.stringify(manifest, null, 2))
  const result = spawnSync(process.execPath, [cli, 'uni-build'], {
    cwd: mobile, stdio: 'inherit', env: { ...process.env, NODE_ENV: 'production', UNI_PLATFORM: platform, UNI_INPUT_DIR: input, VUE_APP_API_BASE: api }
  })
  if (result.error) throw result.error
  if (result.status !== 0) process.exitCode = result.status || 1
  else {
    const output = path.join(mobile, 'dist/build', platform)
    if (!fs.existsSync(path.join(output, platform === 'h5' ? 'index.html' : 'app.json'))) throw new Error('Mobile build output is missing')
    console.log('Build output: ' + output)
    if (platform === 'mp-weixin') {
      const { checkMiniProgram } = require('../mobile/tools/check-mp-build.cjs')
      try { console.log('Mini-program startup check: ' + JSON.stringify(checkMiniProgram(output))) }
      catch (error) { throw new Error('Mini-program startup check failed: ' + error.message) }
      console.log('Import this directory in WeChat Developer Tools. AppID: ' + appId)
    }
  }
} finally {
  if (path.dirname(input) !== mobile || !path.basename(input).startsWith('.build-src-')) throw new Error('Unexpected build staging path')
  fs.rmSync(input, { recursive: true, force: true })
}
