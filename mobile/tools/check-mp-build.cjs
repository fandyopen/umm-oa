const fs = require('node:fs')
const path = require('node:path')
const vm = require('node:vm')
const assert = require('node:assert/strict')
const postcss = require('postcss')

function checkMiniProgram(directory) {
  const root = path.resolve(directory)
  const app = JSON.parse(fs.readFileSync(path.join(root, 'app.json'), 'utf8'))
  const componentPaths = new Set()
  function componentDependencies(base) {
    const config = JSON.parse(fs.readFileSync(base + '.json', 'utf8'))
    const template = fs.readFileSync(base + '.wxml', 'utf8')
    for (const match of template.matchAll(/<([a-z][\w-]*-[\w-]+)\b/g)) {
      const tag = match[1]
      if (['scroll-view','rich-text','web-view','cover-view','cover-image','movable-view','movable-area','swiper-item','checkbox-group','radio-group','picker-view','picker-view-column','match-media','page-container','root-portal','open-data','official-account','ad-custom','live-player','live-pusher','editor','slot'].includes(tag)) continue
      assert(config.usingComponents?.[tag] || app.usingComponents?.[tag], 'Unregistered component ' + tag + ' in ' + base)
    }
    for (const component of Object.values({ ...app.usingComponents, ...config.usingComponents })) {
      if (component.startsWith('plugin://') || component.startsWith('wx://')) continue
      const resolved = component.startsWith('/') ? path.join(root, component.slice(1)) : path.resolve(path.dirname(base), component)
      assert(resolved.startsWith(root + path.sep), 'Unexpected component path')
      for (const ext of ['.json','.js','.wxml']) assert(fs.existsSync(resolved + ext), 'Missing mini-program component: ' + resolved + ext)
      if (!componentPaths.has(resolved)) { componentPaths.add(resolved); componentDependencies(resolved) }
    }
  }
  const pages = app.pages || []
  for (const page of pages) componentDependencies(path.join(root, page))
  let stylesChecked = 0
  function styles(dir) {
    for (const entry of fs.readdirSync(dir, { withFileTypes:true })) {
      const file = path.join(dir, entry.name)
      if (entry.isDirectory()) styles(file)
      else if (file.endsWith('.wxss')) {
        postcss.parse(fs.readFileSync(file,'utf8'), {from:file}).walkRules(rule => {
          assert(!/(?:^|[\s,>+~])\*(?=$|[\s,.#:\[>+~])/.test(rule.selector), 'WeChat WXSS does not support the universal selector: ' + file)
        })
        stylesChecked++
      }
    }
  }
  styles(root)
  const applications = []
  const wx = new Proxy({
    env: { USER_DATA_PATH: '/test-user-data' },
    canIUse: () => false,
    getSystemInfoSync: () => ({ platform: 'devtools', language: 'zh_CN', SDKVersion: '3.7.0', version: '8.0.0', windowWidth: 375, windowHeight: 812, screenWidth: 375, screenHeight: 812, pixelRatio: 1, statusBarHeight: 24 }),
    getLaunchOptionsSync: () => ({ scene: 1001, query: {} }),
    getAccountInfoSync: () => ({ miniProgram: { appId: 'test-app' } }),
    getStorageSync: () => '',
    nextTick: callback => callback()
  }, { get: (target, key) => key in target ? target[key] : () => ({}) })
  const context = vm.createContext({ wx, console, App: options => applications.push(options), Page: () => {}, Component: () => {}, Behavior: options => options, getApp: () => ({}), getCurrentPages: () => [], setTimeout: () => 0, clearTimeout: () => {}, setInterval: () => 0, clearInterval: () => {} })
  context.global = context
  const cache = new Map()
  function load(filename) {
    const file = path.resolve(filename)
    assert(file.startsWith(root + path.sep), 'Unexpected mini-program dependency')
    if (cache.has(file)) return cache.get(file).exports
    const module = { exports: {} }
    cache.set(file, module)
    const source = fs.readFileSync(file, 'utf8')
    const script = new vm.Script('(function(require,module,exports){' + source + '\n})', { filename: file })
    script.runInContext(context)((request) => load(path.resolve(path.dirname(file), request.endsWith('.js') ? request : request + '.js')), module, module.exports)
    return module.exports
  }
  load(path.join(root, 'app.js'))
  for (const page of pages) load(path.join(root, page + '.js'))
  for (const component of componentPaths) load(component + '.js')
  assert.equal(applications.length, 1, 'Mini-program entry must register the application')
  return { initialized:true, appRegistrations:applications.length, pagesChecked:pages.length, componentsChecked:componentPaths.size, stylesChecked }
}
module.exports = { checkMiniProgram }
if (require.main === module) {
  try { console.log(JSON.stringify(checkMiniProgram(process.argv[2] || path.resolve(__dirname, '../dist/build/mp-weixin')))) }
  catch (error) { console.error(error.name + ': ' + error.message);console.error(String(error.stack).split('\n').filter(line=>line.trim().startsWith('at ')).slice(0,10).join('\n'));process.exitCode=1 }
}
