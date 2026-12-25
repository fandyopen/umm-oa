import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import { createRequire } from 'node:module'
import { projectSpaceLocation } from '../../src/utils/projectPortfolio.js'
import { projectPayrollMonth } from '../../src/utils/projectSpace.js'

const require = createRequire(import.meta.url)
const compiler = require('vue-template-compiler')
const Vue = require('vue')
function component(file, dependencies) {
  const parsed = compiler.parseComponent(fs.readFileSync(new URL('../../src/views/' + file, import.meta.url), 'utf8'))
  assert.deepEqual(compiler.compile(parsed.template.content).errors, [], file)
  return new Function(...Object.keys(dependencies), parsed.script.content.replace(/^import .*$/gm, '').replace('export default', 'return'))(...Object.values(dependencies))
}
function guidance(delivery = async () => ({ data: {} }), workforce = async () => ({ data: {} })) {
  const options = component('enterprise/hr/ProjectPayrollSources.vue', { deliveryRequest: delivery, workforceRequest: workforce, projectSpaceLocation, money: String })
  const vm = new Vue({ ...options, propsData: { period: '2026-12' } })
  vm.$antdconfirm = options => options.onOk()
  vm.$message = { success() {} }
  return vm
}
const generated = { key: 'space:1', id: 1, sourceKind: 'space', projectId: 24, projectName: '测试项目', customerName: '测试客户', managerName: '项目经理', serviceMonth: '2026-12', state: 'generated', stateLabel: '已生成工资', payrollId: 23, canViewPayroll: true, canGenerate: false }

test('opening the source dialog reads selected month and explains existing payroll without generating anything', async () => {
  const reads = [], writes = [], events = []
  const vm = guidance(async (...args) => { reads.push(args); return { data: { rows: [generated], summary: { generatedCount: 1 }, scopeHint: '仅显示授权范围' } } }, async (...args) => writes.push(args))
  await vm.open()
  assert.deepEqual(reads, [['/payroll-source-overview', { period: '2026-12' }]])
  assert.match(vm.emptyReadyHint, /已有 1 份资料生成工资/)
  assert.match(vm.emptyReadyHint, /查看工资表/)
  assert.equal(vm.scopeHint, '仅显示授权范围')
  await vm.generate(generated)
  assert.deepEqual(writes, [])
  vm.$on('view', id => events.push(id))
  vm.viewPayroll(generated)
  assert.deepEqual(events, [23])
  assert.equal(vm.visible, false)
  vm.$destroy()
})

test('missing data and searches retain useful reasons and do not impersonate a successful empty request', async () => {
  const vm = guidance(async () => { throw new Error('没有工资数据范围权限') })
  await vm.open()
  assert.equal(vm.error, '没有工资数据范围权限')
  assert.equal(vm.loading, false)
  vm.records = [generated, { ...generated, key: 'other', projectName: '其他项目', customerName: '新客户', managerName: '张三' }]
  vm.keyword = '张三'
  assert.equal(vm.rows.length, 1)
  assert.equal(vm.rows[0].key, 'other')
  vm.summary = { blockedCount: 2 }
  assert.match(vm.emptyReadyHint, /具体原因/)
  vm.$destroy()
})

test('a stale response cannot replace the newly selected month or reopen a closed source dialog', async () => {
  const pending = []
  const vm = guidance((_, params) => new Promise(resolve => pending.push({ month: params.period, resolve })))
  const first = vm.open()
  vm.serviceMonth = '2027-01'
  const second = vm.load()
  pending[1].resolve({ data: { rows: [{ key: 'new-month' }], summary: { readyCount: 1 } } })
  await second
  pending[0].resolve({ data: { rows: [generated], summary: { generatedCount: 1 } } })
  await first
  assert.equal(vm.records[0].key, 'new-month')
  assert.equal(vm.summary.readyCount, 1)
  const last = vm.load()
  vm.close()
  pending[2].resolve({ data: { rows: [generated] } })
  await last
  assert.equal(vm.visible, false)
  assert.equal(vm.records.length, 0)
  vm.$destroy()
})

test('next-step links carry project month and source without creating wages or widening permissions', async () => {
  const vm = guidance(), destinations = []
  vm.$router = { push: async location => destinations.push(location) }
  vm.visible = true
  const blocked = { ...generated, state: 'returned', nextTab: 'people', canOpenProject: true }
  await vm.openProject(blocked)
  assert.deepEqual(destinations[0], { path: '/delivery/projects/24/space', query: { tab: 'people', from: 'delivery', serviceMonth: '2026-12', payrollSourceId: '1' } })
  assert.equal(vm.visible, false)
  await vm.openProject({ ...blocked, id: 0, state: 'missing_wages', canManageSource: true })
  assert.equal(destinations[1].query.payrollAction, 'create')
  await vm.openProject({ ...blocked, id: 0, state: 'missing_wages', canManageSource: false })
  assert.equal(destinations[2].query.payrollAction, undefined)
  await vm.openProject({ ...blocked, nextTab: 'monthly' })
  assert.equal(destinations[3].query.tab, 'monthly')
  assert.equal(destinations[3].query.payrollSourceId, undefined)
  await vm.openProject({ ...blocked, canOpenProject: false })
  assert.equal(destinations.length, 4)
  vm.$destroy()
})

test('internal payroll guidance reuses the selected month and leaves project wages alone', () => {
  const vm = guidance(), months = []
  vm.$on('regular', month => months.push(month))
  vm.visible = true
  vm.openRegular()
  assert.deepEqual(months, ['2026-12'])
  assert.equal(vm.visible, false)
  vm.$destroy()
})

test('generating uses the existing source-specific endpoint only after confirmation', async () => {
  for (const kind of ['space', 'legacy']) {
    const writes = [], events = [], confirmations = []
    const vm = guidance(undefined, async (...args) => { writes.push(args); return { data: { payrollId: 25 } } })
    vm.$antdconfirm = options => confirmations.push(options)
    vm.$on('generated', id => events.push(id))
    vm.generate({ ...generated, canGenerate: true, revision: 7, sourceKind: kind })
    assert.deepEqual(writes, [])
    await confirmations[0].onOk()
    assert.deepEqual(writes, [[24, kind === 'space' ? '/payroll-sources/1/generate' : '/service-forms/1/payroll', 'post', { revision: 7 }]])
    assert.deepEqual(events, [25])
    vm.$destroy()
  }
})

test('located wage sources open once, and a missing-month editor is local until explicitly saved', () => {
  const options = component('eos/delivery/components/ProjectMonthlyPayroll.vue', { XLSX: {}, workforceRequest() { throw new Error('Navigation must not write') }, withModuleContexts: () => ({}), projectPayrollMonth, previousServiceMonth: () => '2026-11' })
  const vm = new Vue({ ...options, propsData: { project: { id: 24, projectStartDate: '2026-01-01', projectEndDate: '2027-12-31' }, canManage: true } })
  vm.$route = { query: { serviceMonth: '2026-12', payrollSourceId: '1' } }
  vm.rows = [{ id: 1, status: 'draft', serviceMonth: '2026-12', details: { rows: [{ userId: 8, grossPay: 5000 }] } }]
  vm.readLocation()
  assert.equal(vm.editing.id, 1)
  vm.editing.details.rows[0].grossPay = 6000
  assert.equal(vm.rows[0].details.rows[0].grossPay, 5000)
  vm.editing = null
  vm.readLocation()
  assert.equal(vm.editing, null, 'refresh must not reopen the dismissed editor')
  vm.$route.query = { serviceMonth: '2027-01', payrollAction: 'create' }
  vm.readLocation()
  assert.equal(vm.editing.id, undefined)
  assert.equal(vm.editing.serviceMonth, '2027-01')
  vm.editing = null
  vm.$props.canManage = false
  vm.$route.query = { serviceMonth: '2027-02', payrollAction: 'create' }
  vm.readLocation()
  assert.equal(vm.editing, null, 'view-only users cannot open a create editor')
  vm.$destroy()
})

test('monthly fulfillment editing retains the month selected by HR guidance', () => {
  const options = component('eos/delivery/components/ProjectMonthlyFulfillment.vue', { workforceRequest() {}, withModuleContexts: () => ({}), previousServiceMonth: () => '2026-11', projectPayrollMonth, BusDetail: {} })
  const ctx = { project: { id: 24, projectStartDate: '2026-01-01', projectEndDate: '2027-12-31' }, info: { services: {} }, $route: { query: { serviceMonth: '2026-12' } } }
  options.methods.edit.call(ctx)
  assert.equal(ctx.editing.serviceMonth, '2026-12')
})
