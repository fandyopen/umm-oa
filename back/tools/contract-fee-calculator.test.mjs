import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import compiler from 'vue-template-compiler'
import { serviceFeeRuleDefinition, managementFeeUnit, feeUnitKey } from '../../src/views/eos/crm/contract/serviceFeeRules.js'
import { calculateProjectEstimate, newEstimateInput } from '../../src/views/eos/delivery/costEstimates/calculator.js'

test('project estimate template compiles after retiring the contract calculator', () => {
  const source = fs.readFileSync(new URL('../../src/views/eos/delivery/costEstimates/index.vue', import.meta.url), 'utf8')
  assert.deepEqual(compiler.compile(compiler.parseComponent(source).template.content).errors, [])
})
test('dictionary codes retain calculations after option labels are edited', () => {
  for (const code of ['Fee6', 'fee6']) {
    assert.equal(serviceFeeRuleDefinition(code).management, true)
    const input = { invoiceMode: 'detail', serviceFeeRule: code, managementFeeUnit: 'h', serviceFeePercent: 5, lines: [{ quantity: 24, unitPrice: 10, baseAmount: 1000 }], costs: { confirmed: true } }
    assert.equal(calculateProjectEstimate(input, {}).invoiceAmount, 290)
  }
  assert.equal(feeUnitKey(managementFeeUnit('per_hour')), 'hour')
})
test('new plans use project settings and start without a fabricated invoice or confirmed costs', () => {
  const input = newEstimateInput({ serviceFeeRule: 'fee6', managementFeeUnit: 'h', config: { serviceFeePercent: 3, pricingMode: 'bundled' } })
  assert.equal(input.serviceFeePercent, 3)
  assert.equal(input.pricingMode, 'separate')
  assert.equal(input.invoiceAmount, undefined)
  assert.equal(input.costs.confirmed, false)
})
