import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import compiler from 'vue-template-compiler'
import { normalizeStatementPayroll, statementSourceCostHint } from '../../src/views/eos/crm/finance/statementPayroll.js'
import { calculateSettlement } from '../../src/views/eos/crm/finance/settlementTemplates.js'

const source=()=>({billQuoteVersion:2,serviceFeeRule:'Fee1',serviceConfig:{managementFeeUnit:'m',payrollService:true,socialInsuranceService:true,housingFundService:true,commercialInsuranceService:true},lines:[{name:'客户服务',quantity:1,unitPrice:167,payrollAmount:5000,socialInsuranceAmount:56,housingFundAmount:24,commercialInsuranceAmount:4}],payrollRows:[{name:'员工甲',phone:'13800000001',payrollAmount:3000},{name:'员工乙',phone:'13800000002',payrollAmount:2000}]})
const calculate=details=>calculateSettlement('unit_price_quantity',details,{...details.serviceConfig,serviceFeeRule:details.serviceFeeRule})

test('tax bearer defaults to employee and toggling company leaves customer fees intact',()=>{
 const details=normalizeStatementPayroll(source(),true);details.payrollRows[0].incomeTax=100
 const employee=calculate(details);assert.equal(details.companyBearsIncomeTax,false);assert.equal(employee.wageCostAmount,4900);assert.equal(employee.employeeIncomeTaxAmount,100);assert.equal(employee.companyIncomeTaxAmount,0);assert.equal(employee.directCostAmount,5000);assert.equal(employee.grossMargin,167)
 details.companyBearsIncomeTax=true
 const company=calculate(details);assert.equal(company.wageCostAmount,5000);assert.equal(company.employeeIncomeTaxAmount,0);assert.equal(company.companyIncomeTaxAmount,100);assert.equal(company.directCostAmount,5100);assert.equal(company.grossMargin,67);assert.equal(company.amount,employee.amount);assert.equal(company.serviceFeeAmount,employee.serviceFeeAmount)
 const normalized=normalizeStatementPayroll(details);assert.equal(normalized.payrollRows[0].companyBearsIncomeTax,true);assert.equal(normalized.payrollRows[0].payrollAmount,3000)
 normalized.companyBearsIncomeTax=false;const back=normalizeStatementPayroll(normalized);assert.equal(back.payrollRows[0].payrollAmount,2900);assert.equal(calculate(back).directCostAmount,5000)
})

test('company tax applies once to legacy net input and is ignored for unchecked payroll',()=>{
 const original=source();original.companyBearsIncomeTax=true;original.payrollRows[0].incomeTax=100
 const details=normalizeStatementPayroll(original,true);assert.equal(details.payrollRows[0].grossPay,3000);assert.equal(calculate(details).amount,5167);assert.equal(calculate(details).companyIncomeTaxAmount,100)
 const disabled=normalizeStatementPayroll({...original,serviceConfig:{...original.serviceConfig,payrollService:false}},true);assert.equal(disabled.companyBearsIncomeTax,false);assert.equal(calculate(disabled).companyIncomeTaxAmount,0)
})

test('financial review separates the original hidden 84 yuan from verified payroll costs',()=>{
 const original=source(),before=JSON.stringify(original),details=normalizeStatementPayroll(original,true),result=calculate(details)
 assert.equal(result.amount,5167);assert.equal(result.directCostAmount,5000);assert.equal(result.wageCostAmount,5000);assert.equal(result.incomeTaxAmount,0);assert.equal(result.grossMargin,167)
 for(const value of ['56.00','24.00','4.00'])assert(statementSourceCostHint(original).includes(value))
 assert.equal(JSON.stringify(original),before)
})

test('company charges consume the agreed service fee while withholding is already inside gross wages',()=>{
 const details=normalizeStatementPayroll(source(),true);details.payrollRows[0].incomeTax=100;details.additionalCost=100
 const result=calculate(details)
 assert.equal(result.amount,5167);assert.equal(result.serviceFeeAmount,167);assert.equal(result.wageCostAmount,4900);assert.equal(result.incomeTaxAmount,100);assert.equal(result.otherCostAmount,100);assert.equal(result.directCostAmount,5100);assert.equal(result.grossMargin,67);assert.equal(result.commissionableAmount,167)
 details.payrollRows[0].grossPay=3200;const adjusted=calculate(details);assert.equal(adjusted.amount,5367);assert.equal(adjusted.directCostAmount,5300);assert.equal(adjusted.grossMargin,67)
})

test('existing manual project tax is moved into visible company costs once',()=>{
 const original={...source(),additionalCost:25,taxAmount:50},first=normalizeStatementPayroll(original,false),again=normalizeStatementPayroll(first,false)
 assert.equal(first.additionalCost,75);assert.equal(first.taxAmount,0);assert.equal(again.additionalCost,75);assert.equal(calculate(first).amount,5167)
})

test('confirmed personal deductions remain accounted for even without a matching customer insurance service',()=>{
 const details=normalizeStatementPayroll({employeeCostVersion:2,billQuoteVersion:2,serviceFeeRule:'Fee1',serviceConfig:{payrollService:true,managementFeeUnit:'m'},lines:[{lineId:'A',quantity:1,unitPrice:100}],payrollRows:[{name:'甲',phone:'13800000001',grossPay:5000,wageAdjustment:100,incomeTax:100,employeeSocial:500,employeeFund:100,otherDeduction:50,billingLineId:'A'}]},true)
 const result=calculate(details)
 assert.equal(details.payrollRows[0].grossPay,5100);assert.equal(result.amount,5200);assert.equal(result.wageCostAmount,4350);assert.equal(result.incomeTaxAmount,100);assert.equal(result.personalDeductionAmount,650);assert.equal(result.directCostAmount,5100)
})

test('employee review component compiles and the monthly bill removes the separate project-tax input',()=>{
 const read=file=>fs.readFileSync(new URL('../../src/views/eos/crm/finance/'+file,import.meta.url),'utf8')
 for(const file of ['modules/StatementPayrollTable.vue','statements.vue'])assert.deepEqual(compiler.compile(compiler.parseComponent(read(file)).template.content).errors,[])
 assert(!read('statements.vue').includes('label="项目预计税负'))
 for(const file of ['src/views/enterprise/hr/PayrollWorkspace.vue','src/views/enterprise/hr/self.vue','src/components/HrApprovalDetail/index.vue']){
   const parsed=compiler.parseComponent(fs.readFileSync(new URL('../../'+file,import.meta.url),'utf8'))
   assert.deepEqual(compiler.compile(parsed.template.content).errors,[])
 }
})
