import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import { createRequire } from 'node:module'
import { statementAccountingPreview, statementAccountingDisplay } from '../../src/views/eos/crm/finance/statementAccounting.js'
const require = createRequire(import.meta.url)
const Vue = require('vue')
const compiler = require('vue-template-compiler')
const source = fs.readFileSync(new URL('../../src/views/eos/crm/finance/modules/StatementAccountingDialog.vue', import.meta.url), 'utf8')
const parsed = compiler.parseComponent(source)
const options = new Function('financeMoney', 'statementAccountingPreview', parsed.script.content.replace(/^import .*$/gm, '').replace('export default', 'return'))(value => Number(value || 0).toFixed(2), statementAccountingPreview)

test('profit uses the server confirmed bill basis, direct cost and tax with exact cents', () => {
  assert.deepEqual(statementAccountingPreview({ accountingBasisAmount: '0.30' }, { directCostAmount: '0.10', accountingTaxAmount: '0.20', commissionBasis: 'gross_margin' }), { grossMargin: '0.00', commissionableAmount: '0.00' })
  assert.deepEqual(statementAccountingPreview({ accountingBasisAmount: 50000 }, { directCostAmount: 44000, accountingTaxAmount: 1000, commissionBasis: 'gross_margin' }), { grossMargin: '5000.00', commissionableAmount: '5000.00' })
})

test('loss is visible; service-fee commission remains an explicit separate choice', () => {
  const statement = { accountingBasisAmount: 100 }
  const form = { directCostAmount: 110, accountingTaxAmount: 2, commissionBasis: 'gross_margin', serviceFeeAmount: 10 }
  assert.deepEqual(statementAccountingPreview(statement, form), { grossMargin: '-12.00', commissionableAmount: '0.00' })
  assert.equal(statementAccountingPreview(statement, { ...form, commissionBasis: 'service_fee' }).commissionableAmount, '10.00')
  assert.match(statementAccountingPreview(statement, { ...form, serviceFeeAmount: 101 }).error, /不能超过/)
  assert.match(statementAccountingPreview(statement, { ...form, directCostAmount: undefined }).error, /请填写/)
  assert.match(statementAccountingPreview(statement, { ...form, accountingTaxAmount: '0.001' }).error, /两位小数/)
})

test('the dialog emits editable inputs and the bill snapshot, excluding derived profit', () => {
  assert.deepEqual(compiler.compile(parsed.template.content).errors, [])
  const statement = { id: 8, revision: 4, amount: 100000, invoicedAmount: 0, accountingBasisAmount: 100000, accountingBasisSource: 'statement', directCostAmount: 45000, accountingTaxAmount: 0, commissionBasis: 'gross_margin' }
  const vm = new Vue({ ...options, propsData: { statement } })
  let payload
  vm.$on('save', value => { payload = value })
  assert.equal(vm.preview.grossMargin, '55000.00')
  vm.submit()
  assert.equal(payload.revision, 4)
  assert.equal(payload.invoicedAmount, 0)
  assert.equal(payload.accountingBasisAmount, 100000)
  assert.equal(payload.grossMargin, undefined)
  assert.equal(payload.commissionableAmount, undefined)
  vm.$destroy()
})

test('forecast and busy state stay explicit and duplicate submissions are blocked', () => {
  const vm = new Vue({ ...options, propsData: { statement: { accountingBasisSource: 'estimate' }, busy: true } })
  let events = 0
  vm.$on('save', () => events++)
  vm.$on('close', () => events++)
  vm.submit()
  vm.close()
  assert.equal(events, 0)
  vm.$destroy()
})

test('saved estimates remain visible while the official commission base is zero', () => {
  const row={manualEntry:true,accountingEstimated:true,accountingSaved:true,savedAccountingBasisAmount:3000,savedGrossMargin:2500,savedCommissionableAmount:2500,commissionableAmount:0,commissionBasis:'gross_margin'}
  const shown=statementAccountingDisplay(row)
  assert.equal(shown.state,'estimate');assert.equal(shown.basisAmount,3000);assert.equal(shown.grossMargin,2500);assert.equal(shown.commissionBase,2500)
  assert.equal(row.commissionableAmount,0)
  const fee=statementAccountingDisplay({...row,savedCommissionableAmount:600,commissionBasis:'service_fee'})
  assert.equal(fee.commissionBase,600);assert.equal(fee.grossMargin,2500)
})

test('pending, true zero and stale financial facts never silently substitute one another', () => {
  assert.equal(statementAccountingDisplay({manualEntry:true,commissionableAmount:0}).commissionBase,null)
  const zero=statementAccountingDisplay({manualEntry:true,accountingConfirmed:true,savedCommissionableAmount:0,estimatedCommissionableAmount:2000,grossMargin:0})
  assert.equal(zero.state,'confirmed');assert.equal(zero.commissionBase,0)
  const stale=statementAccountingDisplay({manualEntry:true,accountingNeedsReview:true,accountingSaved:true,accountingBasisAmount:5000,savedAccountingBasisAmount:3000,savedGrossMargin:2500,savedCommissionableAmount:600,commissionableAmount:0})
  assert.equal(stale.state,'stale');assert.equal(stale.basisAmount,3000);assert.equal(stale.grossMargin,2500);assert.equal(stale.commissionBase,600)
})
