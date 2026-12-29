import assert from 'node:assert/strict'
import fs from 'node:fs'
import test from 'node:test'
import Vue from 'vue'
import compiler from 'vue-template-compiler'
import Antd from 'ant-design-vue'
import * as XLSX from 'xlsx'
import { employeeCostFields,projectEmployeeCostFieldsFor,projectEmployeeInput,hasEmployeeServices,aggregateEmployeeCosts,detailedEmployeeCosts } from '../../src/views/eos/crm/finance/employeeCosts.js'
import { calculateCustomerBill,customerLineAmount,settlementSchema } from '../../src/views/eos/crm/finance/settlementTemplates.js'
import { serviceFeeRuleDefinition } from '../../src/views/eos/crm/contract/serviceFeeRules.js'

import { serviceFormView } from '../../src/views/eos/delivery/serviceFormPresentation.js'
import { serviceFormGuidance } from '../../src/views/eos/delivery/serviceFormGuidance.js'

const read = file => compiler.parseComponent(fs.readFileSync(new URL('../../src/views/eos/delivery/components/'+file+'.vue',import.meta.url),'utf8'))
const editor=read('ProjectEmployeeWages'),workforce=read('ProjectWorkforce')
const editorOptions=new Function('AutoComplete','projectEmployeeCostFieldsFor',editor.script.content.replace(/^import .*$/gm,'').replace('export const','const').replace('export default','return'))(Antd.AutoComplete,projectEmployeeCostFieldsFor)
function create(api=async()=>({data:{}})) {
  const deps={serviceFormView,serviceFormGuidance,DocumentVoidDialog:{},withdrawDocument:async()=>{},employeeCostFields,projectEmployeeCostFieldsFor,projectEmployeeInput,hasEmployeeServices,aggregateEmployeeCosts,detailedEmployeeCosts,serviceFeeRuleDefinition,XLSX,saveAs:()=>{},workforceRequest:api,withModuleContexts:()=>({}),settlementSchema,calculateCustomerBill,customerLineAmount,newSettlementLine:()=>({}),normalizeSettlementLine:r=>r,readSettlementRows:r=>r,downloadSettlementTemplate:()=>{},previousServiceMonth:()=> '2026-11',ProjectPersonnelLedger:{},ProjectServiceFormDetails:{},ProjectEmployeeWages:editorOptions,employeeWageFields:editorOptions.data().fields}
  const options=new Function(...Object.keys(deps),workforce.script.content.replace(/^import .*$/gm,'').replace('export default','return'))(...Object.values(deps))
  delete options.mounted
  options.methods.showModuleAction=()=>true
  const vm=new Vue({...options,propsData:{project:{id:8,name:'服务项目',managerUserId:7,status:'active'}}})
  vm.$store={getters:{userInfo:{userId:7},roles:[]}}
  vm.contract={serviceFeeRule:'Fee1',serviceConfig:{payrollService:true,socialInsuranceService:false,housingFundService:false,commercialInsuranceService:false,managementFeeUnit:'h',pricingMode:'bundled'}}
  const messages=[];vm.$message=Object.fromEntries(['info','warning','error','success'].map(type=>[type,msg=>messages.push({type,msg})]))
  vm.load=async()=>{}
  return {vm,messages}
}
test('workforce form and the shared employee cards compile for Vue 2',()=>{
  for(const source of [editor,workforce]) assert.deepEqual(compiler.compile(source.template.content).errors,[])
})

test('the period-wide tax choice drives source personnel, totals and approval labels',()=>{
 const {vm}=create();vm.openForm();assert.equal(vm.editing.details.companyBearsIncomeTax,false)
 vm.editing.details.lines=[{lineId:'A',name:'服务',quantity:1,unitPrice:167}]
 vm.editing.details.payrollRows=[{...vm.newWage(),name:'甲',phone:'13800000001',billingLineId:'A',grossPay:5000,incomeTax:100}]
 assert.equal(vm.billDetails.payrollRows[0].payrollAmount,4900);assert.equal(vm.calculation.amount,5167)
 vm.editing.details.companyBearsIncomeTax=true;assert.equal(vm.billDetails.payrollRows[0].payrollAmount,5000);assert.equal(vm.calculation.amount,5167)
 assert(vm.amountView.summary.some(field=>field.key==='companyIncomeTax'&&field.value==='100.00'));assert.match(vm.amountView.summaryNote,/不扣员工工资/)
 assert(vm.amountView.overview.some(field=>field.key==='taxBearer'&&field.value.includes('本公司')))
 vm.$destroy()
})

test('payroll entry includes optional default-zero income tax and the summary follows personnel and notes',()=>{
 const {vm}=create();vm.openForm();const row=vm.newWage()
 assert.equal(row.incomeTax,0);assert(vm.wageInputFields.some(([key])=>key==='incomeTax'))
 assert.equal(vm.editing.details.payrollBillingMode,'separate')
 const taxless=new Vue({...editorOptions,propsData:{rows:[row],detailed:true,serviceConfig:{payrollService:false}}})
 assert(!taxless.serviceFields.some(([key])=>key==='incomeTax'));taxless.$destroy()
 assert(workforce.template.content.indexOf('amount-summary')>workforce.template.content.indexOf('<project-employee-wages'))
 const details=read('ProjectServiceFormDetails').template.content
 assert(details.indexOf('title="金额汇总"')>details.indexOf('title="服务说明"'))
 vm.$destroy()
})

test('editable unified drafts adopt separate wages and old approvals show selected payroll without a new marker',()=>{
 const {vm}=create(),row={id:4,status:'draft',serviceMonth:'2026-11',details:{billQuoteVersion:2,employeeCostVersion:2,lines:[{lineId:'A',name:'岗位',quantity:1,unitPrice:167}],payrollRows:[{phone:'13800000001',name:'甲',billingLineId:'A',grossPay:5000}]}}
 vm.openForm(row);assert.equal(vm.calculation.amount,5167);assert.equal(row.details.payrollBillingMode,undefined)
 vm.openForm({...row,status:'active'});assert.equal(vm.calculation.amount,5167);vm.$destroy()
})
test('matching reuses missing profile fields without overwriting entered information',async()=>{
  const {vm}=create(async(id,path,method,body)=>{
    assert.equal(path,'/service-form-employees/check');assert.equal(body.rows[0].phone,'13800000001')
    return {data:{ready:true,rows:[{status:'linked',ready:true,profile:{bankName:'已存银行',accountName:'已存户名',bankAccount:'6222'}}]}}
  })
  vm.openForm();vm.editing.details.payrollRows=[{...vm.newWage(),phone:'13800000001',name:'员工甲',accountName:'自己填写'}]
  assert.equal(await vm.checkEmployees(),true)
  assert.equal(vm.editing.details.payrollRows[0].bankName,'已存银行')
  assert.equal(vm.editing.details.payrollRows[0].accountName,'自己填写')
  assert.equal(vm.checking,false);vm.$destroy()
})
test('historical completion locks approved values and submits only to the supplemental endpoint',async()=>{
  let submitted
  const row={name:'员工甲',phone:'13800000001',payrollAmount:3000,bankAccount:'6222'}
  const {vm}=create(async(id,path,method,body)=>{
    if(method==='get') return {data:{rows:[row],check:{rows:[],ready:false}}}
    submitted={path,body};return {data:{createdCount:1,associatedCount:1}}
  })
  await vm.openSupplement({id:22,revision:4,serviceMonth:'2026-11'})
  assert.equal(vm.supplement.rows[0]._locked.bankAccount,true)
  assert.equal(vm.supplement.rows[0]._locked.bankName,false)
  assert.equal(vm.supplement.rows[0].payrollAmount,3000)
  vm.supplement.rows[0].bankName='银行';await vm.saveSupplement()
  assert.equal(submitted.path,'/service-forms/22/employees')
  assert.equal(submitted.body.revision,4);assert.equal(submitted.body.rows[0].payrollAmount,3000)
  assert.equal(vm.supplement,null);vm.$destroy()
})
test('failed completion retains employee inputs for correction',async()=>{
  const {vm,messages}=create(async()=>{throw new Error('姓名与手机号不一致')})
  vm.supplement={id:22,rows:[{name:'员工甲'}]};await vm.saveSupplement()
  assert.equal(vm.supplement.rows[0].name,'员工甲');assert.equal(vm.busy,false)
  assert.equal(messages.at(-1).msg,'姓名与手机号不一致');vm.$destroy()
})
test('a delayed match cannot fill account data after the operator changes the person',async()=>{
  let finish;const {vm}=create(()=>new Promise(resolve=>{finish=resolve}))
  vm.openForm();vm.editing.details.payrollRows=[{...vm.newWage(),name:'员工甲',phone:'13800000001'}]
  const pending=vm.checkEmployees();vm.editing.details.payrollRows[0].phone='13800000002'
  finish({data:{ready:true,rows:[{profile:{bankAccount:'old-person-bank'}}]}})
  assert.equal(await pending,false);assert.equal(vm.editing.details.payrollRows[0].bankAccount,'');vm.$destroy()
})
test('completed association removes the historic repair entry and frozen wages prevent repair',()=>{
  const {vm}=create();const form={status:'active',details:{serviceConfig:{payrollService:true}}}
  assert.equal(vm.canSupplement(form),true)
  assert.equal(vm.canSupplement({...form,employeeAssociationReady:true}),false)
  assert.equal(vm.canSupplement({...form,payrollId:9}),false);vm.$destroy()
})
test('service entry removes prior-month reuse and manual matching buttons',()=>{
  assert.doesNotMatch(workforce.template.content,/@click="reuseWages"|@click="checkEmployees\(\)"/)
  const {vm}=create();assert.equal(vm.reuseWages,undefined);vm.$destroy()
})
test('legacy wage Excel headings remain importable alongside the expanded template',async()=>{
  const {vm}=create();const book=XLSX.utils.book_new()
  XLSX.utils.book_append_sheet(book,XLSX.utils.json_to_sheet([{姓名:'员工甲',手机号:'13800000001',实发工资:'3000',银行账号:'6222'}]),'数据')
  vm.openForm();vm.editing.details.employeeCostVersion=1;await vm.importWages({arrayBuffer:async()=>XLSX.write(book,{bookType:'xlsx',type:'array'})})
  assert.equal(vm.editing.details.payrollRows[0].name,'员工甲');assert.equal(vm.editing.details.payrollRows[0].payrollAmount,'3000')
  assert.equal(vm.editing.details.payrollRows[0].positionName,'');vm.$destroy()
})
test('bill entry adapts to the selected services and the position table contains billing fields only',()=>{
  const {vm}=create();vm.contract.serviceConfig.socialInsuranceService=true;vm.openForm()
  assert(vm.peopleEnabled)
  assert.deepEqual(vm.feeInputFields.map(([field])=>field),['name','quantity','unitPrice','otherFees','serviceFeeTotal','remark'])
  assert.deepEqual(vm.visibleNotes.map(([field])=>field),['socialInsurance'])
  assert(!vm.wageInputFields.some(([field])=>['employeeFund','employerFund','fundBase','commercialInsurance','laborCost'].includes(field)))
  const child=new Vue({...editorOptions,propsData:{detailed:true,serviceConfig:vm.config}})
  assert.deepEqual(child.serviceFields.map(([field])=>field),['grossPay','wageAdjustment','incomeTax','otherDeduction'])
  assert(!child.serviceFields.some(([field])=>field==='employerFund'));assert(!child.serviceFields.some(([field])=>field==='commercialInsurance'))
  child.$destroy();vm.$destroy()
})
test('insurance-only entry has no salary or payment account fields and no-service entry has no personnel section',()=>{
  const {vm}=create();vm.contract.serviceConfig={payrollService:false,socialInsuranceService:true,housingFundService:false,commercialInsuranceService:false};vm.openForm()
  const child=new Vue({...editorOptions,propsData:{detailed:true,serviceConfig:vm.config}})
  assert.deepEqual(child.serviceFields,[])
  assert(!child.visibleFields.some(([field])=>['bankAccount','accountName','bankName','payrollAmount'].includes(field)))
  assert(!child.visibleFields.some(([field])=>field==='startDate'))
  assert(!vm.wageInputFields.some(([field])=>['grossPay','incomeTax','bankAccount'].includes(field)))
  vm.contract.serviceConfig={payrollService:false,socialInsuranceService:false,housingFundService:false,commercialInsuranceService:false}
  assert.equal(vm.peopleEnabled,false);child.$destroy();vm.$destroy()
})
test('line service totals auto-update until overridden and clearing restores automatic calculation',()=>{
  const {vm}=create();const row={quantity:2,unitPrice:35,otherFees:10}
  assert.equal(vm.lineServiceFee(row),80);row.quantity=3;assert.equal(vm.lineServiceFee(row),115)
  vm.setLineServiceFee(row,100);row.quantity=4;assert.equal(vm.lineServiceFee(row),100)
  vm.setLineServiceFee(row,null);assert.equal(vm.lineServiceFee(row),150)
  vm.$destroy()
})
test('employee positions select existing billing lines or allow manual text through one control',()=>{
  const row={positionName:'',billingLineId:''}
  const child=new Vue({...editorOptions,propsData:{detailed:true,rows:[row],billingLines:[{lineId:'A',name:'客服'},{lineId:'B',name:'物流'},{lineId:'C',name:'客服'},{lineId:'D',name:''}]}})
  assert.deepEqual(child.positionOptions,['客服','物流'])
  child.setPosition(row,'物流');assert.equal(row.positionName,'物流');assert.equal(row.billingLineId,'B')
  child.setPosition(row,'临时协助');assert.equal(row.positionName,'临时协助');assert.equal(row.billingLineId,'')
  child.setPosition(row,'客服');assert.equal(row.positionName,'客服');assert.equal(row.billingLineId,'')
  child.setPosition(row,'');assert.equal(row.positionName,'');assert.equal(row.billingLineId,'')
  assert.doesNotMatch(editor.template.content,/关联计费岗位／服务地点/)
  child.$destroy()
})
test('editing or removing a linked billing position updates its single employee position field',()=>{
  const row={positionName:'旧岗位',billingLineId:'A'}
  const child=new Vue({...editorOptions,propsData:{rows:[row],billingLines:[{lineId:'A',name:'新岗位'}]}})
  assert.equal(row.positionName,'新岗位');child.billingLines=[];child.syncPositions()
  assert.equal(row.billingLineId,'');assert.equal(row.positionName,'新岗位');child.$destroy()
})
test('a single billing position populates existing and newly added employee cards and remains editable',async()=>{
  const row={positionName:'',billingLineId:''},rows=Vue.observable([row])
  const child=new Vue({...editorOptions,propsData:{rows,billingLines:Vue.observable([{lineId:'A',name:'客服'}])}})
  assert.equal(child.$options.components.AAutoComplete.name,'AAutoComplete')
  assert.equal(row.positionName,'客服');assert.equal(row.billingLineId,'A')
  rows.push({positionName:'',billingLineId:''});await Vue.nextTick()
  assert.equal(rows[1].positionName,'客服');assert.equal(rows[1].billingLineId,'A')
  child.setPosition(row,'专岗');child.billingLines[0].name='新客服';await Vue.nextTick()
  assert.equal(row.positionName,'专岗');assert.equal(row.billingLineId,'');assert.equal(rows[1].positionName,'新客服')
  child.setPosition(rows[1],'');child.billingLines[0].quantity=5;child.syncPositions();assert.equal(rows[1].positionName,'')
  child.$destroy()
})
test('positions entered after employee cards populate blanks without overwriting existing input',async()=>{
  const blank={positionName:'',billingLineId:''},manual={positionName:'专岗',billingLineId:''}
  const child=new Vue({...editorOptions,propsData:{rows:Vue.observable([blank,manual]),billingLines:Vue.observable([])}})
  child.billingLines.push({lineId:'A',name:'客服'});await Vue.nextTick()
  assert.equal(blank.positionName,'客服');assert.equal(manual.positionName,'专岗');child.$destroy()
  const ambiguous={positionName:'',billingLineId:''}
  const multiple=new Vue({...editorOptions,propsData:{rows:[ambiguous],billingLines:[{lineId:'A',name:'客服'},{lineId:'B',name:'物流'}]}})
  assert.equal(ambiguous.positionName,'');multiple.setPosition(ambiguous,'物流');assert.equal(ambiguous.billingLineId,'B');multiple.$destroy()
})
test('employee imports link the single position heading and preserve freely typed positions',async()=>{
  const {vm}=create();vm.openForm();vm.editing.details.lines=[{lineId:'A',name:'客服',quantity:1,unitPrice:20}]
  assert.equal(vm.wageInputFields.filter(([field])=>field==='positionName').length,1)
  assert(!vm.wageInputFields.some(([field])=>['billingPosition','startDate'].includes(field)))
  const book=XLSX.utils.book_new();XLSX.utils.book_append_sheet(book,XLSX.utils.json_to_sheet([{员工真实姓名:'甲',手机号:'13800000001',服务岗位:'客服'},{员工真实姓名:'乙',手机号:'13800000002',服务岗位:'临时协助'}]),'数据')
  await vm.importWages({arrayBuffer:async()=>XLSX.write(book,{bookType:'xlsx',type:'array'})})
  assert.equal(vm.editing.details.payrollRows[0].billingLineId,'A');assert.equal(vm.editing.details.payrollRows[1].positionName,'临时协助');assert.equal(vm.editing.details.payrollRows[1].billingLineId,'');vm.$destroy()
})
test('migrating an editable management draft retains its original customer total',()=>{
  const {vm}=create();vm.contract.serviceConfig.pricingMode='separate'
  const old={id:1,status:'draft',serviceMonth:'2026-11',details:{employeeCostVersion:2,lines:[{lineId:'A',name:'客服',quantity:2,unitPrice:35,serviceFeeTotal:60}],payrollRows:[{name:'甲',phone:'13800000001',positionName:'客服',billingLineId:'A',grossPay:6000}]}}
  const original=calculateCustomerBill('unit_price_quantity',old.details,vm.config).amount;vm.openForm(old)
  assert.equal(vm.editing.details.billQuoteVersion,2);assert.equal(vm.editing.details.lines[0].otherFees,0);assert.equal(vm.calculation.amount,original)
  assert.equal(old.details.billQuoteVersion,undefined);vm.$destroy()
})
test('project entry and imports exclude finance fields and clear stale financial values before submission',()=>{
  const {vm}=create();vm.contract.serviceConfig={...vm.contract.serviceConfig,socialInsuranceService:true,housingFundService:true,commercialInsuranceService:true};vm.openForm()
  const financeFields=['employeeSocial','employerSocial','employeeFund','employerFund','commercialInsurance','socialBase','fundBase']
  assert(!vm.wageInputFields.some(([field])=>financeFields.includes(field)))
  vm.editing.details.lines=[{lineId:'A',name:'客服',quantity:1,unitPrice:100}]
  vm.editing.details.payrollRows=[{...vm.newWage(),name:'员工甲',phone:'13800000001',positionName:'客服',billingLineId:'A',grossPay:6000,employeeSocial:7000,incomeTax:500,employerSocial:1200,allocationConfirmed:true}]
  assert.equal(vm.calculation.error,'');assert.equal(vm.calculation.amount,6100)
  for(const field of financeFields)assert.equal(vm.billDetails.payrollRows[0][field],0,field)
  assert.equal(vm.billDetails.payrollRows[0].incomeTax,500);assert.equal(vm.billDetails.payrollRows[0].payrollAmount,5500);assert.equal(vm.billDetails.payrollRows[0].allocationConfirmed,false)
  assert.doesNotMatch(editor.template.content,/v-model="row.allocationConfirmed"/);vm.$destroy()
})
test('migrating a combined-fee draft retains its percentage and the original additional charge',()=>{
  const {vm}=create();vm.contract.serviceFeeRule='Fee6';vm.contract.serviceConfig={...vm.contract.serviceConfig,pricingMode:'separate',serviceFeePercent:2}
  const old={id:1,status:'draft',serviceMonth:'2026-11',details:{employeeCostVersion:2,additionalAmount:50,lines:[{lineId:'A',name:'客服',quantity:2,unitPrice:35,baseAmount:6000,serviceFeeTotal:60}],payrollRows:[{name:'甲',phone:'13800000001',positionName:'客服',billingLineId:'A',grossPay:6000}]}}
  const original=calculateCustomerBill('unit_price_quantity',old.details,vm.config).amount;vm.openForm(old)
  assert.equal(vm.calculation.amount,original);assert.equal(vm.calculation.amount,6230);vm.$destroy()
})
test('submission automatically locates employee conflicts in the editable form instead of starting approval',async()=>{
  const check={ready:false,rows:[{phone:'13800000001',status:'conflict',ready:false,message:'本次姓名与已有员工不一致',employeePath:'/hr/employees?userId=12'}]}
  const {vm,messages}=create(async(project,path)=>{assert.equal(path,'/service-forms/9/employees');return {data:{check}}})
  let submissions=0;vm.submitConfiguredAction=async()=>{submissions++}
  const form={id:9,status:'draft',serviceMonth:'2026-11',revision:1,details:{billQuoteVersion:2,employeeCostVersion:2,lines:[],payrollRows:[{name:'新姓名',phone:'13800000001'}]}}
  await vm.submit(form);assert.equal(submissions,0);assert.equal(vm.editing.id,9);assert.equal(vm.employeeCheck.rows[0].employeePath,'/hr/employees?userId=12');assert.equal(messages.at(-1).type,'warning');assert.equal(vm.busy,false);vm.$destroy()
})
test('submission does not repeat an error already displayed by the request interceptor',async()=>{
  const {vm,messages}=create(async()=>({data:{check:{ready:true}}}))
  vm.submitConfiguredAction=async()=>{throw Object.assign(new Error('手机号对应员工姓名不同'),{notified:true})}
  await vm.submit({id:9});assert.equal(messages.length,0);assert.equal(vm.busy,false)
  vm.submitConfiguredAction=async()=>{throw new Error('本地提交结果异常')}
  await vm.submit({id:9});assert.equal(messages.length,1);assert.equal(messages[0].msg,'本地提交结果异常');vm.$destroy()
})
test('the guide selects the newest current month and follows persisted downstream document links',()=>{
 const {vm}=create();vm.contract.billingMode='monthly';vm.options.canGeneratePayroll=true
 const row={id:2,status:'active',serviceMonth:'2026-12',documentVersion:2,details:{serviceConfig:{payrollService:true}}}
 vm.forms=[{...row,id:4,status:'void',documentVersion:3},row,{...row,id:1,serviceMonth:'2026-11'}]
 assert.equal(vm.guidedForm.id,2);assert.equal(vm.guidedStep.action,'bill');assert(!vm.serviceMoreActions(row).some(action=>action.key==='bill'));assert(vm.serviceMoreActions(row).some(action=>action.key==='generate'))
 vm.$set(vm.forms[1],'statementId',7);assert.equal(vm.guidedStep.action,'generate');vm.$set(vm.forms[1],'payrollId',8);assert.equal(vm.guidedStep.action,'complete')
 vm.guideFormId=1;assert.equal(vm.guidedForm.serviceMonth,'2026-11');vm.guideFormId=4;assert.equal(vm.guidedForm.id,2);vm.$destroy()
})
test('guide actions retain permission checks and navigate to the exact existing bill',async()=>{
 const {vm}=create();vm.contract.billingMode='monthly';vm.options.canGeneratePayroll=false
 let bills=0,wages=0,route;vm.bill=()=>{bills++};vm.generate=()=>{wages++};vm.showModuleAction=()=>false
 const row={id:2,status:'active',details:{serviceConfig:{payrollService:true}}}
 vm.runServiceStep('bill',row);vm.runServiceStep('generate',row);assert.equal(bills,0);assert.equal(wages,0)
 vm.$router={push:value=>route=value};vm.checkModuleAction=async()=>false;await vm.openStatement({...row,statementId:17});assert.equal(route,undefined)
 vm.checkModuleAction=async()=>true;await vm.openStatement({...row,statementId:17});assert.deepEqual(route,{path:'/finance/statements',query:{statementId:'17'}});vm.$destroy()
})

test('direct staff uses a single approval request, retaining source on return and exporting only filtered employees',async()=>{
  const calls=[]
  const {vm,messages}=create(async (id,path,method,body)=>{
    calls.push({path,method,body})
    return path==='/workforce/export' ? {data:[{id:13,nickName:'在岗'},{id:14,nickName:'其他'}]} : {data:{status:'pendingApproval'}}
  })
  const row={name:'张三',phone:'13800000001',positionName:'测试岗位',startDate:'2026-11-03'}
  vm.options={canManage:true,canExport:true,staffApproval:true,departments:[{id:4}]}
  vm.showModuleAction=()=>false
  assert.equal(vm.canAddPeople,false)
  vm.options={...vm.options,staffApproval:false}
  assert.equal(vm.canAddPeople,true)
  vm.options={...vm.options,staffApproval:true}
  vm.showModuleAction=()=>true
  assert.equal(vm.canAddPeople,true)
  vm.openPeople()
  assert.equal(vm.peopleForm.source,'manual')
  const book=XLSX.utils.book_new()
  const sheet=XLSX.utils.aoa_to_sheet([vm.personFields.map(([,label])=>label),vm.personFields.map(([key])=>row[key]||'')])
  XLSX.utils.book_append_sheet(book,sheet,'数据')
  await vm.importPeople({arrayBuffer:async()=>XLSX.write(book,{bookType:'xlsx',type:'array'})})
  assert.equal(vm.peopleForm.source,'import')
  for (const [key,value] of Object.entries(row)) assert.equal(vm.peopleForm.rows[0][key],value)
  await vm.savePeople()
  assert.equal(calls.length,1)
  assert.match(messages[0].msg,/已提交审批/)
  vm.retryBatch({deptId:4,source:'import',rows:[row]})
  vm.peopleForm.rows[0].name='张四'
  assert.equal(vm.peopleForm.source,'import')
  assert.equal(vm.peopleForm.deptId,4)
  assert.equal(row.name,'张三')
  assert.equal(vm.peopleForm.initialPassword,'')
  let exported=[]
  vm.excel=(_,rows)=>{exported=rows}
  await vm.exportPeople([{id:13}])
  assert.deepEqual(exported.map(r=>r.name),['在岗'])
})
