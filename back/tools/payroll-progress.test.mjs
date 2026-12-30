import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { test } from 'node:test'
import compiler from 'vue-template-compiler'

const read = file => readFileSync(new URL('../../src/views/enterprise/hr/' + file, import.meta.url), 'utf8')
const flow = new Function(read('payrollProgress.js').replace('export function', 'function') + ';return payrollProgress')()
const period = '2026-12'
const regular = { id: 8, period, batchType: 'regular', status: 'draft', employeeCount: 2, verifiedCount: 0 }
const stage = (changes = {}) => flow({ period, batch: { ...regular, ...changes } })
const paid = (changes = {}) => stage({ status: 'approved', ...changes })

test('attendance confirmation is the input to the internal payroll, not evidence of payment', () => {
  assert.equal(flow({ period }).current, 0)
  assert.equal(flow({ period, attendance: { status: 'draft' } }).current, 1)
  const ready = flow({ period, attendance: { status: 'confirmed' } })
  assert.equal(ready.current, 2)
  assert.equal(ready.action, 'generate')
  assert.equal(flow({ period, finance: true }).current, -1)
  assert.equal(flow({}).current, -1)
  assert.equal(flow({ period, unavailable: true }).current, -1)
})

test('verification, approval, rejection and stale sources resume at the correct step', () => {
  assert.equal(stage().current, 3)
  assert.equal(stage({ verifiedCount: 1 }).current, 3)
  assert.equal(stage({ verifiedCount: 2 }).current, 4)
  assert.equal(stage({ status: 'approving' }).current, 4)
  assert.equal(stage({ status: 'rejected', verifiedCount: 2 }).current, 3)
  assert.equal(stage({ attendanceChanged: true, verifiedCount: 2 }).current, 2)
  assert.equal(stage({ pendingCommissions: [{}], verifiedCount: 2 }).current, 3)
  assert.equal(stage({ accountChanges: [{}], verifiedCount: 2 }).current, 3)
})

test('publication, failed transfers and partial payments cannot complete the payroll', () => {
  assert.equal(paid({ published: 1, unsettledCount: 2, paidItemCount: 0 }).current, 5)
  assert.equal(paid({ published: 1, unsettledCount: 1, paidItemCount: 1 }).title, '部分发放')
  assert.equal(paid({ rows: [{ netAmount: 300, paidAmount: 0, payments: [{ status: 'failed' }] }] }).action, 'pay')
  assert.equal(paid({ netAmount: 300, paidAmount: 300 }).current, 5)
  assert.equal(paid({ employeeCount: 0, unsettledCount: 0 }).current, -1)
})

test('completed payroll is based on each item, with a separate zero-wage outcome', () => {
  const done = paid({ unsettledCount: 0, paymentRequiredCount: 2, published: 0 })
  assert.equal(done.current, done.steps.length)
  assert.match(done.hint, /尚未发布/)
  assert.equal(paid({ rows: [{ netAmount: '0.00', paidAmount: 0 }] }).title, '无需发放')
  assert.equal(paid({ rows: [{ netAmount: '0.10', paidAmount: 0.1 }] }).title, '已确认发薪')
  const rows = [{ netAmount: 100, paidAmount: 0 }, { netAmount: -100, paidAmount: 0 }]
  assert.equal(paid({ batchType: 'supplement', rows }).action, 'pay')
  rows.forEach(row => { row.paidAmount = row.netAmount })
  assert.equal(paid({ batchType: 'supplement', rows }).title, '差额已结清')
})

test('project pay and supplements do not report attendance steps they never used', () => {
  assert.equal(flow({ type: 'project', period }).action, 'project')
  assert.equal(stage({ batchType: 'project' }).steps[0], '项目工资资料')
  assert.equal(stage({ batchType: 'supplement' }).steps[0], '补发或扣回')
  assert.equal(stage({ batchType: 'commission', mergedIntoPayrollId: 10 }).action, 'merged')
})

test('the same progress component compiles in attendance, payroll list and payroll drawer', () => {
  for (const file of ['AttendanceWorkspace.vue', 'PayrollWorkspace.vue', 'PayrollProgress.vue']) {
    const source = compiler.parseComponent(read(file)).template.content
    assert.deepEqual(compiler.compile(source).errors, [])
    if (file === 'PayrollWorkspace.vue') assert.equal((source.match(/<payroll-progress /g) || []).length, 2)
    if (file === 'AttendanceWorkspace.vue') assert.match(source, /!selfMode && kind === 'monthly'/)
  }
})
