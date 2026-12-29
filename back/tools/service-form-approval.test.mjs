import assert from 'node:assert/strict'
import fs from 'node:fs'
import test from 'node:test'
import Vue from 'vue'
import compiler from 'vue-template-compiler'
import { serviceFormSnapshot, serviceFormView, serviceFormApprovalGroups } from '../../src/views/eos/delivery/serviceFormPresentation.js'

function legacyRequest() {
  return { formId: 11, deliveryProjectFollowup: true, _workflowDisplay: [
    { label: '项目', value: '待审批项目' }, { label: '服务月份', value: '2026-12' },
    { label: '服务资料', value: {
      lines: [{ name: '外卖专员', unit: 'hour', quantity: 1, unitPrice: 100, payrollAmount: 3000, socialInsuranceAmount: 28, housingFundAmount: 12, commercialInsuranceAmount: 2, idNo: '', bankAccount: '', phone: '' }],
      contractVersion: 2, serviceFeeRule: 'Fee1', serviceConfig: { managementFeeUnit: 'h', payrollService: true, socialInsuranceService: true, housingFundService: true, commercialInsuranceService: true },
      socialInsurance: '按约定购买\n确认参保月份', housingFund: '', commercialInsurance: '意外险', remark: '本月服务说明', additionalAmount: 0, additionalCost: 0, taxAmount: 0
    } }
  ] }
}
function freeze(value) { if(value && typeof value === 'object') {Object.values(value).forEach(freeze);Object.freeze(value)} return value }

test('an already submitted payroll form without the new marker includes all wages in its customer total',()=>{
  const payload=freeze({formId:3,serviceFormSnapshot:{serviceMonth:'2026-12',settlementTemplate:'unit_price_quantity',details:{billQuoteVersion:2,serviceFeeRule:'Fee1',serviceConfig:{payrollService:true,managementFeeUnit:'m'},lines:[{name:'岗位服务费',quantity:1,unitPrice:167}],payrollRows:[{name:'甲',payrollAmount:3000},{name:'乙',payrollAmount:2000}]}}})
  const before=JSON.stringify(payload),snapshot=serviceFormSnapshot(payload),view=serviceFormView(snapshot)
  assert.equal(view.summary.find(field=>field.key==='amount').value,'5,167.00')
  assert.equal(view.summary.find(field=>field.key==='payrollExpense').value,'5,000.00')
  assert(!view.summaryNote.includes('不再自动加收'));assert.equal(JSON.stringify(payload),before)
  assert(serviceFormApprovalGroups(snapshot).at(-1).rows.some(field=>field.key==='amount'&&field.value==='5,167.00'))
})

test('already-submitted JSON display fields become a readable frozen service form without refetching', () => {
  const original=freeze(legacyRequest())
  const before=JSON.stringify(original),snapshot=serviceFormSnapshot(original),view=serviceFormView(snapshot)
  assert.equal(snapshot.projectName,'待审批项目')
  assert.equal(snapshot.serviceMonth,'2026-12')
  assert.equal(view.overview.find(f=>f.key==='rule').value,'管理费')
  assert.equal(view.overview.find(f=>f.key==='unit').value,'小时')
  assert.equal(view.summary.find(f=>f.key==='amount').value,'3,142.00')
  assert.deepEqual(view.summary.map(f=>f.key),['serviceFeeAmount','payrollExpense','otherFees','incomeTax','amount'])
  assert(!view.feeFields.some(f=>['payrollAmount','socialInsuranceAmount','housingFundAmount','commercialInsuranceAmount'].includes(f.key)))
  assert.equal(view.notes[0].value,'按约定购买\n确认参保月份')
  assert(!view.feeFields.some(f=>['phone','idNo','bankAccount'].includes(f.key)))
  assert(!view.notes.some(f=>f.key==='housingFund'))
  assert.equal(JSON.stringify(original),before)
})

test('percentage wages use the submitted rule and show personal wages separately from billing amounts', () => {
  const view=serviceFormView({projectName:'代发项目',serviceMonth:'2026-11',details:{
    serviceFeeRule:'Fee5',serviceConfig:{payrollService:true,socialInsuranceService:false,serviceFeePercent:1},
    lines:[{name:'员工甲',phone:'13800000001',baseAmount:66978.33,payrollAmount:66978.33}],
    payrollRows:[{name:'员工甲',phone:'13800000001',payrollAmount:66978.33,bankAccount:'62220001'}]
  }})
  assert.equal(view.summary.find(f=>f.key==='amount').value,'67,648.11')
  assert.deepEqual(view.summary.map(f=>f.key),['serviceFeeAmount','payrollExpense','otherFees','incomeTax','amount'])
  assert(!view.feeFields.some(f=>['quantity','unitPrice','socialInsuranceAmount'].includes(f.key)))
  assert.equal(view.payrollRows[0].payrollAmount,'66,978.33')
  assert.equal(view.payrollRows[0].phone,'13800000001')
})

test('the frozen management fee unit overrides an unused legacy line unit', () => {
  const payload=legacyRequest()
  payload._workflowDisplay[2].value.serviceConfig.managementFeeUnit='m'
  const view=serviceFormView(serviceFormSnapshot(payload))
  assert.equal(view.overview.find(f=>f.key==='unit').value,'人月')
  assert.equal(view.feeFields.find(f=>f.key==='quantity').label,'计费人月')
  assert.equal(view.summary.find(f=>f.key==='amount').value,'3,142.00')
})
test('employee onboarding fields are readable in approvals without changing the frozen source',()=>{
  const source=freeze({serviceMonth:'2026-11',details:{serviceFeeRule:'Fee5',serviceConfig:{payrollService:true},lines:[{baseAmount:3000,payrollAmount:3000}],payrollRows:[{name:'员工甲',phone:'13800000001',payrollAmount:3000,positionName:'客服',startDate:'2026-01-01',accountName:'员工甲',bankName:'测试银行',bankAccount:'6222'}]}})
  const before=JSON.stringify(source),view=serviceFormView(source)
  assert.equal(view.payrollRows[0].positionName,'客服');assert.equal(view.payrollRows[0].bankName,'测试银行')
  assert.equal(JSON.stringify(source),before)
  assert(serviceFormApprovalGroups(source).flatMap(g=>g.rows).some(r=>r.title==='服务岗位'&&r.value==='客服'))
})

test('legacy serialized snapshots work while ordinary workflows and service JD approvals keep their own presentation', () => {
  const payload=legacyRequest();payload._workflowDisplay[2].value=JSON.stringify(payload._workflowDisplay[2].value)
  assert.equal(serviceFormView(serviceFormSnapshot(payload)).feeRows.length,1)
  assert.equal(serviceFormSnapshot({deliveryProjectFollowup:true,jobId:8,socialInsurance:'历史 JD 说明',_workflowDisplay:[{label:'服务 JD',value:'客服'}]}),null)
  assert.equal(serviceFormSnapshot({formId:8,_workflowDisplay:[{label:'其他数据',value:{lines:[]}}]}),null)
  assert.equal(serviceFormSnapshot(null),null)
})

test('mobile renders Chinese field values rather than raw objects, configuration keys or unit codes', () => {
  const groups=serviceFormApprovalGroups(serviceFormSnapshot(legacyRequest()))
  assert(groups.some(g=>g.title==='费用明细 · 1'))
  assert(groups.flatMap(g=>g.rows).some(f=>f.title==='本期客户结算金额（元）'&&f.value==='3,142.00'))
  const visible=groups.flatMap(g=>g.rows).map(f=>f.title+' '+f.value).join('\n')
  assert(!/"lines"|serviceConfig|payrollAmount|Fee1|\bhour\b/.test(visible))
  assert(groups.every(g=>g.configured.length===0&&g.rows.every(f=>typeof f.value==='string')))
})

test('approval detail selects the specialized view and retains the existing handler field authorization', () => {
  const file=fs.readFileSync(new URL('../../src/views/workflow/todoDetail.vue',import.meta.url),'utf8')
  const parsed=compiler.parseComponent(file)
  assert.deepEqual(compiler.compile(parsed.template.content).errors,[])
  const deps={SDescriptions:{},HrApprovalDetail:{},ProjectServiceFollowupForm:{},ProjectServiceFormDetails:{},HandoverWorkflowFields:{},serviceFormSnapshot,followupDisplayFields:[],formatApprovalValue:String,normalizeContractId:()=>null}
  const component=new Function(...Object.keys(deps),parsed.script.content.replace(/^import .*$/gm,'').replace('export default','return'))(...Object.values(deps))
  const vm=new Vue({...component,propsData:{row:legacyRequest(),todoItem:{canApprove:true,approvalEditableFields:['handlerUserId']}},render:h=>h('div')})
  assert.equal(vm.serviceForm.serviceMonth,'2026-12')
  assert.deepEqual(vm.formItems,[])
  assert.equal(vm.isProjectServiceFollowup,true)
  assert.equal(vm.canEditHandler,true)
  vm.todoItem={canApprove:false,approvalEditableFields:['handlerUserId']}
  assert.equal(vm.canEditHandler,false)
  vm.$destroy()
})
