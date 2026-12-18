import assert from 'node:assert/strict'
import fs from 'node:fs'
import { createRequire } from 'node:module'
import test from 'node:test'
import compiler from 'vue-template-compiler'

const Vue = createRequire(import.meta.url)('vue')
const file = 'src/views/eos/crm/contract/feeCalculator/index.vue'
const source = fs.readFileSync(new URL('../../' + file, import.meta.url), 'utf8')
const parsed = compiler.parseComponent(source)
const dependencies = { getDicts: async () => ({ data: [] }) }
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
