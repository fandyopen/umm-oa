import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import compiler from 'vue-template-compiler'
const read = file => fs.readFileSync(new URL('../../' + file, import.meta.url), 'utf8')
const options = dependencies => new Function(...Object.keys(dependencies), compiler.parseComponent(read('src/views/system/config/index.vue')).script.content.replace(/^import .*$/gm, '').replace('export default', 'return'))(...Object.values(dependencies))

test('settings and member list templates compile', () => {
  for (const file of ['src/views/system/config/index.vue', 'src/views/system/config/RawParameters.vue', 'src/views/enterprise/components/memberElement/index.vue']) {
    const parsed = compiler.parseComponent(read(file))
    assert.deepEqual(compiler.compile(parsed.template.content).errors, [], file)
  }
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
