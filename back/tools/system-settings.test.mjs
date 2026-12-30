import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import compiler from 'vue-template-compiler'
import Vue from 'vue'
const read = file => fs.readFileSync(new URL('../../' + file, import.meta.url), 'utf8')
const options = dependencies => new Function(...Object.keys(dependencies), compiler.parseComponent(read('src/views/system/config/index.vue')).script.content.replace(/^import .*$/gm, '').replace('export default', 'return'))(...Object.values(dependencies))

test('settings and member list templates compile', () => {
  for (const file of ['src/views/system/config/index.vue', 'src/views/system/config/RawParameters.vue', 'src/views/enterprise/components/memberElement/index.vue', 'src/components/layouts/GlobalHeader/RightContent.vue']) {
    const parsed = compiler.parseComponent(read(file))
    assert.deepEqual(compiler.compile(parsed.template.content).errors, [], file)
  }
})

test('the theme entry follows the saved switch and the signed-in session independently of docs', async () => {
  const session = {}
  const storeCode = read('src/store/modules/user.js').replace(/^import .*$/gm, '')
    .replace('import.meta.env.VITE_APP_BASE_API', "''").replace('export default user', 'return user')
  const dependencies = {
    getSession: async () => session, storage: { set() {} }, TENANT_ID: 'tenant',
    resetModuleContexts() {}, setModuleActionConfigurations() {}, setSiteName() {}, isEmpty: value => !value
  }
  const user = new Function(...Object.keys(dependencies), storeCode)(...Object.values(dependencies))
  const commit = (key, value) => user.mutations[key](user.state, value)
  const header = read('src/components/layouts/GlobalHeader/RightContent.vue')
  const { render } = compiler.compileToFunctions(header.match(/<theme-switcher[^>]*\/>/)[0])
  const headerVm = new Vue()
  headerVm.$store = { getters: user.state }
  const visible = () => render.call(headerVm).tag === 'theme-switcher'
  await user.actions.BootstrapSession({ commit })
  assert.equal(visible(), true)
  session.themeSwitcherEnabled = false
  await user.actions.BootstrapSession({ commit })
  assert.equal(visible(), false)
  assert.equal(user.state.docsEnabled, true)
  const component = options({
    getSystemSettings: async () => ({ data: { revision: 3, themeSwitcherEnabled: false, docsEnabled: true } }),
    saveSystemSettings: async ({ values }) => ({ data: { ...values, revision: 4 } }),
    setSiteName() {}, setDocumentTitle() {}
  })
  const vm = { ...component.data(), ...component.methods, canManage: true, $set: Vue.set, $store: { commit }, $message: { success() {} } }
  await vm.load()
  assert.equal(vm.form.themeSwitcherEnabled, false)
  vm.form.themeSwitcherEnabled = true
  assert.equal(visible(), false)
  await vm.save()
  assert.equal(visible(), true)
  vm.form.themeSwitcherEnabled = false
  await vm.save()
  assert.equal(visible(), false)
  assert.equal(user.state.docsEnabled, true)
  headerVm.$destroy()
})

test('an older backend cannot receive the theme field and reloading enables it after an upgrade', async () => {
  let data = { revision: 2, loginNotice: '', docsEnabled: true, docsTitle: '使用文档' }
  const calls = []
  const component = options({
    getSystemSettings: async () => ({ data }),
    saveSystemSettings: async ({ values }) => {
      calls.push(values)
      data = { ...data, ...values, revision: data.revision + 1 }
      return { data }
    },
    setSiteName() {}, setDocumentTitle() {}
  })
  const vm = { ...component.data(), ...component.methods, canManage: true, $set: Vue.set, $store: { commit() {} }, $message: { success() {} } }
  await vm.load()
  assert.equal(vm.themeSwitcherSupported, false)
  assert.equal(vm.form.themeSwitcherEnabled, true)
  assert.match(read('src/views/system/config/index.vue'), /:disabled="!themeSwitcherSupported/)
  vm.form.loginNotice = '新公告'
  await vm.save()
  assert.equal(Object.hasOwn(calls[0], 'themeSwitcherEnabled'), false)
  assert.equal(calls[0].loginNotice, '新公告')
  data.themeSwitcherEnabled = false
  await vm.load()
  assert.equal(vm.themeSwitcherSupported, true)
  assert.equal(vm.form.themeSwitcherEnabled, false)
  vm.form.themeSwitcherEnabled = true
  await vm.save()
  assert.equal(calls[1].themeSwitcherEnabled, true)
})

test('settings accept one password entry and never submit the displayed password', async () => {
  const calls = []; const commits = []
  const source = read('src/views/system/config/index.vue')
  assert.equal(source.match(/<a-input-password\b/g).length, 1)
  assert.doesNotMatch(source, /confirmPassword|确认默认密码|两次输入/)
  const values = { sessionDays: 7, siteName: '公司OA', adminContact: '', uploadMaxMb: 10, loginNotice: '欢迎', docsEnabled: true, docsTitle: '公司文档', revision: 5, initialPasswordConfigured: true, initialPasswordViewable: true }
  const component = options({
    getSystemSettings: async () => ({ data: values }),
    getInitialPassword: async revision => { assert.equal(revision, 5); return { data: 'Current123!' } },
    saveSystemSettings: async body => { calls.push(body); return { data: { ...values, revision: body.revision + 1 } } },
    setSiteName() {}, setDocumentTitle() {}
  })
  const vm = { ...component.data(), ...component.methods, canManage: true, $set: (object, key, value) => { object[key] = value }, $store: { commit: (...args) => commits.push(args) }, $message: { success() {}, warning() {} } }
  await vm.load()
  assert.equal(vm.visiblePassword, '')
  await vm.togglePassword()
  assert.equal(vm.visiblePassword, 'Current123!')
  assert.equal(vm.form.initialPassword, '')
  await vm.togglePassword()
  assert.equal(vm.visiblePassword, '')
  await vm.togglePassword()
  await vm.save()
  assert.equal(vm.visiblePassword, '')
  assert.equal(calls.length, 1); assert.equal(calls[0].values.initialPassword, undefined); assert.equal(calls[0].revision, 5)
  vm.form.initialPassword = 'Initial567!'
  await vm.save()
  assert.equal(calls[1].values.initialPassword, 'Initial567!'); assert.equal(calls[1].values.confirmPassword, undefined)
  assert.equal(vm.form.initialPassword, ''); assert.equal(vm.saving, false)
  assert.equal(commits[0][0], 'SET_DOCS_CONFIG')
})

test('legacy settings cannot be revealed and a late response stays hidden after leaving the tab', async () => {
  let resolve
  const component = options({ getInitialPassword: () => new Promise(done => { resolve = done }) })
  const vm = { ...component.data(), ...component.methods, canManage: true, loaded: true, passwordConfigured: true }
  await vm.togglePassword()
  assert.equal(resolve, undefined)
  vm.passwordViewable = true
  const pending = vm.togglePassword()
  component.watch.activeTab.call(vm)
  resolve({ data: 'Current123!' })
  await pending
  assert.equal(vm.visiblePassword, '')
  assert.equal(vm.passwordRequest, null)
})

test('a failed settings load cannot save defaults over the real settings', async () => {
  let calls = 0
  const component = options({ getSystemSettings: async () => { throw new Error('offline') }, saveSystemSettings: () => { calls++ } })
  const vm = { ...component.data(), ...component.methods, canManage: true }
  await vm.load(); await vm.save()
  assert.equal(calls, 0); assert.equal(vm.loading, false); assert.equal(vm.loaded, false)
})

test('business departments retain parent-only selections, flag obsolete IDs and submit just the edited scope', async () => {
  const businessDepartments = {
    options: [{ id: 12, parentId: 1, name: '拓展部' }, { id: 13, parentId: 12, name: 'A组' }, { id: 14, parentId: 1, name: '线索业务部' }],
    selected: { customer: [12, 14], delivery: [99], recruitment: [] }
  }
  const calls = []
  const component = options({
    getSystemSettings: async () => ({ data: { revision: 8, businessDepartments } }),
    saveSystemSettings: async body => { calls.push(body); return { data: { revision: 9, businessDepartments } } },
    setSiteName() {}, setDocumentTitle() {}
  })
  const vm = { ...component.data(), ...component.methods, canManage: true, $set: Vue.set, $store: { commit() {} }, $message: { success() {} } }
  await vm.load()
  const tree = component.computed.departmentTree.call(vm)
  assert.equal(tree[0].children[0].title, 'A组')
  assert.deepEqual(vm.departmentSelection('customer').map(o => o.value), ['12', '14'])
  assert.equal(vm.departmentSelection('delivery')[0].invalid, true)
  vm.changeDepartments('customer', [{ value: '14' }, { value: '13' }])
  await vm.save()
  assert.equal(calls[0].revision, 8)
  assert.deepEqual(calls[0].values.businessDepartments, { customer: [14, 13] })
  vm.changeDepartments('customer', undefined)
  await vm.save()
  assert.deepEqual(calls[1].values.businessDepartments, { customer: [] })
})
