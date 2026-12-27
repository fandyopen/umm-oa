import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import compiler from 'vue-template-compiler'

const source = fs.readFileSync(new URL('../../src/views/enterprise/components/memberElement/index.vue', import.meta.url), 'utf8')
const parsed = compiler.parseComponent(source)
function context() {
  const deps = { withModuleActionGuards: () => ({}), STable: {}, SelectDepartmentElement: {}, countryCodeSelector: {}, HrExcelImport: {}, getTreeMenu: async () => ({ data: [{ id: 324, label: '综合部' }] }) }
  const options = new Function(...Object.keys(deps), parsed.script.content.replace(/^import .*$/gm, '').replace('export default', 'return'))(...Object.values(deps))
  const calls = [], warnings = []
  let refreshed = 0
  const vm = {
    ...options.methods, selectedRowKeys: [12, 13], selectedRows: [{ userId: 12 }, { userId: 13 }], adjus_rData: 325, adjusDepVisible: false,
    $message: { warning: message => warnings.push(message), success: () => {} },
    $refs: { table: { refresh: () => refreshed++ } }, actionSuccessMessage: (_, message) => message,
    submitConfiguredAction: async (...args) => { calls.push(args); return { code: 200 } }
  }
  return { vm, calls, warnings, refreshed: () => refreshed }
}

test('member filters preserve disabled login, combine with role and clear independently', () => {
  const { vm } = context()
  vm.UserListParams = { deptId: 324 }
  vm.$set = (obj, key, value) => { obj[key] = value }
  vm.$delete = (obj, key) => { delete obj[key] }
  const refreshes = []
  vm.$refs.table.refresh = first => refreshes.push(first)
  vm.changeMemberFilter('loginEnabled', '0')
  vm.changeMemberFilter('roleId', 'none')
  assert.deepEqual(vm.UserListParams, { deptId: 324, loginEnabled: '0', roleId: 'none' })
  assert.deepEqual(vm.selectedRowKeys, [])
  vm.changeMemberFilter('roleId', undefined)
  assert.deepEqual(vm.UserListParams, { deptId: 324, loginEnabled: '0' })
  assert.deepEqual(refreshes, [true, true, true])
  vm.resetListFilters()
  assert.deepEqual(vm.UserListParams, {})
})

test('department picker offers company-direct membership and clears the previous target on reopening', async () => {
  assert.deepEqual(compiler.compile(parsed.template.content).errors, [])
  const { vm } = context()
  await vm.initAdjusDepTreeData()
  assert.equal(vm.adjus_rData, null)
  assert.deepEqual(vm.adjusDepTreeData, [{ id: 'company-direct', label: '公司直属成员' }, { id: 324, label: '综合部' }])
  assert.equal(vm.adjusDepVisible, true)
})

test('batch move submits company-direct explicitly, clears selection and refreshes the list', async () => {
  const { vm, calls, refreshed } = context()
  vm.adjus_rData = 'company-direct'
  await vm.adjusting(1)
  assert.deepEqual(calls[0], ['transfer', { deptId: null, companyDirect: true, userIds: [12, 13] }, '调整部门'])
  assert.equal(vm.adjusDepVisible, false)
  assert.deepEqual(vm.selectedRowKeys, [])
  assert.deepEqual(vm.selectedRows, [])
  assert.equal(refreshed(), 1)
})

test('ordinary department transfer stays supported and an empty target never submits', async () => {
  const { vm, calls, warnings } = context()
  vm.adjus_rData = null
  await vm.adjusting(1)
  assert.equal(calls.length, 0)
  assert.equal(warnings.length, 1)
  vm.adjus_rData = 324
  await vm.adjusting(1)
  assert.deepEqual(calls[0][1], { deptId: 324, companyDirect: false, userIds: [12, 13] })
})
