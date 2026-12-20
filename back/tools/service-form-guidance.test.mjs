import test from 'node:test'
import assert from 'node:assert/strict'
import { serviceFormGuidance } from '../../src/views/eos/delivery/serviceFormGuidance.js'
const form={id:2,status:'active',serviceMonth:'2026-12',details:{serviceConfig:{payrollService:true}}}
const allowed={billingMode:'monthly',canSubmit:true,canBill:true,canGenerate:true,canViewPayroll:true,canViewBill:true,canComplete:true}

test('an effective monthly form first guides the user to the customer bill',()=>{
 const guide=serviceFormGuidance(form,allowed)
 assert.equal(guide.action,'bill');assert.equal(guide.key,'bill');assert.match(guide.description,/分别办理/)
 assert.deepEqual(guide.steps.map(step=>[step.key,step.done]),[['entry',true],['approval',true],['bill',false],['payroll',false],['complete',false]])
})
test('a saved bill advances to payroll, then actual service completion',()=>{
 const bill={...form,statementId:7}
 assert.equal(serviceFormGuidance(bill,allowed).action,'generate')
 const prepared={...bill,payrollId:8,payrollStatus:'draft'}
 const guide=serviceFormGuidance(prepared,allowed);assert.equal(guide.action,'complete');assert.match(guide.description,/不代表工资已经发放/)
 assert.equal(serviceFormGuidance({...prepared,status:'completed'},allowed).action,'payroll')
})
test('completed service still guides HR approval, actual payroll and payslip publication',()=>{
 const completed={...form,status:'completed',statementId:7,payrollId:8}
 assert.match(serviceFormGuidance({...completed,payrollStatus:'draft'},allowed).title,/人事核对/)
 assert.match(serviceFormGuidance({...completed,payrollStatus:'approving'},allowed).title,/审批中/)
 assert.match(serviceFormGuidance({...completed,payrollStatus:'approved'},allowed).title,/发放并发布/)
 const published=serviceFormGuidance({...completed,payrollStatus:'approved',published:1},allowed);assert.equal(published.key,'done');assert.equal(published.action,'statement')
})
test('drafts and returns guide submission while approving and voided forms do not generate documents',()=>{
 for(const status of ['draft','rejected'])assert.equal(serviceFormGuidance({...form,status},allowed).action,'submit')
 assert.equal(serviceFormGuidance({...form,status:'draft'},{...allowed,canSubmit:false}).action,'')
 for(const status of ['approving','void'])assert.equal(serviceFormGuidance({...form,status},allowed).action,'')
})
test('no payroll service omits wages, and fixed billing omits the monthly bill',()=>{
 const insurance={...form,details:{serviceConfig:{payrollService:false}}}
 const guide=serviceFormGuidance(insurance,allowed);assert(!guide.steps.some(step=>step.key==='payroll'));assert.equal(guide.action,'bill')
 assert.equal(serviceFormGuidance({...insurance,statementId:7},allowed).action,'complete')
 const fixed=serviceFormGuidance(form,{...allowed,billingMode:'fixed'});assert(!fixed.steps.some(step=>step.key==='bill'));assert.equal(fixed.action,'generate')
})
test('limited roles see who must take over and never receive unauthorized next actions',()=>{
 const wait=serviceFormGuidance(form,{billingMode:'monthly'});assert.equal(wait.action,'');assert.match(wait.title,/财务/);assert.match(wait.description,/没有对应办理权限/)
 const alternative=serviceFormGuidance(form,{...allowed,canBill:false});assert.equal(alternative.action,'generate');assert.match(alternative.description,/等待财务/)
 const waitCompletion=serviceFormGuidance({...form,statementId:7,payrollId:8},{...allowed,canComplete:false});assert.equal(waitCompletion.action,'');assert.match(waitCompletion.description,/办事负责人/)
 const waitPayroll=serviceFormGuidance({...form,status:'completed',statementId:7,payrollId:8,payrollStatus:'draft'},{...allowed,canViewPayroll:false});assert.equal(waitPayroll.action,'')
})
test('historic missing employee association is repaired before a payroll draft is generated',()=>{
 const guide=serviceFormGuidance(form,{...allowed,needsSupplement:true,canSupplement:true});assert.equal(guide.action,'supplement')
 const denied=serviceFormGuidance(form,{...allowed,needsSupplement:true,canSupplement:false});assert.equal(denied.action,'')
})

test('saved statement drafts and approval retain their financial handoff until confirmed',()=>{
 for(const status of ['draft','rejected','approving']){
  const guide=serviceFormGuidance({...form,status:'completed',statementId:7,statementStatus:status,payrollId:8,published:1},allowed)
  assert.equal(guide.key,'handoff');assert.equal(guide.action,'statement');assert.match(guide.billLabel,status==='approving'?/审批中/:/财务/)
 }
 const done=serviceFormGuidance({...form,status:'completed',statementId:7,statementStatus:'active',payrollId:8,published:1},allowed)
 assert.equal(done.key,'done');assert.equal(done.billLabel,'账单已确认')
})
