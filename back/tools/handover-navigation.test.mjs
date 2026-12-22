import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import compiler from 'vue-template-compiler'
import { handoverDraft } from '../../src/views/eos/delivery/space/handoverFields.js'

const parsed = compiler.parseComponent(fs.readFileSync(new URL('../../src/views/eos/delivery/handovers/index.vue', import.meta.url), 'utf8'))
const contracts = [20, 21].map(id => ({ id, customerName: `客户${id}`, defaults: { contractId: id, serviceType: 'full_risk_transfer', partyAName: `客户${id}`, positions: [] } }))
const serviceTypes = [{ value: 'full_risk_transfer', label: '全风险转移外包' }, { value: 'partial_risk_transfer', label: '半风险转移外包' }]
function makeVm({ allowed = true, request, query = { create: '1', contractId: '20', source: 'todo' } } = {}) {
  const deps = { withModuleContexts: () => ({}), HandoverEditor: {}, HandoverView: {}, HandoverHandling: {}, handoverDraft, deliveryRequest: request || (async path => ({ data: path.endsWith('/options') ? { contracts, serviceTypes } : [{ id: 1, contractId: 20 }, { id: 2, contractId: 21 }] })) }
  const options = new Function(...Object.keys(deps), parsed.script.content.replace(/^import .*$/gm, '').replace('export default', 'return'))(...Object.values(deps))
  const warnings = [], replacements = [], checks = []
  const vm = {
    ...options.data(), ...options.methods, $route: { path: '/delivery/handovers', query, meta: { component: 'eos/delivery/handovers/index' } },
    $message: { warning: message => warnings.push(message), error: message => assert.fail(message) },
    checkModuleAction: async check => { checks.push(check); return allowed },
    $router: { replace: async location => { replacements.push(location); vm.$route.query = location.query } }
  }
  for (const [key, getter] of Object.entries(options.computed)) Object.defineProperty(vm, key, { get: () => getter.call(vm) })
  return { vm, warnings, replacements, checks }
}

test('handover destination compiles and waits for options before prefilling the reminder contract', async () => {
  assert.deepEqual(compiler.compile(parsed.template.content).errors, [])
  let finishOptions
  const ready = new Promise(resolve => { finishOptions = resolve })
  const { vm, replacements } = makeVm({ request: async path => path.endsWith('/options') ? ready : { data: [{ id: 1, contractId: 20 }, { id: 2, contractId: 21 }] } })
  const loading = vm.load()
  assert.equal(vm.visible, false)
  finishOptions({ data: { contracts, serviceTypes } })
  await loading
  assert.equal(vm.visible, true)
  assert.equal(vm.contractId, 20)
  assert.equal(vm.form.partyAName, '客户20')
  assert.equal(vm.form.serviceType, 'full_risk_transfer')
  assert.deepEqual(vm.options.serviceTypes, serviceTypes)
  assert.deepEqual(vm.filteredRows, [{ id: 1, contractId: 20 }])
  assert.deepEqual(replacements, [{ path: '/delivery/handovers', query: { contractId: '20', source: 'todo' } }])
  vm.visible = false
  await vm.readRoute()
  assert.equal(vm.visible, false, 'refreshing the filtered list must not reopen creation')
})

test('reusing the handover page switches the selected contract and clears prior editor data', async () => {
  const { vm } = makeVm()
  await vm.load()
  vm.editing = { id: 9 }
  vm.form.remark = '上一份草稿'
  vm.$route.query = { create: '1', contractId: '21' }
  await vm.readRoute()
  assert.equal(vm.contractId, 21)
  assert.equal(vm.editing, null)
  assert.equal(vm.form.remark, undefined)
  assert.equal(vm.form.partyAName, '客户21')
})

test('unavailable contracts and denied add permission do not open an unusable form', async () => {
  const missing = makeVm({ query: { create: '1', contractId: '999' } })
  await missing.vm.load()
  assert.equal(missing.vm.visible, false)
  assert.equal(missing.warnings.length, 1)
  assert.equal(missing.checks.length, 0)
  const denied = makeVm({ allowed: false })
  await denied.vm.load()
  assert.equal(denied.vm.visible, false)
  assert.equal(denied.checks[0].action, 'add')
})

test('viewing a completed handover reminder only filters records and can return to all contracts', async () => {
  const { vm, checks } = makeVm({ query: { contractId: '20', source: 'todo' } })
  await vm.load()
  assert.equal(vm.visible, false)
  assert.deepEqual(checks, [])
  assert.equal(vm.filteredRows.length, 1)
  await vm.clearContractFilter()
  assert.deepEqual(vm.$route.query, { source: 'todo' })
  assert.equal(vm.filteredRows.length, 2)
})

test('handover cooperation selector displays current dictionary labels while retaining stable codes', () => {
  const editor = compiler.parseComponent(fs.readFileSync(new URL('../../src/views/eos/delivery/space/modules/HandoverEditor.vue', import.meta.url), 'utf8'))
  assert.deepEqual(compiler.compile(editor.template.content).errors, [])
  const options = new Function(editor.script.content.replace(/^import .*$/gm, '').replace('export default', 'return'))()
  const form = { serviceType: 'full_risk_transfer', serviceTypeLabel: '历史名称' }
  const renamed = [{ value: 'full_risk_transfer', label: '已更名的风险服务' }]
  assert.deepEqual(options.computed.serviceTypeOptions.call({ form, project: {}, serviceTypes: renamed }), renamed)
  const retained = options.computed.serviceTypeOptions.call({ form, project: {}, serviceTypes: [] })
  assert.deepEqual(retained, [{ value: 'full_risk_transfer', label: '历史名称', disabled: true }])
  assert.equal(form.serviceType, 'full_risk_transfer')
})
