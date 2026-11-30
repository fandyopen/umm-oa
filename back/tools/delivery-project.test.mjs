import assert from 'node:assert/strict'
import fs from 'node:fs'
import test from 'node:test'
import Vue from 'vue'
import compiler from 'vue-template-compiler'

const read = name => compiler.parseComponent(fs.readFileSync(new URL('../../src/views/eos/delivery/components/' + name + '.vue', import.meta.url), 'utf8'))
const workspace = read('DeliveryWorkspace')
const people = read('DeliveryPeople')
function component(parsed, overrides = {}) {
  const dependencies = {
    withModuleContexts: () => ({}), deliveryRequest: async () => ({ rows: [], total: 0 }), DeliveryPeople: {},
    deliveryModules: {}, projectStatuses: [], statusInfo: value => ({ label: value }), formatTime: String,
    finished: row => ['completed', 'cancelled'].includes(row.status), eventLabels: {}, ...overrides
  }
  const options = new Function(...Object.keys(dependencies), parsed.script.content.replace(/^import .*$/gm, '').replace('export default', 'return'))(...Object.values(dependencies))
  delete options.created
  delete options.watch
  options.methods = { ...options.methods, showModuleAction: () => true, checkModuleAction: async () => true }
  const vm = new Vue(options)
  const messages = []
  vm.$message = Object.fromEntries(['success', 'warning', 'error'].map(type => [type, message => messages.push({ type, message })]))
  return { vm, messages }
}

test('project detail and staffing templates compile for Vue 2', () => {
  for (const source of [workspace, people]) assert.deepEqual(compiler.compile(source.template.content).errors, [])
})
test('assignment requires explicit staff selection and retains input after a failed submission', async () => {
  const { vm, messages } = component(workspace)
  let attempts = 0
  vm.formMode = 'assign'
  vm.form = { projectId: 8, revision: 2, reason: '项目分配' }
  vm.submitConfiguredAction = async () => { attempts++; throw new Error('数据已更新') }
  await vm.save()
  assert.equal(attempts, 0)
  vm.form.ownerUserId = 27
  await vm.save()
  assert.equal(attempts, 1)
  assert.equal(vm.formMode, 'assign')
  assert.equal(vm.form.reason, '项目分配')
  assert.equal(vm.saving, false)
  assert.equal(messages.at(-1).type, 'error')
  vm.$destroy()
})
test('published approval submission refreshes server state without claiming allocation is effective', async () => {
  const { vm, messages } = component(workspace)
  let refreshed = 0, submitted
  vm.formMode = 'assign'
  vm.formRow = { name: '广州招聘项目' }
  vm.form = { projectId: 8, revision: 2, ownerUserId: 27, collaborators: [], reason: '调整分工' }
  vm.load = async () => { refreshed++ }
  vm.submitConfiguredAction = async (action, payload) => { submitted = { action, payload }; return { data: { status: 'pendingApproval' } } }
  await vm.save()
  assert.equal(submitted.action, 'assign')
  assert.equal(submitted.payload.revision, 2)
  assert.equal(vm.formMode, '')
  assert.equal(refreshed, 1)
  assert.match(messages.at(-1).message, /审批，通过后生效/)
  vm.$destroy()
})
test('read-only history and pending approvals do not expose mutation actions', () => {
  const { vm } = component(workspace)
  assert.deepEqual(vm.moreActions({ status: 'completed' }), [])
  assert.deepEqual(vm.moreActions({ status: 'active', workflowStatus: 'running' }), [])
  assert(!vm.moreActions({ status: 'pending', canAccept: false }).some(action => action.key === 'accept'))
  assert(vm.moreActions({ status: 'pending', canAccept: true }).some(action => action.key === 'accept'))
  vm.$destroy()
})
test('a delayed staff search cannot overwrite a newer search result', async () => {
  let completeOld
  const { vm } = component(people, { deliveryRequest: (_, query) => query.keyword === '旧查询' ? new Promise(resolve => { completeOld = resolve }) : Promise.resolve({ rows: [{ id: 2, name: '新查询结果' }], total: 1 }) })
  vm.keyword = '旧查询'
  const old = vm.load()
  vm.keyword = '新查询'
  await vm.load()
  completeOld({ rows: [{ id: 1, name: '旧查询结果' }], total: 1 })
  await old
  assert.equal(vm.rows[0].id, 2)
  assert.equal(vm.loading, false)
  vm.$destroy()
})
