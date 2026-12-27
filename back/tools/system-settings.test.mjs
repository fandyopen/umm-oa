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

test('settings do not resubmit a hidden password and clear new password fields after saving', async () => {
  const calls = []; const commits = []
  const values = { sessionDays: 7, siteName: '公司OA', adminContact: '', uploadMaxMb: 10, loginNotice: '欢迎', docsEnabled: true, docsTitle: '公司文档', revision: 5, initialPasswordConfigured: true }
  const component = options({ getSystemSettings: async () => ({ data: values }), saveSystemSettings: async body => { calls.push(body); return { data: { ...values, ...body.values, revision: 6 } } }, setSiteName() {}, setDocumentTitle() {} })
  const vm = { ...component.data(), ...component.methods, canManage: true, $set: (object, key, value) => { object[key] = value }, $store: { commit: (...args) => commits.push(args) }, $message: { success() {}, warning() {} } }
  await vm.load(); await vm.save()
  assert.equal(calls.length, 1); assert.equal(calls[0].values.initialPassword, undefined); assert.equal(calls[0].revision, 5)
  vm.form.initialPassword = 'Initial567!'; vm.confirmPassword = 'mismatch'; await vm.save(); assert.equal(calls.length, 1)
  vm.confirmPassword = 'Initial567!'; await vm.save()
  assert.equal(calls[1].values.initialPassword, 'Initial567!'); assert.equal(calls[1].values.confirmPassword, undefined)
  assert.equal(vm.form.initialPassword, ''); assert.equal(vm.confirmPassword, ''); assert.equal(vm.saving, false)
  assert.equal(commits[0][0], 'SET_DOCS_CONFIG')
})

test('a failed settings load cannot save defaults over the real settings', async () => {
  let calls = 0
  const component = options({ getSystemSettings: async () => { throw new Error('offline') }, saveSystemSettings: () => { calls++ } })
  const vm = { ...component.data(), ...component.methods, canManage: true }
  await vm.load(); await vm.save()
  assert.equal(calls, 0); assert.equal(vm.loading, false); assert.equal(vm.loaded, false)
})
