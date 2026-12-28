import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import test from 'node:test'
import compiler from 'vue-template-compiler'

const page = file => compiler.parseComponent(readFileSync(new URL('../src/views/' + file + '.vue', import.meta.url), 'utf8'))
const options = (file, env = {}) => new Function(...Object.keys(env), page(file).script.content.replace(/^import .*$/gm, '').replace('export default', 'return'))(...Object.values(env))
const center = 'eos/todoItem/apply/index'
const form = 'eos/todoItem/apply/ApplicationForm'
const settings = 'system/workflow/WorkflowSettings'

test('application templates compile and the list provides a pending filter and basic settings', () => {
  for (const file of [center, form, settings, 'system/workflow/index', 'enterprise/hr/changes']) {
    const template = page(file).template.content
    assert.deepEqual(compiler.compile(template).errors, [], file)
  }
  const list = page('system/workflow/index').template.content
  assert.match(list, /基础设置/)
  assert.match(list, /待配置/)
  assert.doesNotMatch(list, /修改名称/)
})

test('an empty application center explains pending flows and only links to an accessible workflow page', () => {
  const plugin = readFileSync(new URL('../src/plugins/ui/antdv.js', import.meta.url), 'utf8')
  assert.match(plugin, /Vue\.use\(Empty\)/)
  const template = page(center).template.content
  assert.match(template, /待配置的流程不会显示在这里/)
  assert.match(template, /请联系管理员确认流程已开启/)
  const cmp = options(center, { ApplicationForm: {} })
  const routes = []
  const vm = { $router: { getRoutes: () => routes } }
  assert.equal(cmp.computed.workflowRoute.call(vm), '')
  routes.push({ name: 'WorkflowManage', meta: { moduleId: 340773 } })
  assert.equal(cmp.computed.workflowRoute.call(vm), 'WorkflowManage')
})

test('selecting a parent department does not silently select its children', () => {
  const { computed, methods } = options(settings)
  const vm = { form: { deptIds: [], scopeType: 'departments', flowName: '用章申请', category: '行政办公' },
    departments: [{ deptId: 35, deptName: '总部', parentId: 0 }, { deptId: 36, deptName: '分部', parentId: 35 }] }
  const tree = computed.tree.call(vm)
  assert.equal(tree[0].children[0].title, '分部')
  computed.selection.set.call(vm, [{ value: '35', label: '总部' }])
  assert.deepEqual(vm.form.deptIds, [35])
  assert.equal(computed.selection.get.call(vm)[0].label, '总部')
  computed.selection.set.call(vm, [])
  let warning
  vm.$message = { warning: value => { warning = value } }
  return methods.save.call(vm).then(() => assert.match(warning, /至少选择一个部门/))
})

test('favorites and search are limited to the entries returned for this member', async () => {
  const entries = [{ key: '1', flowName: '费用报销', category: '财务管理', description: '差旅' }, { key: '2', flowName: '培训', category: '人事管理', favorite: true }]
  const writes = []
  const cmp = options(center, { ApplicationForm: {}, setApplicationFavorite: body => writes.push(body) })
  const vm = { ...cmp.data(), ...cmp.methods, rows: entries }
  vm.categories = cmp.computed.categories.call(vm)
  assert.equal(cmp.computed.favorites.call(vm).length, 1)
  vm.keyword = '差旅'
  assert.equal(cmp.computed.groups.call(vm)[0].rows[0].key, '1')
  vm.category = 'category:人事管理'
  assert.deepEqual(cmp.computed.groups.call(vm), [])
  await vm.favorite(entries[1])
  assert.deepEqual(writes, [{ key: '2', selected: false }])
})

test('contract signing validates confirmation and carries the original contract revision', async () => {
  const cmp = options(form)
  const calls = []
  const vm = { entry: { kind: 'contract' }, contracts: [{ id: 3, revision: 4, name: '项目合同' }], contractId: 3,
    signedDate: '2026-01-01', signed: false, $message: { warning() {} }, send: body => calls.push(body) }
  cmp.methods.submit.call(vm)
  assert.equal(calls.length, 0)
  vm.signed = true
  cmp.methods.submit.call(vm)
  assert.deepEqual(calls[0], { contractId: 3, revision: 4, signedDate: '2026-01-01', title: '签署申请 · 项目合同' })
})
