import assert from 'node:assert/strict'
import fs from 'node:fs'
import { createRequire } from 'node:module'
import test from 'node:test'
import compiler from 'vue-template-compiler'
import { serviceFeeRuleDefinition, managementFeeUnit, feeUnitKey, settlementTemplateForRule } from '../../src/views/eos/crm/contract/serviceFeeRules.js'

const Vue = createRequire(import.meta.url)('vue')
const file = 'src/views/eos/crm/contract/feeCalculator/index.vue'
const source = fs.readFileSync(new URL('../../' + file, import.meta.url), 'utf8')
const parsed = compiler.parseComponent(source)
const dependencies = { getDicts: async () => ({ data: [] }), SettlementEstimate: {}, serviceFeeRuleDefinition, managementFeeUnit, feeUnitKey }
const options = new Function(...Object.keys(dependencies), parsed.script.content.replace(/^import .*$/gm, '').replace('export default', 'return'))(...Object.values(dependencies))
const makeVm = () => new Vue(options)

test('percentage rule calculates service fee from the agreed base and rate, separate from wage basis', () => {
  const vm = makeVm()
  vm.ruleOptions = [{ dictValue: 'fixed_percent', dictLabel: '固定百分比' }]
  vm.ruleValue = 'fixed_percent'
  const row = { serviceBase: 100000, servicePercent: 5, wageUnitPrice: 10, headcount: 10, quantity: 10, insurancePerPerson: 0 }
  assert.equal(vm.serviceFee(row), 5000)
  assert.equal(vm.wageTotal(row), 0)
  vm.wageUnit = 'hour'
  assert.equal(vm.wageTotal(row), 1000)
  assert.equal(vm.invoiceAmount(row), 6000)
  assert.ok(vm.columns.some(column => column.key === 'serviceBase'))
  assert.ok(!vm.columns.some(column => column.key === 'serviceUnitPrice'))
  assert.ok(vm.columns.some(column => column.key === 'headcount' && column.title === '工资人数'))
  vm.$destroy()
})

test('hourly rate multiplies price, people and hours; per-occasion rate uses actual person-service count', () => {
  const vm = makeVm()
  const row = { serviceUnitPrice: 10, headcount: 10, quantity: 10 }
  vm.ruleOptions = [{ dictValue: 'per_hour', dictLabel: '元/人/小时' }]
  vm.ruleValue = 'per_hour'
  assert.equal(vm.serviceFee(row), 1000)
  vm.ruleOptions = [{ dictValue: 'per_occasion', dictLabel: '元/人/次' }]
  vm.ruleValue = 'per_occasion'
  assert.equal(vm.serviceFee(row), 100)
  vm.$destroy()
})

test('calculator view template compiles', () => {
  const template = compiler.compile(parsed.template.content)
  assert.deepEqual(template.errors, [])
})

test('dictionary codes keep management and combined calculations working after labels are renamed', () => {
  const vm = makeVm()
  vm.ruleOptions = [{ dictValue: 'Fee1', dictLabel: '管理费新名称' }, { dictValue: 'Fee5', dictLabel: '代发比例' }, { dictValue: 'Fee6', dictLabel: '组合方案新名称' }]
  vm.unitOptions = [{ dictValue: 'h', dictLabel: '小时计费' }, { dictValue: 'c', dictLabel: '按次计费' }]
  vm.ruleValue = 'Fee6'
  vm.managementUnitValue = 'h'
  const row = { serviceUnitPrice: 10, headcount: 3, quantity: 8, serviceBase: 1000, servicePercent: 5, wageUnitPrice: 10 }
  assert.equal(vm.serviceFee(row), 290)
  assert.equal(vm.selectedRule.unitLabel, '小时计费')
  assert.ok(vm.columns.some(column => column.key === 'serviceBase'))
  assert.ok(vm.columns.some(column => column.key === 'serviceUnitPrice'))
  vm.ruleValue = 'Fee5'
  vm.ruleChanged()
  assert.equal(vm.managementUnitValue, undefined)
  assert.equal(vm.serviceFee(row), 50)
  assert.ok(!vm.columns.some(column => column.key === 'serviceUnitPrice'))
  vm.ruleValue = 'Fee1'
  vm.managementUnitValue = 'c'
  assert.equal(vm.serviceFee(row), 80)
  assert.equal(vm.wageTotal(row), 80)
  vm.$destroy()
})


test('settlement estimate exposes editable template cells and shares finance calculation', async () => {
  const shared = await import('../../src/views/eos/crm/finance/settlementTemplates.js')
  const source = fs.readFileSync(new URL('../../src/views/eos/crm/contract/feeCalculator/SettlementEstimate.vue', import.meta.url), 'utf8')
  const parsed = compiler.parseComponent(source)
  const compiled = compiler.compile(parsed.template.content)
  assert.deepEqual(compiled.errors, [])
  const deps = { ...shared, serviceFeeRuleDefinition, settlementTemplateForRule, getDicts: async () => ({ data: [] }), listContractSettlementOptions: async () => ({ data: [] }), downloadSettlementTemplate: () => {}, XLSX: {} }
  const options = new Function(...Object.keys(deps), parsed.script.content.replace(/^import .*$/gm, '').replace('export default', 'return'))(...Object.values(deps))
  const vm = new Vue(options)
  vm.config.serviceFeePercent = 1
  Object.assign(vm.details.lines[0], { baseAmount: 66978.33, payableAmount: 66978.33 })
  assert.equal(vm.result.amount, 67648.11)
  assert.equal(vm.result.serviceFeeAmount, 669.78)
  vm.contracts = [{ id: 7, billingMode: 'fixed', serviceType: 'pure_recruitment_agency', settlementTemplate:'person_acceptance_amount', serviceConfig: {} }]
  vm.contractId = 7
  vm.applyContract()
  assert.equal(vm.template, 'person_acceptance_amount')
  assert.equal(vm.details.lines.length, 1)
  const renderOptions = { ...options, render: new Function(compiled.render), staticRenderFns: compiled.staticRenderFns.map(body => new Function(body)) }
  const rendered = new Vue(renderOptions)._render()
  const table = rendered.children.find(node => node.tag === 'a-table')
  assert.ok(table.data.scopedSlots.baseAmount(null, vm.details.lines[0]))
  vm.$destroy()
})
