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
    isInternalTab: true,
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
    ruleFields: [], generateForm: { period: '2026-12', attendanceId: 6, ruleSource: 'original', reason: '考勤修正' },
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
  assert.equal(vm.generateNeedsCheck, false)
  await member(file, 'methods', 'generate', { hr: async () => ({ data: { id: 12, period: '2026-12', revision: 4 } }) }).call(vm)
  assert.deepEqual(vm.generateIssues, [])
  assert.equal(vm.generateError, '')
  assert.equal(vm.detail.revision, 4)
  assert.equal(vm.generateVisible, false)
})

test('server errors and timeouts switch payroll confirmation to a read-only status check', async () => {
  const file = 'PayrollWorkspace.vue'
  for (const [mode, error, message] of [
    ['recalculate', { response: { status: 500, data: { msg: 'SQL error' } } }, /工资表 #34.*服务器错误/],
    ['recalculate', { code: 'ECONNABORTED' }, /超时.*结果尚未确认/],
    ['generate', { code: 500, message: 'SQL error' }, /2026-12.*服务器错误/],
    ['generate', { response: { status: 504 } }, /结果尚未确认/]
  ]) {
    const calls = []
    const hr = async (path, method) => {
      calls.push([path, method])
      if (method === 'post') throw error
      return { data: { id: 34, revision: 5 } }
    }
    const vm = {
      detail: mode === 'recalculate' ? { id: 34, revision: 4 } : null,
      generateMode: mode, generateVisible: true, ruleFields: [],
      generateForm: { period: '2026-12', attendanceId: 12, ruleSource: 'original', reason: '核算测试' },
      clearGenerateError: member(file, 'methods', 'clearGenerateError'),
      checkPayrollResult: member(file, 'methods', 'checkPayrollResult'),
      open: member(file, 'methods', 'open', { hr }), $nextTick() {},
      async load() { calls.push([this.period, this.batchType]) }
    }
    const generate = member(file, 'methods', 'generate', { hr })
    await generate.call(vm)
    assert.match(vm.generateError, message)
    assert.doesNotMatch(vm.generateError, /SQL|重试/)
    assert.equal(vm.generateForm.reason, '核算测试')
    assert.equal(vm.generateVisible, true)
    assert.equal(vm.generateNeedsCheck, true)
    assert.equal(member(file, 'computed', 'generateBlocked').call(vm), false)
    assert.match(member(file, 'computed', 'generateButtonLabel').call(vm), /^查看/)
    await generate.call(vm)
    assert.equal(vm.generateVisible, false)
    assert.equal(calls.filter(([, method]) => method === 'post').length, 1)
    assert.deepEqual(calls.at(-1), ['2026-12', 'regular'])
    if (mode === 'recalculate') assert.equal(vm.detail.revision, 5)
  }
})

test('attendance uses one sheet and submits the current revision for regeneration and import', async () => {
  const file = 'AttendanceWorkspace.vue'
  const template = compiler.parseComponent(read(file)).template.content
  assert.doesNotMatch(template, /选择考勤批次|批次 #|版本 {{|考勤 #/)
  assert.match(template, /确认覆盖/)
  const row = { id: 12, period: '2026-12', kind: 'monthly', status: 'confirmed', revision: 3 }
  const vm = {
    period: row.period, kind: row.kind, loadRequest: 0, checkModuleAction: async () => true,
    loadDetail: async () => { vm.detail = row }
  }
  const hr = async () => ({ data: [{ ...row, id: 6, status: 'superseded' }, row] })
  await member(file, 'methods', 'load', { hr }).call(vm)
  assert.equal(vm.batchId, 12)
  await member(file, 'methods', 'openGenerate').call(vm)
  await member(file, 'methods', 'openImport').call(vm)
  for (const request of [vm.generateForm, vm.importContext]) {
    assert.equal(request.baseBatchId, 12)
    assert.equal(request.revision, 3)
  }
})

test('regular payroll uses the confirmed month automatically and clears it on month change', async () => {
  const file = 'PayrollWorkspace.vue'
  assert.doesNotMatch(compiler.parseComponent(read(file)).template.content, /v-model="generateForm.attendanceId"/)
  const vm = { generateRequest: 0, clearGenerateError() {}, generateMode: 'generate', generateForm: { period: '2026-12' }, applyGenerateRules() {} }
  const hr = async url => url === '/payroll' ? { data: [] } : url.endsWith('attendance-options')
    ? { data: [{ period: '2026-12', id: 12, status: 'confirmed', revision: 3 }] }
    : { data: {} }
  const load = member(file, 'methods', 'loadGenerateData', { hr })
  await load.call(vm)
  assert.equal(vm.generateForm.attendanceId, 12)
  assert.equal(vm.generateForm.attendanceRevision, 3)
  vm.generateForm.period = '2027-01'
  await load.call(vm)
  assert.equal(vm.generateForm.attendanceId, undefined)
  assert.equal(vm.generateForm.attendanceRevision, undefined)
})

test('existing monthly wages open the correct draft for review without posting a new payroll', async () => {
  const file = 'PayrollWorkspace.vue'
  const row = { id: 34, batchType: 'regular', status: 'draft', period: '2026-12', verifiedCount: 43, paidAmount: 0 }
  const calls = []
  const hr = async (path, method, params) => {
    calls.push([path, method, params])
    return { data: [{ ...row, id: 22, period: '2026-11' }, { ...row, id: 31, batchType: 'project' }, row] }
  }
  const vm = {
    generateRequest: 0, generateVisible: true, generateMode: 'generate', generateForm: { period: row.period },
    clearGenerateError: member(file, 'methods', 'clearGenerateError'),
    canRecalculate: member(file, 'methods', 'canRecalculate'),
    openRecalculation: member(file, 'methods', 'openRecalculation'),
    allowed: action => action === 'generate',
    async open(id) { assert.equal(id, 34); this.detail = row },
    async openGenerate(mode) { this.generateMode = mode }
  }
  await member(file, 'methods', 'loadGenerateData', { hr }).call(vm)
  assert.equal(member(file, 'computed', 'generateButtonLabel').call(vm), '去重新核算')
  assert.equal(member(file, 'computed', 'generateBlocked').call(vm), false)
  await member(file, 'methods', 'generate', { hr }).call(vm)
  assert.equal(vm.generateMode, 'recalculate')
  assert.deepEqual(calls, [['/payroll', 'get', { period: '2026-12', batchType: 'regular' }]])
})

test('recalculation is restricted to unpaid, unpublished internal drafts with generation access', () => {
  const file = 'PayrollWorkspace.vue'
  const check = member(file, 'methods', 'canRecalculate')
  const vm = { allowed: () => true }
  const row = { batchType: 'regular', status: 'draft', published: 0, paidAmount: 0 }
  assert.ok(check.call(vm, row))
  assert.ok(check.call(vm, { ...row, status: 'rejected' }))
  for (const change of [{ status: 'approving' }, { status: 'approved' }, { published: 1 }, { paidAmount: 1 }, { batchType: 'project' }, { batchType: 'supplement' }]) {
    assert.equal(check.call(vm, { ...row, ...change }), false)
  }
  assert.equal(check.call({ ...vm, financeMode: true }, row), false)
  assert.equal(check.call({ allowed: () => false }, row), false)
})
