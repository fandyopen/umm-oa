import assert from 'node:assert/strict'
import fs from 'node:fs'
import test from 'node:test'
import Vue from 'vue'
import compiler from 'vue-template-compiler'
import { newEstimateInput, newEstimateLine, newEstimateCosts, calculateProjectEstimate, estimateLineAmount } from '../../src/views/eos/delivery/costEstimates/calculator.js'
import { serviceFeeRuleDefinition, feeUnitQuantityLabel } from '../../src/views/eos/crm/contract/serviceFeeRules.js'

const read = path => fs.readFileSync(new URL('../../src/' + path, import.meta.url), 'utf8')
function component(path, dependencies) {
  const parsed = compiler.parseComponent(read(path))
  assert.deepEqual(compiler.compile(parsed.template.content).errors, [])
  const options = new Function(...Object.keys(dependencies), parsed.script.content.replace(/^import .*$/gm, '').replace('export default', 'return'))(...Object.values(dependencies))
  const vm = new Vue(options)
  vm.$message = { error: () => {}, success: () => {}, warning: () => {}, info: () => {} }
  return vm
}
const catalog = [
  { key: 'summary', summary: true, group: '财务', title: '应收台账', sources: [{ table: 'contracts' }, { table: 'records' }] },
  { key: 'contracts', table: 'contracts', group: '合同', title: '合同列表' },
  { key: 'invoice', table: 'records', group: '财务', title: '开票管理' },
  { key: 'receipt', table: 'records', group: '财务', title: '回款登记' }
]
function cleanup(overrides = {}) {
  const calls = []
  const vm = component('views/system/customerCleanup/components/BusinessLists.vue', {
    cleanupPages: async () => ({ data: catalog }),
    cleanupRows: async key => { calls.push(['rows', key]); return { data: { rows: [{ id: key, version: 2 }], columns: [], total: 1 } } },
    previewBusinessCleanup: async (key, body) => { calls.push(['preview', key, body]); return { data: { signature: 'scope', blocks: [], tables: [] } } },
    executeBusinessCleanup: async (key, body) => { calls.push(['execute', key, body]); return { data: { physicalDeleted: 1, softDeleted: 0 } } },
    ...overrides
  })
  vm.pages = catalog
  return { vm, calls }
}
test('summary tabs keep their parent and let users switch across all sources repeatedly', async () => {
  const { vm, calls } = cleanup()
  await vm.selectPage(catalog[0])
  assert.equal(vm.activeKey, 'summary'); assert.equal(vm.active.key, 'contracts')
  vm.query.keyword = 'old'; vm.query.page = 3; vm.selectRows([1], [{ id: 1, version: 4 }])
  await vm.selectSource('invoice')
  assert.equal(vm.activeKey, 'summary'); assert.equal(vm.directoryActive.title, '应收台账')
  assert.deepEqual(vm.summarySources.map(p => p.key), ['contracts', 'invoice', 'receipt'])
  assert.deepEqual(vm.selected, []); assert.equal(vm.query.keyword, ''); assert.equal(vm.query.page, 1)
  await vm.selectSource('receipt'); await vm.selectSource('contracts')
  assert.deepEqual(calls.map(c => c[1]), ['contracts', 'invoice', 'receipt', 'contracts'])
  await vm.selectSource('unknown'); assert.equal(vm.active.key, 'contracts')
  vm.$destroy()
})
test('cleanup preview and execution bind the selected source tab and lock switching until dismissed', async () => {
  const { vm, calls } = cleanup()
  await vm.selectPage(catalog[0]); await vm.selectSource('receipt')
  vm.selectRows(['receipt'], vm.rows)
  await vm.preview(false)
  assert.equal(vm.confirmation.key, 'receipt')
  await vm.selectSource('invoice'); await vm.selectPage(catalog[1])
  assert.equal(vm.active.key, 'receipt')
  await vm.execute()
  assert.equal(vm.activeKey, 'summary'); assert.equal(vm.sourceKey, 'receipt')
  const executed = calls.find(c => c[0] === 'execute')
  assert.equal(executed[1], 'receipt'); assert.equal(executed[2].records[0].id, 'receipt')
  assert.equal(executed[2].signature, 'scope')
  vm.$destroy()
})
test('late previous-tab response cannot replace the current source rows', async () => {
  let finish
  const { vm } = cleanup({ cleanupRows: key => key === 'contracts' ? new Promise(resolve => { finish = resolve }) : Promise.resolve({ data: { rows: [{ id: key }], columns: [], total: 1 } }) })
  const loading = vm.selectPage(catalog[0])
  await vm.selectSource('invoice')
  finish({ data: { rows: [{ id: 'late-contract' }], columns: [], total: 20 } })
  await loading
  assert.equal(vm.active.key, 'invoice'); assert.equal(vm.rows[0].id, 'invoice'); assert.equal(vm.total, 1)
  vm.$destroy()
})
function estimates(overrides = {}) {
  const vm = component('views/eos/delivery/costEstimates/index.vue', {
    newEstimateInput, newEstimateLine, newEstimateCosts, calculateProjectEstimate, estimateLineAmount, serviceFeeRuleDefinition, feeUnitQuantityLabel,
    estimateProject: async id => ({ data: { id, serviceFeeRule: 'Fee5', config: { serviceFeePercent: 2 } } }),
    ...overrides
  })
  vm.form = { projectId: undefined, serviceMonth: '2026-12', name: '保留名称' }
  vm.visible = true
  return vm
}
test('first project selection loads project settings without requiring a confirmation plugin', async () => {
  const vm = estimates()
  await vm.changeProject(8)
  assert.equal(vm.form.projectId, 8); assert.equal(vm.form.name, '保留名称')
  assert.equal(vm.input.serviceFeeRule, 'Fee5'); assert.equal(vm.input.serviceFeePercent, 2)
  assert.equal(vm.detailLoading, false)
  vm.$destroy()
})
test('switching projects uses the registered Ant confirmation and preserves input until confirmed', async () => {
  const vm = estimates(); await vm.setProject(8)
  vm.input.invoiceAmount = 800
  let dialog
  vm.$antdconfirm = options => { dialog = options }
  vm.changeProject(9)
  assert.equal(vm.form.projectId, 8); assert.equal(vm.input.invoiceAmount, 800)
  await dialog.onOk()
  assert.equal(vm.form.projectId, 9); assert.equal(vm.input.invoiceAmount, undefined)
  vm.close(); assert.match(dialog.title, /关闭/)
  assert.equal(vm.visible, true); dialog.onOk(); assert.equal(vm.visible, false)
  vm.$destroy()
})
test('refresh and payroll import use the same registered confirmation without silently overwriting values', async () => {
  const vm = estimates({ estimatePayrollSource: async () => ({ data: { available: true, costs: newEstimateCosts(), source: { id: 7 } } }) })
  await vm.setProject(8)
  let dialog; vm.$antdconfirm = options => { dialog = options }
  await vm.refreshProject(); assert.match(dialog.title, /重新带入/)
  await dialog.onOk(); assert.equal(vm.refreshProjectOnSave, true)
  vm.input.costs.grossWages = 999
  await vm.importPayroll(); assert.equal(vm.input.costs.grossWages, 999)
  dialog.onOk(); assert.equal(vm.input.costs.grossWages, 0); assert.equal(vm.input.payrollSource.id, 7)
  vm.$destroy()
})
