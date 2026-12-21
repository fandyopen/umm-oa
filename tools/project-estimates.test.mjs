import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import { calculateProjectEstimate } from '../src/views/eos/delivery/costEstimates/calculator.js'
const cases = JSON.parse(fs.readFileSync(new URL('../back/src/test/resources/project-estimate-cases.json', import.meta.url), 'utf8'))
for (const row of cases) test(row.name, () => { const result = calculateProjectEstimate(row.input, row.config); assert.equal(result.error, undefined); for (const [key, value] of Object.entries(row.expected)) assert.equal(result[key], value, key) })
test('missing manual amount stays empty; invalid amounts and units cannot be silently treated as zero', () => {
  assert.equal(calculateProjectEstimate({ invoiceMode: 'manual' }).invoiceAmount, null)
  for (const value of [-1, 'NaN', Infinity, '1.234']) assert.ok(calculateProjectEstimate({ invoiceAmount: value }).error)
  assert.ok(calculateProjectEstimate({ invoiceMode: 'detail', serviceFeeRule: 'fee1' }).error)
  assert.ok(calculateProjectEstimate({ invoiceAmount: 10, costs: { grossWages: 10, incomeTaxAmount: 11 } }, { payrollService: true }).error)
})
