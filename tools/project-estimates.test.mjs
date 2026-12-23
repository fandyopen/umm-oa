import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import { calculateProjectEstimate, newEstimateInput, estimatePeriod, canBundleEstimate } from '../src/views/eos/delivery/costEstimates/calculator.js'
const cases = JSON.parse(fs.readFileSync(new URL('../back/src/test/resources/project-estimate-cases.json', import.meta.url), 'utf8'))
for (const row of cases) test(row.name, () => { const result = calculateProjectEstimate(row.input, row.config); assert.equal(result.error, undefined); for (const [key, value] of Object.entries(row.expected)) assert.equal(result[key], value, key) })
test('missing manual amount stays empty; invalid amounts and units cannot be silently treated as zero', () => {
  assert.equal(calculateProjectEstimate({ invoiceMode: 'manual' }).invoiceAmount, null)
  for (const value of [-1, 'NaN', Infinity, '1.234']) assert.ok(calculateProjectEstimate({ invoiceAmount: value }).error)
  assert.ok(calculateProjectEstimate({ invoiceMode: 'detail', serviceFeeRule: 'fee1' }).error)
  assert.ok(calculateProjectEstimate({ invoiceAmount: 10, costs: { grossWages: 10, incomeTaxAmount: 11 } }, { payrollService: true }).error)
})

test('only pure unit pricing supports bundled quotes and missing amounts remain distinct from zero',()=>{
 for(const rule of ['fee5','fee6','fee7','unknown']){
  const result=calculateProjectEstimate({invoiceMode:'detail',serviceFeeRule:rule,managementFeeUnit:'m',pricingMode:'bundled',lines:[{quantity:1,unitPrice:10,baseAmount:5000,fixedFeeAmount:100}],customerPayrollAmount:5000},{payrollService:true});assert.match(result.error,/综合含税报价/)
 }
 assert.equal(canBundleEstimate('Fee1'),true);assert.equal(canBundleEstimate('fee6'),false)
 assert.match(calculateProjectEstimate({invoiceMode:'detail',serviceFeeRule:'fee1',managementFeeUnit:'h',lines:[{quantity:null,unitPrice:10}]}).error,/补充/)
 assert.equal(calculateProjectEstimate({invoiceMode:'detail',serviceFeeRule:'fee1',managementFeeUnit:'h',lines:[{quantity:0,unitPrice:10}]}).invoiceAmount,0)
 assert.equal(calculateProjectEstimate({invoiceMode:'manual',invoiceAmount:100,serviceFeeRule:'fee1',lines:[{quantity:null,unitPrice:null}]}).invoiceAmount,100)
})

test('project positions provide editable references without treating initial headcount as billable work',()=>{
 const input=newEstimateInput({serviceFeeRule:'Fee1',managementFeeUnit:'h',positions:[{name:'配送员',referenceHeadcount:8,location:'广州',remark:'交接说明'}]});assert.equal(input.lines[0].name,'配送员');assert.equal(input.lines[0].referenceHeadcount,8);assert.equal(input.lines[0].quantity,null);assert.equal(input.lines[0].unitPrice,null);assert.equal(input.lines[0].location,'广州')
 input.lines[0].quantity=3;input.lines[0].unitPrice=20;input.invoiceMode='detail';assert.equal(calculateProjectEstimate(input).invoiceAmount,60)
})

test('service-period warnings include boundary months and permit renewal forecasts',()=>{
 const project={projectStartDate:'2026-12-15',projectEndDate:'2027-12-20'};assert.equal(estimatePeriod(project,'2026-12').outside,false);assert.equal(estimatePeriod(project,'2027-12').outside,false);assert.equal(estimatePeriod(project,'2028-01').outside,true);assert.equal(estimatePeriod(project,'2026-11').outside,true);assert.equal(estimatePeriod({},'2026-12').outside,false)
})
