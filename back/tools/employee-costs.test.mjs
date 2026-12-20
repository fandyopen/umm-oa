import assert from 'node:assert/strict'
import test from 'node:test'
import { employeeCost,aggregateEmployeeCosts,employeeCostFieldsFor } from '../../src/views/eos/crm/finance/employeeCosts.js'
import { calculateSettlement,calculateCustomerBill,settlementSchema } from '../../src/views/eos/crm/finance/settlementTemplates.js'
import { serviceFormView } from '../../src/views/eos/delivery/serviceFormPresentation.js'
import { serviceFormApprovalGroups } from '../../src/views/eos/delivery/serviceFormPresentation.js'
const config={serviceFeeRule:'Fee1',managementFeeUnit:'h',pricingMode:'bundled',payrollService:true,socialInsuranceService:true,housingFundService:true,commercialInsuranceService:true}
const wage={name:'员工甲',phone:'13800000001',billingLineId:'A',grossPay:6000,employeeSocial:600,employeeFund:300,incomeTax:100,employerSocial:1200,employerFund:300,commercialInsurance:50}
const details={employeeCostVersion:2,lines:[{lineId:'A',name:'跟车员',quantity:1583,unitPrice:35,payrollAmount:999999}],payrollRows:[wage],serviceConfig:config,serviceFeeRule:'Fee1',taxAmount:6}
test('personal withholding changes net wages but is already included in labor cost',()=>{assert.equal(employeeCost(wage).payrollAmount,5000);assert.equal(employeeCost(wage).laborCost,7550)})

test('separate wage bills summarize fees, gross payroll, extras and withholding without charging tax twice',()=>{
 const source={serviceMonth:'2026-11',details:{employeeCostVersion:2,billQuoteVersion:2,payrollBillingMode:'separate',serviceFeeRule:'Fee1',serviceConfig:{managementFeeUnit:'m',payrollService:true},lines:[{lineId:'A',name:'客户岗位',quantity:1,unitPrice:167,otherFees:20}],payrollRows:[{name:'甲',phone:'13800000001',billingLineId:'A',grossPay:3000,incomeTax:100},{name:'乙',phone:'13800000002',billingLineId:'A',grossPay:2000}]}}
 const view=serviceFormView(source),summary=Object.fromEntries(view.summary.map(field=>[field.key,field.value]))
 assert.equal(summary.serviceFeeAmount,'167.00');assert.equal(summary.payrollExpense,'5,000.00');assert.equal(summary.otherFees,'20.00');assert.equal(summary.incomeTax,'100.00');assert.equal(summary.amount,'5,187.00')
 assert.equal(view.payrollRows[0].payrollAmount,'2,900.00');assert.equal(view.payrollRows[1].incomeTax,'0.00')
 assert.equal(calculateSettlement('unit_price_quantity',source.details,{...source.details.serviceConfig,serviceFeeRule:'Fee1'}).commissionableAmount,167)
 assert.equal(serviceFormApprovalGroups(source).at(-1).key,'service-summary')
 assert.match(view.summaryNote,/不重复加收/)
 const disabled={...source.details.serviceConfig,payrollService:false}
 assert.equal(calculateCustomerBill('unit_price_quantity',source.details,{...disabled,serviceFeeRule:'Fee1'}).amount,187)
 const original=JSON.stringify(source);source.details.payrollRows[0].incomeTax=200;assert.equal(serviceFormView(source).summary.find(field=>field.key==='amount').value,'5,187.00');source.details.payrollRows[0].incomeTax=100;assert.equal(JSON.stringify(source),original)
})
test('bundled quotation charges once and management mode adds the actual reimbursable costs',()=>{const result=calculateSettlement('unit_price_quantity',details,config);assert.equal(result.amount,55405);assert.equal(result.directCostAmount,7550);assert.equal(result.grossMargin,47849);assert.equal(calculateSettlement('unit_price_quantity',details,{...config,pricingMode:'separate'}).amount,62955)})
test('aggregation is immutable, ignores posted totals and requires exact billing-row links',()=>{const before=JSON.stringify(details);const output=aggregateEmployeeCosts(details,config);assert.equal(output.lines[0].payrollAmount,6000);assert.equal(output.lines[0].socialInsuranceAmount,1200);assert.equal(output.lines[0].employeeTaxAmount,100);assert.equal(JSON.stringify(details),before);assert.match(aggregateEmployeeCosts({...details,payrollRows:[{...wage,billingLineId:'missing'}]},config).employeeCostError,/计费岗位/)})
test('bill approval views show selected service inputs and never show cost, commission or margin results',()=>{const view=serviceFormView({details,serviceMonth:'2026-11'});assert.equal(view.payrollRows[0].incomeTax,'100.00');assert.equal(view.payrollRows[0].employerSocial,'1,200.00');assert.deepEqual(view.summary.map(f=>f.key),['serviceFeeAmount','payrollExpense','otherFees','incomeTax','amount']);assert(!view.payrollFields.some(f=>f.key==='laborCost'));assert.match(settlementSchema('unit_price_quantity',config,details).hint,/不再重复加收/)})
test('social-only bills hide salary and bank requirements and do not count unchecked services',()=>{const c={...config,pricingMode:'separate',payrollService:false,housingFundService:false,commercialInsuranceService:false};const fields=employeeCostFieldsFor(c).map(([field])=>field);assert.deepEqual(fields,['employeeSocial','employerSocial','socialBase']);const output=aggregateEmployeeCosts(details,c);assert.equal(output.payrollRows[0].payrollAmount,0);assert.equal(output.payrollRows[0].incomeTax,0);assert.equal(output.lines[0].socialInsuranceAmount,1800);assert.equal(output.lines[0].housingFundAmount,0)})
test('customer bill calculation returns only billing results and honors manual line totals',()=>{const edited={...details,lines:[{...details.lines[0],serviceFeeTotal:55000}]};const result=calculateCustomerBill('unit_price_quantity',edited,config);assert.equal(result.amount,55000);assert(!('grossMargin' in result));assert(!('directCostAmount' in result));assert(!('commissionableAmount' in result));assert.equal(calculateCustomerBill('unit_price_quantity',{...edited,lines:[{...edited.lines[0],serviceFeeTotal:null}]},config).amount,55405)})
test('losses remain visible while commissionable income never becomes negative',()=>{const result=calculateSettlement('unit_price_quantity',{...details,lines:[{lineId:'A',name:'A',quantity:1,unitPrice:35}]},config);assert.equal(result.amount,35);assert.equal(result.grossMargin,-7521);assert.equal(result.commissionableAmount,0);assert.equal(result.error,'')})
test('unified client lines charge quantity times price plus explicit extras, and adds selected payroll once',()=>{const bill={...details,billQuoteVersion:2,lines:[{lineId:'A',name:'跟车员',quantity:1583,unitPrice:35,otherFees:100,remark:'含人工保险，另收客户确认费用'}]};for(const mode of ['bundled','separate'])assert.equal(calculateCustomerBill('unit_price_quantity',bill,{...config,pricingMode:mode}).amount,61505);const view=serviceFormView({details:bill});assert.equal(view.feeRows[0].otherFees,'100.00');assert.equal(view.feeRows[0].serviceFeeTotal,'55,505.00');assert.equal(view.feeRows[0].remark,bill.lines[0].remark);assert(!view.overview.some(f=>f.key==='pricingMode'))})
test('a manually entered employee position does not require an extra customer billing line',()=>{
  const bill={...details,billQuoteVersion:2,payrollRows:[{...wage,positionName:'临时服务岗位',billingLineId:''}]}
  assert.equal(calculateCustomerBill('unit_price_quantity',bill,config).error,'')
  assert.equal(calculateCustomerBill('unit_price_quantity',bill,config).amount,61405)
  assert.equal(calculateSettlement('unit_price_quantity',bill,config).directCostAmount,7550)
  assert.equal(aggregateEmployeeCosts(bill,config).lines.length,1)
  assert.match(calculateCustomerBill('unit_price_quantity',{...bill,payrollRows:[{...bill.payrollRows[0],billingLineId:'deleted'}]},config).error,/计费岗位/)
  const view=serviceFormView({details:bill});assert(!view.payrollFields.some(field=>['employeeSocial','employerSocial','fundBase'].includes(field.key)))
})
