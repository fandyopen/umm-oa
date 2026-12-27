import assert from 'node:assert/strict'
import fs from 'node:fs'
import test from 'node:test'
import compiler from 'vue-template-compiler'
const read = path => fs.readFileSync(new URL('../' + path, import.meta.url), 'utf8')
const treeHelpers = await import('data:text/javascript;base64,' + Buffer.from(read('src/utils/modulePermissionTree.js')).toString('base64'))
const permissionHelpers = await import('data:text/javascript;base64,' + Buffer.from(read('src/utils/modulePermission.js').replace(/^import .*$/gm, 'const getModuleActionConfiguration = () => null')).toString('base64'))
const spaceHelpers = await import('data:text/javascript;base64,' + Buffer.from(read('src/utils/projectSpace.js')).toString('base64'))
const action = (code, category) => ({ id: `action:10:${code}`, isAction: true, permissionCategory: category, readOnlySelectable: category === 'view', children: [] })
const tree = [{ id: 1, label: '业务', children: [{ id: 10, label: '项目空间', permissionGroup: true, children: [action('view_workforce', 'view'), action('view_payroll', 'sensitive'), action('workforce', 'operation'), action('manage', 'operation'), action('approve', 'approval'), action('export', 'export')] }, { id: 20, label: '合同', isPage: true, children: [] }] }]
test('read-only preset removes only the chosen page operations, sensitive grants and exports', () => {
  const result = treeHelpers.readOnlyPermissionSelection(tree, [1, 10, 20, 'action:10:manage', 'action:10:workforce', 'action:10:view_payroll', 'action:10:export', 'action:99:edit'], 10)
  assert.deepEqual(new Set(result), new Set([1, 10, 20, 'action:10:view_workforce', 'action:99:edit']))
})
test('explicitly checking a page with linkage selects every permission category', () => {
  const selected = treeHelpers.changePermissionSelection(tree, [], 10, true, true)
  assert.deepEqual(new Set(selected), new Set([10, 1, ...tree[0].children[0].children.map(node => node.id)]))
})
test('visual permission groups do not create savable grants', () => {
  const display = treeHelpers.groupedPermissionTree(tree)
  const page = display[0].children[0]
  assert.equal(page.children.length, 5)
  assert.ok(page.children.every(group => group.checkable === true && group.isPermissionCategory))
  assert.equal(page.children.find(group => group.label === '普通查看').children[0].id, 'action:10:view_workforce')
  assert.deepEqual(treeHelpers.permissionPageOptions(tree).map(page => page.value), [10, 20])
})

test('each category selects or clears only its own children and supports derived full and half states', () => {
  const display = treeHelpers.groupedPermissionTree(tree)
  for (const group of display[0].children[0].children) {
    const selected = treeHelpers.changePermissionSelection(display, [20], group.id, true, true)
    assert.deepEqual(new Set(selected), new Set([20, 1, 10, ...group.children.map(node => node.id)]))
    const state = treeHelpers.permissionDisplayState(display, selected)
    assert.ok(state.checked.includes(group.id))
    assert.ok(state.halfChecked.includes(10))
    assert.equal(selected.includes(group.id), false)
    assert.deepEqual(new Set(treeHelpers.changePermissionSelection(display, selected, group.id, false, true)), new Set([20, 1, 10]))
  }
  const state = treeHelpers.permissionDisplayState(display, [1, 10, 'action:10:workforce'])
  assert.ok(state.halfChecked.includes('permission-group:10:operation'))
  assert.ok(state.halfChecked.includes(10)); assert.ok(state.halfChecked.includes(1))
  assert.equal(state.checked.includes(10), false)
  const all = treeHelpers.permissionDisplayState(display, treeHelpers.allPermissionKeys(tree))
  assert.deepEqual(all.halfChecked, [])
  assert.ok(all.checked.includes(1))
  assert.deepEqual(new Set(treeHelpers.allPermissionKeys(display)), new Set(treeHelpers.allPermissionKeys(tree)))
})
test('viewing or sensitive viewing does not authorize a write, and management does not implicitly expose new sensitive views', () => {
  const meta = { moduleId: 341802 }
  assert.equal(permissionHelpers.hasModuleAction(['module:341802:view_workforce'], meta, 'workforce'), false)
  assert.equal(permissionHelpers.hasModuleAction(['module:341802:manage'], meta, 'view_payroll'), false)
  assert.equal(permissionHelpers.hasModuleAction(['module:341802:manage'], meta, 'workforce_export'), false)
  assert.equal(permissionHelpers.hasModuleAction(['module:341802:manage'], meta, 'workforce'), true)
  assert.equal(permissionHelpers.hasModuleAction(['module:341802:view_payroll'], meta, 'view_payroll'), true)
})
test('direct links to ungranted project tabs return to the overview', () => {
  const info = { project: { recruitmentRequired: true, billingMode: 'monthly' }, canViewPeople: true }
  assert.equal(spaceHelpers.authorizedProjectSpaceTab('people', info), 'people')
  for(const tab of ['progress', 'monthly', 'members', 'files', 'jobs', 'handover'])assert.equal(spaceHelpers.authorizedProjectSpaceTab(tab, info), 'overview')
  assert.equal(spaceHelpers.projectSpaceStep({ ...info, readOnlyAccess: true, writable: false }).button, undefined)
})
test('the affected permission and project views compile', () => {
  for (const file of ['src/views/enterprise/modulePerms/modules/menuTree.vue','src/views/enterprise/modulePerms/modules/PermissionSources.vue','src/views/eos/delivery/space/index.vue','src/views/eos/delivery/space/modules/ProjectRecruitmentProgress.vue','src/views/system/module/index.vue','src/views/system/module/modules/ModuleActionForm.vue','src/views/system/workflow/index.vue','src/views/lowCode/processDesign/index.vue']) {
    const source = compiler.parseComponent(read(file)); assert.deepEqual(compiler.compile(source.template.content).errors, [], file)
  }
})
