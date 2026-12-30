import assert from 'node:assert/strict'
import fs from 'node:fs'
import { createRequire } from 'node:module'
import test from 'node:test'
import { parse } from '@babel/parser'
import compiler from 'vue-template-compiler'

const require = createRequire(import.meta.url)
const Vue = require('vue')
const read = file => fs.readFileSync(new URL('../../src/views/enterprise/hr/' + file, import.meta.url), 'utf8')
function member(file, section, name, dependencies = {}) {
  const source = compiler.parseComponent(read(file)).script.content
  const ast = parse(source, { sourceType: 'module' })
  const definition = ast.program.body.find(node => node.type === 'ExportDefaultDeclaration').declaration
  const property = definition.properties.find(node => node.key.name === section)
  const target = name ? property.value.properties.find(node => node.key.name === name) : property
  return new Function(...Object.keys(dependencies), 'return ({' + source.slice(target.start, target.end) + '}).' + (name || section))(...Object.values(dependencies))
}

test('omitted archive dates remain reactive when picked, cleared and loaded again', async () => {
  const vm = new Vue({
    data: member('employees.vue', 'data', null, { statusNames: {}, eventNames: {} }),
    methods: { setEmployee: member('employees.vue', 'methods', 'setEmployee') }
  })
  const response = { userId: 4, employeeNo: 'EMP4' }
  vm.setEmployee(response)
  assert.equal('entryDate' in response, false, 'normalization must not mutate the API response')
  const changes = []
  for (const field of ['entryDate', 'regularDate', 'contractStart', 'contractEnd']) {
    assert.equal(vm.employee[field], null)
    vm.$watch(() => vm.employee[field], value => changes.push([field, value]))
    Vue.set(vm.employee, field, '2026-11-05')
    await Vue.nextTick()
    Vue.set(vm.employee, field, null)
    await Vue.nextTick()
  }
  assert.equal(changes.length, 8, 'both choosing and clearing each optional date must notify the view')
  vm.setEmployee({ ...response, entryDate: '2026-11-05T00:00:00+08:00' })
  await Vue.nextTick()
  assert.equal(vm.employee.entryDate, '2026-11-05', 'dates must keep their original calendar day')
  assert.equal(vm.employee.regularDate, null)
  vm.$destroy()
})

test('loading an archive establishes empty date fields before displaying the form', async () => {
  const response = { userId: 4, employeeNo: 'EMP4' }
  const vm = {
    profileFields: [{ key: 'entryDate', date: true }, { key: 'regularDate', date: true }],
    setEmployee: member('employees.vue', 'methods', 'setEmployee')
  }
  await member('employees.vue', 'methods', 'open', { hr: async () => ({ data: response }) }).call(vm, { userId: 4 })
  assert.equal(vm.employee.entryDate, null)
  assert.equal(vm.employee.regularDate, null)
  assert.equal(vm.tab, 'profile')
})

test('empty attendance month neither crashes the calendar nor sends an unbounded request', async () => {
  const vm = { period: null, batches: [{}], batchId: 1, detail: {} }
  assert.equal(member('AttendanceWorkspace.vue', 'computed', 'dayCount').call(vm), 0)
  let requests = 0
  await member('AttendanceWorkspace.vue', 'methods', 'load', { hr: () => { requests++; throw new Error('unexpected request') } }).call(vm)
  assert.equal(requests, 0)
  assert.deepEqual(vm.batches, [])
  assert.equal(vm.detail, null)
  assert.equal(member('AttendanceWorkspace.vue', 'computed', 'dayCount').call({ period: '2024-02' }), 29)
})

test('generating payroll after clearing the list filter still uses a valid month and resets attendance', async () => {
  const calls = []
  const vm = {
    period: null,
    guard: async () => true,
    loadGenerateData: async () => { calls.push('load') }
  }
  await member('PayrollWorkspace.vue', 'methods', 'openGenerate').call(vm, 'generate')
  assert.match(vm.generateForm.period, /^[0-9]{4}-[0-9]{2}$/)
  assert.equal(vm.generateVisible, true)
  assert.deepEqual(calls, ['load'])
  assert.equal(vm.generateForm.attendanceId, undefined)
  assert.equal(vm.generateForm.ruleSource, 'company')
  const template = compiler.parseComponent(read('PayrollWorkspace.vue')).template.content
  assert.match(template, /v-model="generateForm.period"[^>]*:allow-clear="false"/)
})

test('internal commission guidance opens the selected month only after checking commission access', async () => {
  const destinations=[],checks=[]
  const vm={period:'2026-12',detail:null,generateVisible:true,generateForm:{period:'2026-11'},checkModuleAction:async request=>{checks.push(request);return false},$router:{push:async target=>destinations.push(target)}}
  const open=member('PayrollWorkspace.vue','methods','openCommission')
  await open.call(vm);assert.equal(vm.generateVisible,true);assert.equal(destinations.length,0)
  vm.checkModuleAction=async()=>true
  await open.call(vm);assert.equal(vm.generateVisible,false);assert.deepEqual(destinations[0],{path:'/finance/commission',query:{period:'2026-11'}})
  await open.call(vm);assert.deepEqual(destinations[1],{path:'/finance/commission',query:{period:'2026-12'}})
  assert.equal(checks[0].module,'commission')
})

test('viewing internal payroll filters the existing list without generating a wage table', async () => {
  let loaded=0
  const vm={period:'2026-12',batchType:'project',detail:{id:23,batchType:'project'},load:async()=>{loaded++}}
  await member('PayrollWorkspace.vue','methods','viewRegularPayroll').call(vm)
  assert.equal(vm.batchType,'regular');assert.equal(vm.detail,null);assert.equal(vm.period,'2026-12');assert.equal(loaded,1)
})

test('internal wage generation remains permission-checked before opening or loading the dialog', async () => {
  const vm={generateVisible:false,guard:async()=>false,loadGenerateData:async()=>{throw new Error('Unauthorized generation dialog')}}
  await member('PayrollWorkspace.vue','methods','openGenerate').call(vm,'generate')
  assert.equal(vm.generateVisible,false)
})

test('payroll details open the selected batch in a separate sheet and clear selections on close', async () => {
  const file = 'PayrollWorkspace.vue'
  const template = compiler.parseComponent(read(file)).template.content
  assert.match(template, /<a-drawer\s+:visible="!!detail"[\s\S]*?data-source="items"[\s\S]*?<\/a-drawer>/)
  const detail = { id: 31, batchType: 'project', rows: [{ id: 9, snapshot: { nickName: '员工甲' } }] }
  const vm = { detail: null, openingId: null, selectedPaymentIds: [1], selectedVerifyIds: [2] }
  const open = member(file, 'methods', 'open', { hr: async path => {
    assert.equal(path, '/payroll/31')
    return { data: detail }
  } })
  await open.call(vm, 31)
  assert.equal(member(file, 'computed', 'items').call(vm)[0].employeeName, '员工甲')
  assert.deepEqual(vm.selectedVerifyIds, [])
  const close = member(file, 'methods', 'closePayroll')
  vm.selectedItem = detail.rows[0]
  close.call(vm)
  assert.equal(vm.detail, detail)
  vm.selectedItem = null
  vm.selectedVerifyIds = [9]
  close.call(vm)
  assert.equal(vm.detail, null)
  assert.deepEqual(vm.selectedVerifyIds, [])
})

test('generation keeps the sheet and selected inputs on failure, displays each issue and clears them on retry', async () => {
  const file = 'PayrollWorkspace.vue'
  const vm = {
    detail: { id: 12, revision: 3 }, generateMode: 'recalculate', generateVisible: true,
    ruleFields: [], generateForm: { period: '2026-12', attendanceId: 6, ruleSource: 'original' },
    clearGenerateError: member(file, 'methods', 'clearGenerateError'),
    $message: { success() {} }, $nextTick() {}, load() {}
  }
  const issues = [{ employeeNo: 'UMM1', employeeName: '员工甲', reason: '缺少任职期间' }]
  const failed = member(file, 'methods', 'generate', { hr: async (path, method, body, inline) => {
    assert.equal(path, '/payroll/12/recalculate')
    assert.equal(method, 'post')
    assert.equal(body.attendanceId, 6)
    assert.equal(inline, true)
    throw Object.assign(new Error('资料不全'), { code: 409, data: { issues } })
  } })
  await failed.call(vm)
  assert.equal(vm.detail.revision, 3)
  assert.equal(vm.generateVisible, true)
  assert.equal(vm.busy, false)
  assert.deepEqual(vm.generateIssues, issues)
  await member(file, 'methods', 'generate', { hr: async () => { throw new Error('SQL error') } }).call(vm)
  assert.doesNotMatch(vm.generateError, /SQL/)
  assert.deepEqual(vm.generateIssues, [])
  await member(file, 'methods', 'generate', { hr: async () => ({ data: { id: 12, period: '2026-12', revision: 4 } }) }).call(vm)
  assert.equal(vm.generateError, '')
  assert.equal(vm.detail.revision, 4)
  assert.equal(vm.generateVisible, false)
})
