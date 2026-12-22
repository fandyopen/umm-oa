import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import compiler from 'vue-template-compiler'
import { isHandoverHandling, handoverHandlingLocation } from '../../src/utils/handoverWorkflow.js'

function component(path, deps) {
  const parsed = compiler.parseComponent(fs.readFileSync(new URL('../../src/' + path, import.meta.url), 'utf8'))
  assert.deepEqual(compiler.compile(parsed.template.content).errors, [])
  return new Function(...Object.keys(deps), parsed.script.content.replace(/^import .*$/gm, '').replace('export default', 'return'))(...Object.values(deps))
}

test('handling destination identifies business tasks and rejects invalid handover IDs', () => {
  const task = { nodeType: 'handling', form: { standaloneHandover: true, handoverId: 3 } }
  assert.equal(isHandoverHandling(task), true)
  assert.equal(isHandoverHandling({ ...task, nodeType: 'approval' }), false)
  assert.equal(isHandoverHandling({ ...task, nodeType: 'notify' }), false)
  assert.deepEqual(handoverHandlingLocation(task), { path: '/delivery/handovers', query: { handleId: '3' } })
  assert.throws(() => handoverHandlingLocation({ form: { handoverId: '../3' } }))
})

test('responsibility fields belong to the handover sheet and only the active approver can edit', async () => {
  const calls = [], emitted = []
  const options = component('views/eos/delivery/components/HandoverWorkflowFields.vue', { HandoverView: {}, handoverHandlingLocation, deliveryRequest: async (path, params) => { calls.push(params); return { data: { rows: [{ id: 60 }] } } } })
  const vm = { row: {}, task: { canApprove: true, instanceId: 'i', taskId: 't', approvalEditableFields: ['projectOperatorUserId'] }, ...options.methods, $emit: (name, value) => emitted.push(value) }
  Object.assign(vm, options.data.call(vm))
  Object.defineProperty(vm, 'editable', { get: () => options.computed.editable.call(vm) })
  await vm.load()
  assert.equal(calls[0].project, true)
  vm.form.projectOperatorUserId = 60; vm.emit()
  assert.deepEqual(emitted.at(-1), { projectOperatorUserId: 60 })
  vm.task = { ...vm.task, canApprove: false, canHandle: true }
  assert.deepEqual(vm.editable, [], '办理人员不能通过同一表单改写审批人指定的人选')
  await vm.load(); assert.equal(calls.length, 1)
  assert.deepEqual(emitted.at(-1), {})
})

test('dedicated handling submits a business operation with optional opinion and protects return and duplicate actions', async () => {
  const requests = [], notices = [], done = []
  const options = component('views/eos/delivery/components/HandoverHandling.vue', { HandoverWorkflowFields: {}, ProcessHistory: {}, withModuleContexts: () => ({}), handoverRequest: async (...args) => { requests.push(args) }, deliveryRequest: async () => ({ data: [] }) })
  const vm = { task: { canHandle: true, taskId: 'task', instanceId: 'instance', form: { handoverId: 3 } }, ...options.methods, $message: { warning: text => notices.push(text), success() {}, error: assert.fail }, $emit: name => done.push(name) }
  Object.assign(vm, options.data.call(vm))
  Object.defineProperty(vm, 'row', { get: () => options.computed.row.call(vm) })
  await vm.send(false); assert.equal(requests.length, 0); assert.equal(notices.length, 1)
  vm.form.projectId = 19; await vm.send(true)
  assert.equal(requests[0][0], '/handovers/3/handle')
  assert.equal(requests[0][2].completionNote, '')
  assert.equal(requests[0][2].projectId, 19)
  assert.equal(done[0], 'done')
  vm.submitting = true; await vm.send(true); assert.equal(requests.length, 1)
  vm.submitting = false; vm.task.canHandle = false; await vm.send(true); assert.equal(requests.length, 1)
})

test('backoffice edits the executor in the business form and submits through handling', async () => {
  const requests = [], messages = []
  const options = component('views/eos/delivery/components/HandoverHandling.vue', { HandoverWorkflowFields: {}, ProcessHistory: {}, withModuleContexts: () => ({}), handoverRequest: async (...args) => requests.push(args), deliveryRequest: async () => ({ data: [] }) })
  const vm = { task: { canHandle: true, handlingAction: 'assign_executor', taskId: 'backoffice', instanceId: 'second-flow', form: { handoverId: 3, projectId: 19 } }, ...options.methods, $message: { warning: text => messages.push(text), success() {}, error: assert.fail }, $emit() {}, $set: (target, key, value) => { target[key] = value } }
  Object.assign(vm, options.data.call(vm))
  for (const [key, getter] of Object.entries(options.computed)) Object.defineProperty(vm, key, { get: () => getter.call(vm) })
  vm.submit(); assert.equal(requests.length, 0); assert.equal(messages[0], '请选择执行人')
  vm.updateFields({ handlerUserId: 72 }); await vm.send(true)
  assert.equal(requests[0][0], '/handovers/3/handle'); assert.equal(requests[0][2].handlerUserId, 72)
})

test('manager confirmation starts the separate assign action with the displayed revision', async () => {
  const requests = [], warnings = []
  const options = component('views/eos/delivery/handovers/index.vue', { HandoverEditor: {}, HandoverView: {}, HandoverHandling: {}, BusDetail: {}, withModuleContexts: () => ({}), handoverDraft: value => value, deliveryRequest: async () => ({ data: [] }), handoverRequest: async (...args) => requests.push(args) })
  const vm = { ...options.data(), ...options.methods, assigning: { id: 3, revision: 7 }, $message: { warning: text => warnings.push(text), success() {}, error: assert.fail }, load: async () => {} }
  await vm.confirmAssignment(); assert.equal(requests.length, 0)
  vm.assignmentOwner = 61; vm.load = async () => {}; await vm.confirmAssignment()
  assert.deepEqual(requests[0], ['/handovers/3/assign', 'post', { revision: 7, projectOperatorUserId: 61 }])
  assert.equal(vm.assigning, null)
})
