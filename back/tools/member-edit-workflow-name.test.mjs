import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import compiler from 'vue-template-compiler'
const read = file => fs.readFileSync(new URL('../../' + file, import.meta.url), 'utf8')
const options = (file, dependencies) => new Function(...Object.keys(dependencies), compiler.parseComponent(read(file)).script.content.replace(/^import .*$/gm, '').replace('export default', 'return'))(...Object.values(dependencies))

test('member and workflow dialogs compile', () => {
  for (const file of ['src/views/enterprise/components/memberElement/details.vue', 'src/views/enterprise/components/memberElement/index.vue', 'src/views/system/workflow/index.vue']) {
    const parsed = compiler.parseComponent(read(file))
    assert.deepEqual(compiler.compile(parsed.template.content).errors, [], file)
  }
})

test('member edit is an independent permission while other edit permissions keep their existing behavior', () => {
  const { hasModuleAction } = new Function('getModuleActionConfiguration', read('src/utils/modulePermission.js').replace(/^import .*$/gm, '').replace(/export /g, '') + ';return {hasModuleAction}')(() => null)
  for (const moduleId of [340782, 341001]) {
    const meta = { moduleId }
    assert.equal(hasModuleAction([`module:${moduleId}:manage`, `module:${moduleId}:transfer`], meta, 'edit'), false)
    assert.equal(hasModuleAction([`module:${moduleId}:edit`], meta, 'edit'), true)
    assert.equal(hasModuleAction(['*:*:*'], meta, 'edit'), true)
  }
  assert.equal(hasModuleAction(['module:341002:manage'], { moduleId: 341002 }, 'edit'), true)
})

test('member editor submits only basic fields and respects read-only access and in-flight submissions', async () => {
  const calls = []; let finish
  const component = options('src/views/enterprise/components/memberElement/details.vue', { editUser: (data, moduleId) => { calls.push({ data, moduleId }); return new Promise(resolve => { finish = resolve }) } })
  const row = { userId: 42, nickName: '员工', phonenumber: '13900000001', email: 'test@example.com', deptId: 20, roleIds: [5], baseAmount: '***', status: '0' }
  const vm = { row, canEdit: false, moduleId: 341001, $refs: { memberForm: { validate: async () => true } }, $message: { success() {} }, $emit() {} }
  Object.assign(vm, component.data.call(vm), component.methods)
  await vm.save(); assert.equal(calls.length, 0)
  vm.canEdit = true
  const pending = vm.save(); await Promise.resolve(); await vm.save()
  assert.equal(calls.length, 1)
  assert.deepEqual(calls[0], { moduleId: 341001, data: { userId: 42, nickName: '员工', phonenumber: '13900000001', email: 'test@example.com', sex: '2', remark: '' } })
  finish({ code: 200 }); await pending; assert.equal(vm.saving, false)
})

test('workflow renaming sends its original name for conflict detection and prevents duplicate saves', async () => {
  const calls = []; let finish
  const component = options('src/views/system/workflow/WorkflowSettings.vue', { saveWorkflowSettings: data => { calls.push(data); return new Promise(resolve => { finish = resolve }) } })
  const row = { key: 'button:1:341001:invite', flowName: '原流程名', settingRevision: 3, category: '人事管理', description: '', sortOrder: 20, startEnabled: false, showCenter: true, scopeType: 'all', includeChildren: true, deptIds: [] }
  const events = []
  const vm = { ...component.data.call({ row }), ...component.methods, $emit: name => events.push(name), $message: { success() {}, warning(message) { throw new Error(message) } } }
  vm.form.flowName = '  新流程名  '
  const pending = vm.save(); await vm.save()
  assert.deepEqual(calls, [{ ...row, expectedName: '原流程名', flowName: '新流程名' }])
  finish({ code: 200 }); await pending
  assert.equal(vm.saving, false); assert.deepEqual(events, ['saved'])
})

test('identity suggestions use role names as text and login changes carry the previous switch value', async () => {
  const calls = []; let loaded = 0
  const component = options('src/views/enterprise/components/memberElement/details.vue', {
    editUser: async (data, moduleId) => { calls.push({ data, moduleId }) },
    getMemberIdentityOptions: async moduleId => { assert.equal(moduleId, 341001); loaded++; return { data: ['招聘专员', '项目负责人'] } }
  })
  const row = { userId: 42, nickName: '员工', phonenumber: '13900000001', deptPrincipal: 0, loginEnabled: 0 }
  const vm = { row, canEdit: false, moduleId: 341001, $refs: { memberForm: { validate: async () => true } }, $message: { success() {} }, $emit() {} }
  Object.assign(vm, component.data.call(vm), component.methods)
  await vm.loadIdentityOptions(); assert.equal(loaded, 0)
  vm.canEdit = true; await vm.loadIdentityOptions(); assert.deepEqual(vm.identityOptions, ['招聘专员', '项目负责人'])
  vm.form.departmentIdentity = '自行输入的称谓'; vm.form.loginEnabled = true
  await vm.save()
  assert.equal(calls[0].data.departmentIdentity, '自行输入的称谓')
  assert.equal(calls[0].data.loginEnabled, undefined)
  vm.canEdit = false; vm.canManageLogin = true
  await vm.save()
  assert.deepEqual(calls[1].data, { userId: 42, loginEnabled: 1, expectedLoginEnabled: 0 })
  assert.equal(calls[0].data.roleIds, undefined); assert.equal(calls[0].data.deptPrincipal, undefined)
  assert.equal(calls[0].data.deptId, undefined)
})
