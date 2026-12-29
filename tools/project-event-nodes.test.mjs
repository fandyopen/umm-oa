import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import Vue from 'vue'
import compiler from 'vue-template-compiler'
import { authorizedProjectSpaceTab } from '../src/utils/projectSpace.js'
import * as events from '../src/views/eos/delivery/space/modules/projectEvents.js'

const parse = name => compiler.parseComponent(fs.readFileSync(new URL('../src/views/eos/delivery/space/' + name + '.vue', import.meta.url), 'utf8'))
const rows = [
  { id: 2, parentId: 1, nodeName: '确认名单', eventAt: '2026-12-12 08:10', eventType: '客户沟通', status: 'done' },
  { id: 1, parentId: null, nodeName: '项目启动', eventAt: '2026-12-10 08:10', eventType: '里程碑', status: 'doing' },
  { id: 3, parentId: 1, nodeName: '人员到岗', eventAt: '2026-12-11 08:10', eventType: '人员到岗', status: 'planned' },
  { id: 4, parentId: 3, nodeName: '补材料', eventAt: '2026-12-11 08:20', eventType: '自定义', status: 'planned', revision: 1 },
  { id: 5, parentId: null, nodeName: '项目结束', eventAt: '2026-12-19 09:00', eventType: '里程碑', status: 'planned' }
]

function panel(canManage = true, records = rows) {
  const requests = []
  const deps = { ...events, EventBranch: {}, workforceRequest: async (...args) => { requests.push(args) } }
  const source = parse('modules/ProjectEventNodes').script.content.replace(/^import .*$/gm, '').replace('export default', 'return')
  const options = new Function(...Object.keys(deps), source)(...Object.values(deps))
  const vm = new Vue({ ...options, propsData: { rows: records, projectId: 18, projectName: '测试项目', canManage } })
  vm.$message = { success() {}, warning() {}, error(e) { throw Error(e) } }
  return { vm, requests }
}

test('event tab is reachable only with a space grant on either kind of project', () => {
  for (const name of ['index', 'modules/EventBranch', 'modules/ProjectEventNodes']) {
    assert.deepEqual(compiler.compile(parse(name).template.content).errors, [])
  }
  assert.match(parse('index').template.content, /v-if="info.canViewEvents" key="events" tab="事件节点"/)
  for (const recruitmentRequired of [true, false]) {
    const project = { recruitmentRequired }
    assert.equal(authorizedProjectSpaceTab('events', { project }), 'overview')
    assert.equal(authorizedProjectSpaceTab('events', { project, canViewEvents: true }), 'events')
  }
})

test('the project anchors the default diagram even without events, and the list shares the hierarchy', () => {
  const template = parse('modules/ProjectEventNodes').template.content
  assert.match(parse('index').template.content, /:project-name="project.name"/)
  const { render, staticRenderFns } = compiler.compileToFunctions(template)
  const { vm } = panel(true, [])
  vm.$options.staticRenderFns = staticRenderFns
  const nodes = vnode => [vnode, ...(vnode.children || []).flatMap(nodes)]
  const empty = nodes(render.call(vm))
  assert.ok(empty.some(node => node.data?.staticClass === 'project-root'))
  assert.ok(empty.some(node => node.text === '测试项目'))
  assert.ok(empty.some(node => node.text === '添加首个主节点'))
  vm.$destroy()

  const { vm: populated } = panel(true, rows.map(row => row.id === 3 ? { ...row, parentId: '1' } : row))
  assert.equal(populated.diagram, true)
  assert.deepEqual(populated.tree.map(row => row.id), [1, 5])
  populated.toggleAll()
  populated.view = 'list'
  assert.equal(populated.diagram, false)
  assert.deepEqual([...populated.collapsed], [1, 3])
  populated.toggleAll()
  assert.equal(populated.collapsed.length, 0)
  populated.inspectedId = 3
  assert.equal(populated.parentName, '项目启动')
  populated.open(null, populated.inspected)
  assert.equal(populated.inspected, null)
  assert.equal(populated.draft.parentId, '1')
  populated.$destroy()
})

test('a filtered-out child still protects its parent, and a read-only viewer can inspect a nested event', () => {
  const { vm } = panel()
  vm.status = 'doing'
  vm.inspectedId = 1
  assert.equal(vm.parentName, '测试项目')
  assert.equal(vm.inspected.childCount, 2)
  vm.confirmDelete(vm.inspected)
  assert.equal(vm.removing, null)
  vm.$destroy()
  const { vm: reader } = panel(false)
  reader.inspectedId = 4
  assert.equal(reader.inspected.nodeName, '补材料')
  assert.equal(reader.parentName, '人员到岗')
  reader.open(null, reader.inspected)
  assert.equal(reader.draft, null)
  reader.$destroy()
})

test('sorts siblings and keeps ancestor context when filtering a grandchild', () => {
  const { vm } = panel()
  assert.deepEqual(vm.tree[0].children.map(n => n.id), [3, 2])
  assert.equal(vm.branches.length, 2)
  vm.toggle(1)
  assert.equal(vm.folded, false)
  vm.toggle(3)
  assert.equal(vm.folded, true)
  vm.resetFilters()
  vm.type = '自定义'
  vm.keyword = '补材料'
  vm.status = 'planned'
  assert.equal(vm.visible.length, 1)
  assert.equal(vm.visible[0].contextOnly, true)
  assert.equal(vm.visible[0].children[0].children[0].id, 4)
  vm.resetFilters()
  vm.status = 'doing'
  assert.equal(vm.visible[0].children.length, 0)
  assert.equal(vm.visible[0].childCount, 2)
  vm.confirmDelete(vm.visible[0])
  assert.equal(vm.removing, null)
  vm.open(null, vm.tree[0])
  assert.deepEqual(vm.parents.map(option => option.value), ['5'])
  vm.$destroy()
})

test('saves a child and moves and deletes a leaf with project and revision intact', async () => {
  const { vm, requests } = panel()
  let updates = 0
  vm.$on('changed', () => updates++)
  vm.open(rows[0])
  await vm.save()
  assert.equal(requests.length, 0)
  Object.assign(vm.draft, { nodeName: ' 开会 ', eventAt: '2026-12-28 08:00', eventType: '回访' })
  await vm.save()
  assert.deepEqual(requests[0].slice(0, 3), [18, '/space/events', 'post'])
  assert.equal(requests[0][3].parentId, 2)
  assert.equal(requests[0][3].nodeName, '开会')
  vm.open(null, rows[3])
  vm.draft.parentId = undefined
  await vm.save()
  assert.deepEqual(requests[1].slice(0,3), [18, '/space/events/4', 'put'])
  assert.equal(requests[1][3].parentId, null)
  assert.equal(requests[1][3].revision, 1)
  vm.confirmDelete(rows[3])
  await vm.remove()
  assert.deepEqual(requests[2].slice(0,3), [18, '/space/events/4?revision=1', 'delete'])
  assert.equal(updates, 3)
  vm.$destroy()
})

test('read-only users cannot open a form or start a mutation', async () => {
  const { vm, requests } = panel(false)
  vm.open()
  assert.equal(vm.draft, null)
  vm.confirmDelete(rows[3])
  assert.equal(vm.removing, null)
  await vm.save()
  await vm.remove()
  assert.equal(requests.length, 0)
  vm.$destroy()
})
