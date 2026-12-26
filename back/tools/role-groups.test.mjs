import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import compiler from 'vue-template-compiler'
import Vue from 'vue'
const read = file => fs.readFileSync(new URL('../../' + file, import.meta.url), 'utf8')
const { roleGroupNodes, roleGroupOptions } = new Function(read('src/utils/roleGroups.js').replace(/export /g, '') + ';return {roleGroupNodes,roleGroupOptions}')()

test('nested folders and identically numbered roles remain distinct and selectable', () => {
  const groups = [{ groupId: 20, groupName: '公司角色', parentId: 0, roles: [{ roleId: 20, roleName: '同编号角色' }] }, { groupId: 21, groupName: '项目组', parentId: 20, roles: [{ roleId: 21, roleName: '项目经理' }] }, { groupId: 0, groupName: '未分组角色', ungrouped: true, parentId: 0, roles: [{ roleId: 22, roleName: '未分组角色A' }] }]
  const nodes = roleGroupNodes(groups)
  assert.equal(nodes.length, 2)
  assert.equal(nodes[0].key, 'group:20')
  assert.equal(nodes[0].children[0].key, 'group:21')
  assert.equal(nodes[0].children[1].key, 'role:20')
  assert.deepEqual(nodes[1].children.map(n => n.key), ['role:22'])
  assert.equal(roleGroupOptions(groups)[1].pathName, '公司角色 / 项目组')
  assert.equal(nodes[0].children[0].children[0].role.roleId, 21)
})

test('orphaned and legacy cyclic group records remain visible without recursion', () => {
  const nodes = roleGroupNodes([{ groupId: 5, groupName: 'A', parentId: 6 }, { groupId: 6, groupName: 'B', parentId: 5 }, { groupId: 7, groupName: '旧分组', parentId: 99 }])
  const keys = []; const visit = list => list.forEach(n => { keys.push(n.key);visit(n.children || []) });visit(nodes)
  assert.equal(new Set(keys).size, 3)
  assert.equal(keys.length, 3)
})

test('folder controls and dialogs compile, including the ungrouped folder', () => {
  for (const file of ['src/components/RoleGroupTree/index.vue', 'src/views/enterprise/Contacts/contactsOp.vue', 'src/views/enterprise/components/roleElement/index.vue']) {
    const parsed = compiler.parseComponent(read(file));assert.deepEqual(compiler.compile(parsed.template.content).errors, [], file)
  }
  const tree = read('src/components/RoleGroupTree/index.vue')
  for (const event of ['create-role', 'add', 'edit', 'delete']) assert.ok(tree.includes("$emit('" + event + "', item.group)"))
  assert.ok(!tree.includes('!item.ungrouped'))
})

test('selecting a newly created role expands its ancestors without resetting other folders', async () => {
  const parsed = compiler.parseComponent(read('src/components/RoleGroupTree/index.vue'))
  const options = new Function('roleGroupNodes', parsed.script.content.replace(/^import .*$/gm, '').replace('export default', 'return'))(roleGroupNodes)
  const groups = [{ groupId: 10, groupName: '公司', parentId: 0, roles: [] }, { groupId: 11, groupName: '项目', parentId: 10, roles: [] }, { groupId: 12, groupName: '其他', parentId: 0, roles: [] }, { groupId: 0, groupName: '未分组', parentId: 0, ungrouped: true, roles: [{ roleId: 3 }] }]
  const vm = new Vue({ ...options, propsData: { groups, selectedRoleId: null } })
  vm.expandedKeys = ['group:12']
  vm.groups = groups.map(g => g.groupId === 11 ? { ...g, roles: [{ roleId: 99, roleName: '新增角色' }] } : g)
  vm.selectedRoleId = 99
  await Vue.nextTick()
  assert.deepEqual([...vm.expandedKeys].sort(), ['group:10', 'group:11', 'group:12'])
  vm.expandedKeys = []
  vm.selectedRoleId = 3
  await Vue.nextTick()
  assert.deepEqual([...vm.expandedKeys], ['group:0'])
  vm.$destroy()
})

test('creating within a folder preselects it, defaults to own data and selects the saved role once', async () => {
  const parsed = compiler.parseComponent(read('src/views/enterprise/Contacts/contactsOp.vue'))
  const groups = [{ groupId: 10, groupName: '公司', parentId: 0, roles: [] }, { groupId: 11, groupName: '项目', parentId: 10, roles: [] }]
  const calls = []; let finish; let focused = 0
  const deps = { withModuleContexts: () => ({}), roleGroupOptions, insertRole: payload => { calls.push(payload); return new Promise(resolve => { finish = resolve }) }, getRoleByAdmin: async () => ({ data: { roleGroups: groups.map(g => g.groupId === 11 ? { ...g, roles: [{ roleId: 99, roleName: '项目专员' }] } : g) } }) }
  for (const name of ['MemberElement', 'DepartmentTree', 'RoleGroupTree', 'RoleElement', 'RoleDataScope', 'AdminElement']) deps[name] = {}
  const options = new Function(...Object.keys(deps), parsed.script.content.replace(/^import .*$/gm, '').replace('export default', 'return'))(...Object.values(deps))
  const vm = { ...options.data(), ...options.methods, RoleMenuTree: groups, $refs: { roleNameInput: { focus() { focused++ } } }, $message: { warning(message) { throw new Error(message) }, success() {} } }
  vm.$nextTick = callback => Promise.resolve().then(() => callback.call(vm))
  vm.createRole(groups[1])
  await vm.$nextTick(() => {})
  assert.equal(vm.selectRoleGroup, 11)
  assert.equal(vm.roleDataScope, '5')
  assert.equal(vm.RoleGroupMenu.find(g => g.id === 11).value, '公司 / 项目')
  assert.equal(focused, 1)
  vm.roleName = '  项目专员  '
  const pending = vm.cr_handleOk()
  await vm.cr_handleOk()
  assert.deepEqual(calls, [{ roleName: '项目专员', groupId: 11, dataScope: '5' }])
  finish({ code: 200, data: 99 })
  await pending
  assert.equal(vm.cr_Visible, false)
  assert.equal(vm.roleMenuId, 99)
  assert.equal(vm.rtitle, '项目专员')
  vm.createRole({ groupId: 0, groupName: '未分组角色', ungrouped: true })
  assert.equal(vm.selectRoleGroup, 0)
  assert.ok(vm.RoleGroupMenu.some(g => g.id === 0))
})
