import assert from 'node:assert/strict'
import fs from 'node:fs'
import test from 'node:test'
import Vue from 'vue'
import compiler from 'vue-template-compiler'

const read = file => fs.readFileSync(new URL('../../src/' + file, import.meta.url), 'utf8')
const member = compiler.parseComponent(read('views/enterprise/components/memberElement/index.vue'))
const render = compiler.compileToFunctions(member.template.content)
const hasModuleAction = new Function('getModuleActionConfiguration',
  read('utils/modulePermission.js').replace(/^import .*$/gm, '').replace(/export /g, '') + '\nreturn hasModuleAction')(() => null)
const deps = {
  STable: {}, SelectDepartmentElement: {}, countryCodeSelector: {}, HrExcelImport: {}, hasModuleAction,
  withModuleActionGuards: () => ({ data: () => ({ moduleActionBusy: {} }) })
}
const component = new Function(...Object.keys(deps), member.script.content.replace(/^import .*$/gm, '').replace('export default', 'return'))(...Object.values(deps))
const record = { userId: 42, nickName: '测试成员' }

function find(node, match) {
  if (match(node)) return node
  for (const child of node.children || []) {
    const found = find(child, match)
    if (found) return found
  }
}

function list(permissions, moduleId = 340782, title = '全部成员') {
  const vm = new Vue({ ...component, ...render, propsData: { title, moduleMeta: { moduleId }, allowRoleManagement: moduleId === 340782 } })
  vm.$store = { getters: { permissions } }
  const table = find(vm._render(), node => node.data?.ref === 'table')
  const action = row => table.data.scopedSlots.memberAction(null, row)
  const menu = find(action(record), node => node.tag === 'a-menu')
  const items = menu.children.filter(node => node.tag === 'a-menu-item')
  return { vm, action, items, labels: items.map(node => node.children.map(child => child.text).join('').trim()) }
}

test('member actions use independent permissions for the current page and employment status', () => {
  assert.deepEqual(list(['module:340782:edit']).labels, ['编辑信息'])
  assert.deepEqual(list(['module:340782:login_manage']).labels, ['设置登录'])
  assert.deepEqual(list(['module:340782:assign_roles']).labels, ['修改角色'])
  assert.deepEqual(list(['module:341001:member_delete'], 341001).labels, ['删除'])
  assert.deepEqual(list(['*:*:*'], 341001).labels, ['编辑信息', '删除'])
  assert.deepEqual(list(['*:*:*'], 340782, '离职成员').labels, ['编辑信息', '删除'])
  const { vm } = list(['module:340782:manage', 'module:341001:member_delete'])
  assert.ok(!vm.visibleColumns.some(column => column.key === 'memberAction'))
})

test('the compact menu targets the chosen row, keeps deletion confirmation and protects the fixed administrator', () => {
  const { vm, action, items, labels } = list(['*:*:*'])
  const column = vm.visibleColumns.find(item => item.key === 'memberAction')
  assert.equal(column.fixed, 'right')
  assert.ok(column.width <= 72)
  assert.deepEqual(labels, ['编辑信息', '修改角色', '删除'])
  assert.ok(!find(action({ userId: '1' }), node => node.tag === 'a-dropdown'))
  let stopped = false
  find(action(record), node => node.tag === 'a-button').data.on.click({ stopPropagation() { stopped = true } })
  assert.ok(stopped)
  const events = []
  vm.editMember = row => events.push(['edit', row.userId])
  vm.openRoleAssignment = row => events.push(['roles', row.userId])
  vm.$antdconfirm = dialog => events.push(['confirm', dialog.content.includes(record.nickName)])
  for (const item of items) item.data.on.click()
  assert.deepEqual(events, [['edit', 42], ['roles', 42], ['confirm', true]])
})
