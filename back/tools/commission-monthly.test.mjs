import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import { createRequire } from 'node:module'
import compiler from 'vue-template-compiler'
import * as ledger from '../../src/views/eos/crm/finance/commissionMonthly.js'
const Vue=createRequire(import.meta.url)('vue')
const read=file=>fs.readFileSync(new URL('../../'+file,import.meta.url),'utf8')
const row=(overrides={})=>({key:1,userId:8,name:'张三',deptId:2,deptName:'拓展部',contractId:10,contractName:'合同一',projectId:20,projectName:'项目一',automaticAmount:100,adjustmentAmount:0,amount:100,batchId:1,batchStatus:'draft',attributionId:50,snapshot:{},...overrides})
function component(api,props={}) {
  const source=compiler.parseComponent(read('src/views/eos/crm/finance/modules/MonthlyCommission.vue'))
  assert.deepEqual(compiler.compile(source.template.content).errors,[])
  const deps={commission:api,money:String,departmentRoleName:String,...ledger}
  const options=new Function(...Object.keys(deps),source.script.content.replace(/^import .*$/gm,'').replace('export default','return'))(...Object.values(deps))
  const vm=new Vue({...options,propsData:props});vm.$route={query:{}};vm.$message={warning(){},success(){}};return vm
}
test('employee, project and contract totals balance including unassigned, negative and decimal amounts',()=>{
  const lines=[row({amount:0.1,automaticAmount:0.1}),row({key:2,userId:9,projectId:21,amount:0.2,automaticAmount:0.2}),row({key:3,amount:-0.1,automaticAmount:0,adjustmentAmount:-0.1,side:'manual'}),row({key:4,contractId:0,projectId:0,amount:50,automaticAmount:0,adjustmentAmount:50,side:'manual'})]
  for(const view of ['employees','projects','contracts'])assert.equal(ledger.commissionGroups(lines,view).reduce((sum,r)=>sum+Math.round(r.amount*100),0),5020)
  assert.equal(ledger.commissionTotals(lines).amount,50.2);assert.equal(ledger.commissionTotals(lines).employeeCount,2)
})
test('contract-direct sources from different contracts never collapse into one project row',()=>{
  assert.equal(ledger.commissionGroups([row({projectId:0}),row({contractId:11,projectId:0})],'projects').length,2)
})
test('monthly totals retain historical approved and linked sources alongside the new draft',()=>{
  const totals=ledger.commissionTotals([row({amount:100,batchStatus:'approved'}),row({amount:200,batchStatus:'linked'}),row({amount:50})])
  assert.equal(totals.amount,350);assert.equal(totals.pendingPayrollAmount,100);assert.equal(totals.linkedAmount,200)
})
test('business, department, person and status filters operate on the same ledger for all views',()=>{
  const lines=[row(),row({userId:9,deptId:3,projectId:21,batchStatus:'approved'})]
  assert.equal(ledger.filterCommissionLines(lines,{deptId:2,keyword:'张三',projectId:'20',contractId:10,status:'draft'}).length,1)
  assert.equal(ledger.filterCommissionLines(lines,{projectId:999}).length,0)
})
test('source adjustments group multiple roles once and preserve zero-net cross-project corrections',()=>{
  const lines=[row(),row({key:2,automaticAmount:25,amount:25}),row({key:3,side:'manual',automaticAmount:0,adjustmentAmount:10,amount:10}),row({key:4,attributionId:51,automaticAmount:0,adjustmentAmount:-10,amount:-10,side:'manual'}),row({userId:99})]
  const sources=ledger.employeeSourceAdjustments(lines,8)
  assert.equal(sources.find(r=>r.attributionId===50).automaticAmount,125)
  assert.equal(sources.find(r=>r.attributionId===50).deltaAmount,10)
  assert.equal(sources.find(r=>r.attributionId===51).deltaAmount,-10)
  assert.equal(sources.filter(r=>r.attributionId===0).length,1)
  sources[0].deltaAmount=999;assert.equal(lines[2].adjustmentAmount,10)
})
test('approved and approving records are immutable, and view-only users cannot adjust or generate',()=>{
  for(const status of ['approved','linked','approving','void'])assert.equal(ledger.editableCommission({status}),false)
  const vm=component(()=>assert.fail('view-only operation must not reach API'))
  vm.data={batch:{id:1,status:'draft'}};vm.openAdjustment({userId:8});vm.requestGenerate();assert.equal(vm.adjustment,null);vm.$destroy()
})
test('late monthly responses cannot replace the latest month or clear its loading state',async()=>{
  let first;const vm=component((path,method,query)=>query.period==='2025-01'?new Promise(resolve=>{first=resolve}):Promise.resolve({data:{lines:[row({name:'最新'})],batches:[]}}))
  vm.period='2025-01';const pending=vm.reload();vm.period='2025-02';await vm.reload();first({data:{lines:[row({name:'过期'})]}});await pending
  assert.equal(vm.data.lines[0].name,'最新');assert.equal(vm.loading,false);vm.$destroy()
})
test('failed refresh clears prior-month financial amounts and shows a useful error',async()=>{
  const vm=component(async()=>{throw new Error('核算数据暂时不可用')});vm.data={lines:[row()]};await vm.reload();assert.equal(vm.groups.length,0);assert.match(vm.error,/核算数据暂时不可用/);vm.$destroy()
})
test('direct final amounts include only current-draft sources and require no explanation',async()=>{
  const calls=[];const vm=component(async(path,method,body)=>{calls.push({path,method,body});return {data:{lines:[],batches:[]}}},{canAdjust:true})
  vm.data={batch:{id:2,status:'draft',revision:7},lines:[row({batchId:1,batchStatus:'approved',amount:900}),row({batchId:2,amount:100})]}
  vm.openAdjustment({userId:8});vm.adjustment.sources[0].amount=120;await vm.saveAdjustment()
  assert.equal(calls[0].path,'/monthly/employees/amounts');assert.deepEqual(calls[0].body.sourceAmounts,[{attributionId:50,amount:120}]);assert.equal(calls[0].body.revision,7);assert.equal(calls[0].body.reason,undefined);assert.equal(vm.adjustment,null);vm.$destroy()
})
test('monthly recalculation uses the current month directly without a cutoff or reason dialog',async()=>{
  const calls=[],vm=component(async(path,method,body)=>{calls.push({path,method,body});return {data:path==='/monthly/recalculate'?{unchanged:true}:{lines:[],batches:[],pending:[]}}},{canGenerate:true});vm.data={batch:{id:2,status:'draft',cutoffDate:'2026-12-24'}};vm.$antdconfirm=()=>assert.fail('monthly recalculation must not open a second dialog')
  await vm.requestGenerate();assert.equal(calls[0].path,'/monthly/recalculate');assert.deepEqual(calls[0].body,{period:vm.period,batchId:2});assert.equal(calls[0].body.cutoffDate,undefined);assert.equal(vm.recalculating,false);vm.$destroy()
})

test('bulk editing lists exactly the checked employees and saves all of them in one request',async()=>{
  const calls=[],vm=component(async(path,method,body)=>{calls.push({path,method,body});return {data:{lines:[],batches:[],pending:[]}}},{canAdjust:true})
  vm.data={batch:{id:2,status:'draft',revision:4},cutoffDate:'2026-12-25',editSignature:'bulk-signature',lines:[row({batchId:2}),row({batchId:2,userId:9,name:'李四'}),row({batchId:2,userId:10,name:'未勾选员工'})]}
  vm.selectedEmployeeKeys=['8','9'];vm.openBulkAdjustment();assert.equal(vm.bulkAdjustment.employeeCount,2);assert.deepEqual(vm.bulkAdjustment.rows.map(r=>r.name),['张三','李四']);assert.equal(calls.length,0)
  vm.bulkAdjustment.rows[0].amount=120;vm.bulkAdjustment.rows[1].amount=80;assert.equal(vm.bulkTotal,200);assert.equal(vm.data.lines[0].amount,100)
  await vm.saveBulkAdjustment();assert.equal(calls[0].path,'/monthly/employees/bulk-amounts');assert.deepEqual(calls[0].body.employees,[{userId:8,sourceAmounts:[{attributionId:50,amount:120}]},{userId:9,sourceAmounts:[{attributionId:50,amount:80}]}]);assert.equal(vm.bulkAdjustment,null);assert.deepEqual(vm.selectedEmployeeKeys,[]);vm.$destroy()
})
test('bulk validation failures retain entered values and identify the employee',async()=>{
  const vm=component(async()=>{throw new Error('李四：提成资料已更新')},{canAdjust:true});vm.data={batch:{id:2,status:'draft'},lines:[row({batchId:2})]};vm.selectedEmployeeKeys=['8'];vm.openBulkAdjustment();vm.bulkAdjustment.rows[0].amount=88
  await assert.rejects(vm.saveBulkAdjustment(),/李四/);assert.equal(vm.bulkAdjustment.rows[0].amount,88);assert.equal(vm.saving,false);vm.$destroy()
})
test('an empty saved draft with a valid current preview can submit and a missing basis explains why it cannot',()=>{
  const vm=component(()=>assert.fail('the parent owns workflow submission'),{canSubmit:true});vm.data={batch:{id:3,status:'draft',revision:2,lines:[]},needsRecalculation:true,cutoffDate:'2026-12-25',editSignature:'live-signature',lines:[],previewLines:[row({batchId:3,amount:750,automaticAmount:750})],progress:[row({availableAmount:750})],pending:[]}
  assert.equal(vm.submitBlockedReason,'');let submission,finish;vm.$on('submit',(payload,done)=>{submission=payload;finish=done});vm.requestSubmit();assert.equal(submission.monthlyWorksheet,true);assert.equal(submission.batchId,3);assert.equal(submission.editSignature,'live-signature');assert.equal(vm.submitting,true);finish();assert.equal(vm.submitting,false)
  vm.data.pending=[{projectName:'项目一',reason:'待财务核定',kind:'basis'}];assert.match(vm.submitBlockedReason,/项目一：待财务核定/);vm.$destroy()
})
test('monthly controls have employee selection and no old batch-details or supplement entry',()=>{
  const source=read('src/views/eos/crm/finance/modules/MonthlyCommission.vue')
  assert.match(source,/row-selection/);assert.match(source,/批量修改员工提成/);assert.doesNotMatch(source,/查看核算|补充员工提成|\$emit\('detail'/)
})

test('configured employees remain visible without eligible ledger lines and unknown money stays unknown',()=>{
  const progress=[{...row(),accrualOnly:true,accruedAmount:null,availableAmount:null,waitingAmount:null,reasons:['待登记实际开票','待核定提成基数','待收齐回款']}]
  const groups=ledger.commissionGroups([],'employees',progress),totals=ledger.commissionTotals([],progress)
  assert.equal(groups.length,1);assert.equal(groups[0].name,'张三');assert.equal(groups[0].accruedAmountUnknown,1)
  assert.equal(groups[0].lines.length,0);assert.deepEqual(groups[0].statuses,['awaiting']);assert.equal(totals.employeeCount,1);assert.equal(totals.amount,0)
  const vm=component(async()=>({}));assert.match(vm.progressValue(groups[0],'accruedAmount'),/待核定/);vm.$destroy()
})
test('accrued and awaiting-cash amounts are independent of this months saved or payable commission',()=>{
  const progress=[{...row(),accruedAmount:1000,availableAmount:0,waitingAmount:1000,reasons:['待收齐回款']}]
  const totals=ledger.commissionTotals([],progress)
  assert.equal(totals.accruedAmount,1000);assert.equal(totals.availableAmount,0);assert.equal(totals.waitingAmount,1000);assert.equal(totals.savedAmount,0);assert.equal(totals.pendingPayrollAmount,0)
})
test('live progress and ledger sources merge without doubling money in all three views',()=>{
  const progress=[{...row(),accruedAmount:100,availableAmount:100,waitingAmount:0,reasons:[]}]
  for(const view of ['employees','projects','contracts']) {
    const groups=ledger.commissionGroups([row()],view,progress)
    assert.equal(groups.length,1);assert.equal(groups[0].amount,100);assert.equal(groups[0].accruedAmount,100);assert.equal(groups[0].savedAmount,100)
  }
})
test('calculation preview is not presented as saved or payroll-ready money',()=>{
  const totals=ledger.commissionTotals([row({batchId:undefined,batchStatus:'preview'})])
  assert.equal(totals.amount,100);assert.equal(totals.savedAmount,0);assert.equal(totals.pendingPayrollAmount,0)
})
test('a newly satisfied source in an empty draft prompts recalculation without editing the draft',()=>{
  const vm=component(()=>assert.fail('reading the new condition must not save a financial line'))
  vm.data={batch:{id:2,status:'draft'},lines:[],progress:[{...row(),accruedAmount:100,availableAmount:100,waitingAmount:0}]}
  assert.equal(vm.groups.length,1);assert.equal(vm.needsRecalculation,true);assert.equal(vm.totals.savedAmount,0);vm.$destroy()
})
test('partial known money keeps an explicit unknown count and business filters include planned sources',()=>{
  const progress=[{...row(),accruedAmount:100,availableAmount:0,waitingAmount:100}, {...row({projectId:21}),accruedAmount:null,availableAmount:null,waitingAmount:null}]
  const group=ledger.commissionGroups([],'employees',progress)[0]
  assert.equal(group.accruedAmount,100);assert.equal(group.accruedAmountUnknown,1)
  assert.equal(ledger.filterCommissionLines(progress,{projectId:21}).length,1)
})
test('condition actions carry the correct project and bill without triggering financial writes',()=>{
  const vm=component(()=>assert.fail('condition navigation must not write'))
  let request;vm.$on('prepare',r=>{request=r});vm.selectedGroup={}
  vm.prepareSource({...row(),statementId:5,actionKind:'invoice'})
  assert.equal(request.kind,'invoice');assert.equal(request.statementId,5);assert.equal(vm.selectedGroup,null);vm.$destroy()
})

test('employee monthly preview adds projects and replaces current-draft amounts without duplicating saved money',()=>{
  const lines=[row({batchStatus:'approved',amount:100,automaticAmount:100}),row({key:2,batchId:2,amount:200,automaticAmount:200}),row({key:3,batchId:2,side:'manual',automaticAmount:0,adjustmentAmount:10,amount:10})]
  const progress=[{...row(),availableAmount:250,accruedAmount:350,waitingAmount:0,reasons:[]},{...row({attributionId:51,projectId:21,projectName:'项目二'}),availableAmount:50,accruedAmount:50,waitingAmount:0,reasons:[]}]
  const group=ledger.monthlyEmployeeRows(lines,progress,{id:2,status:'draft'})[0]
  assert.equal(group.ruleAmount,400);assert.equal(group.financialAdjustment,10);assert.equal(group.finalAmount,410);assert.equal(group.projectCount,2)
  const details=ledger.employeeCommissionDetails(group,{id:2,status:'draft'})
  assert.equal(details.reduce((sum,r)=>sum+r.monthlyAmount,0),410)
  assert.equal(details.find(r=>r.side==='manual').accruedAmount,null)
  assert.equal(group.savedAmount,310)
})

test('new monthly sources accumulate after an approved batch while frozen history remains unchanged',()=>{
  const lines=[row({batchStatus:'approved',amount:100,automaticAmount:100})]
  const progress=[{...row({attributionId:51,projectId:21}),availableAmount:200,accruedAmount:200,waitingAmount:0,reasons:[]}]
  const group=ledger.monthlyEmployeeRows(lines,progress,{id:1,status:'approved'})[0]
  assert.equal(group.ruleAmount,300);assert.equal(group.finalAmount,300);assert(group.statuses.includes('preview'));assert.equal(lines[0].amount,100)
  const history=ledger.monthlyEmployeeRows(lines,[],{id:1,status:'approved'})[0]
  assert.equal(history.finalAmount,100);assert.deepEqual(history.statuses,['approved'])
})

test('an employee in multiple roles remains one employee with separate traceable project-role sources',()=>{
  const progress=[{...row(),side:'development',availableAmount:300,accruedAmount:300,reasons:[]},{...row(),side:'pm',availableAmount:150,accruedAmount:150,reasons:[]}]
  const groups=ledger.monthlyEmployeeRows([],progress)
  assert.equal(groups.length,1);assert.equal(groups[0].finalAmount,450);assert.equal(ledger.employeeCommissionDetails(groups[0]).length,2)
  const unknown=ledger.monthlyEmployeeRows([],progress.map(r=>({...r,availableAmount:null,reasons:['待确认提成人员']})))[0]
  assert.equal(unknown.finalAmount,null);assert.equal(unknown.unknownCount,2)
})

test('unsubmitted employee previews are editable drafts and canceling creates no record',async()=>{
  const calls=[]
  const vm=component(async(path,method,body)=>{calls.push({path,method,body});return {data:{lines:[],pending:[],batches:[]}}},{canAdjust:true,canGenerate:true})
  vm.data={cutoffDate:'2026-12-25',previewSignature:'preview-signature',lines:[row({batchId:undefined,batchStatus:'preview',attributionId:-5})]}
  vm.openAdjustment({userId:8});assert.equal(vm.adjustment.batchId,0);assert.equal(calls.length,0)
  vm.adjustment=null;assert.equal(calls.length,0)
  vm.openAdjustment({userId:8});vm.setSourceFinal(vm.adjustment.sources[0],140);await vm.saveAdjustment()
  assert.equal(calls[0].path,'/monthly/employees/amounts');assert.equal(calls[0].body.editSignature,'preview-signature')
  assert.deepEqual(calls[0].body.sourceAmounts,[{attributionId:-5,amount:140}]);assert.equal(calls[0].body.reason,undefined);assert.equal(calls[0].body.allocations,undefined);assert.equal(vm.adjustment,null)
  assert.ok(calls.every(call=>!call.path.includes('workflow')&&!call.path.includes('/submit')));vm.$destroy()
})

test('changed financial facts do not prevent editing a draft and save retains the revision opened by the user',async()=>{
  const calls=[],vm=component(async(path,method,body)=>{calls.push({path,method,body});return {data:{lines:[],pending:[],batches:[]}}},{canAdjust:true})
  vm.data={batch:{id:2,status:'draft',revision:3},needsRecalculation:true,lines:[row({batchId:2})]}
  vm.openAdjustment({userId:8});assert(vm.adjustment);vm.data.batch.revision=4
  vm.setSourceFinal(vm.adjustment.sources[0],150);await vm.saveAdjustment()
  assert.equal(calls[0].path,'/monthly/employees/amounts');assert.equal(calls[0].body.batchId,2);assert.equal(calls[0].body.revision,3);assert.equal(calls[0].body.sourceAmounts[0].amount,150);vm.$destroy()
})

test('an empty saved draft edits the same 750 preview as the employee list without a recalculate step',async()=>{
  const calls=[],vm=component(async(path,method,body)=>{calls.push({path,method,body});return {data:{lines:[],pending:[],batches:[]}}},{canAdjust:true})
  vm.period='2026-12';vm.data={batch:{id:3,status:'draft',revision:2,lines:[]},cutoffDate:'2026-12-25',editSignature:'current-signature',needsRecalculation:true,lines:[],progress:[row({attributionId:-5,side:'development',availableAmount:750,projectName:'测试项目'})]}
  assert.equal(vm.groups[0].ruleAmount,750);vm.openAdjustment(vm.groups[0])
  assert.equal(vm.adjustment.sources.length,1);assert.equal(vm.adjustment.sources[0].projectName,'测试项目');assert.equal(vm.adjustment.sources[0].ruleAmount,750);assert.equal(vm.adjustment.sources[0].amount,750)
  vm.adjustment.sources[0].amount=800;await vm.saveAdjustment()
  assert.deepEqual(calls[0].body.sourceAmounts,[{attributionId:-5,amount:800}]);assert.equal(calls[0].body.editSignature,'current-signature');assert.equal(calls.length,2)
  vm.$destroy()
})
test('latest working lines preserve direct final values, multiple roles, true zero and locked history',()=>{
  const locked=row({batchId:1,batchStatus:'approved',attributionId:40,automaticAmount:100,amount:100})
  const live=[row({batchId:2,side:'development',automaticAmount:750,amount:750}),row({batchId:2,side:'pm',automaticAmount:100,amount:100}),row({batchId:2,side:'manual',automaticAmount:0,adjustmentAmount:-50,amount:-50})]
  const working=ledger.monthlyWorkingLines({batch:{id:2,status:'draft'},lines:[locked,row({batchId:2,amount:0,automaticAmount:0})],previewLines:live})
  assert.equal(working.length,4);assert.equal(working[0].amount,100)
  const sources=ledger.employeeFinalAmounts(working.filter(r=>r.batchId===2),[],8)
  assert.equal(sources.length,1);assert.equal(sources[0].ruleAmount,850);assert.equal(sources[0].amount,800)
  sources[0].amount=0;assert.equal(live[0].amount,750)
  assert.equal(ledger.employeeFinalAmounts([],[],8)[0].amount,0)
  const unknown=ledger.employeeFinalAmounts([],[row({availableAmount:null})],8)[0];assert.equal(unknown.ruleAmount,null);assert.equal(unknown.amount,null)
})
test('the direct editor has a single final amount input and no difference or explanation fields',()=>{
  const source=read('src/views/eos/crm/finance/modules/MonthlyCommission.vue');const editor=source.slice(source.indexOf('<a-modal :visible="!!adjustment"'),source.indexOf('</a-modal>',source.indexOf('<a-modal :visible="!!adjustment"')))
  assert.match(editor,/系统计算/);assert.match(editor,/v-model="r.amount"/);assert.doesNotMatch(editor,/deltaAmount|财务调整差额|a-textarea|adjustment.reason/)
})

test('all unsent row states display as draft while submitted records remain locked',()=>{
  const vm=component(()=>assert.fail('opening a draft editor must not call the API'),{canAdjust:true,canGenerate:true})
  assert.deepEqual(vm.rowStatuses({statuses:['preview','awaiting','draft']}),['draft'])
  for(const status of ['approving','approved','linked','void']){vm.data={batch:{id:2,status}};vm.openAdjustment({userId:8});assert.equal(vm.adjustment,null)}
  vm.data={batch:{id:2,status:'rejected',revision:1},lines:[]};vm.openAdjustment({userId:8});assert(vm.adjustment);vm.$destroy()
})

test('receipt progress limits edits and preserves missing role guidance per statement',()=>{
  const bill=row({statementId:6,side:'development',calculationMode:'bill_net_cash',billAmount:20000,netReceivedAmount:0,availableAmount:0,actionKind:'plan',reasons:['待确认人员']})
  const unpaid=ledger.employeeFinalAmounts([],[bill],8)[0]
  assert.equal(unpaid.cashLocked,true)
  const partial=ledger.employeeFinalAmounts([],[{...bill,netReceivedAmount:5000,availableAmount:1087.5}],8)[0]
  assert.equal(partial.cashLimited,true);assert.equal(partial.cashLocked,false);assert.equal(partial.ruleAmount,1087.5)
  const vm=component(async()=>({}))
  vm.data={lines:[],progress:[bill],pending:[{statementId:6,kind:'plan',reason:'待分配商务提成'}]}
  assert.equal(vm.pending.length,1);assert.equal(vm.pending[0].reason,'待分配商务提成')
  vm.$destroy()
})

const reviewedBill = (overrides={}) => row({
  statementId:6, attributionId:-6, side:'development', calculationMode:'bill_net_cash',
  systemEstimated:4350, systemReceived:0, reviewEstimated:4350, reviewReceived:0,
  reviewStatus:'pending', reviewId:0, reviewSignature:'v1', availableAmount:null, ...overrides
})

test('a pending estimate can be reviewed even if unrelated roles and the receipt are missing',async()=>{
  const calls=[]
  const vm=component(async(path,method,body)=>{calls.push({path,body});return {data:{count:1}}},{canAdjust:true,canPublish:true})
  vm.data={lines:[],cutoffDate:'2026-12-30',progress:[reviewedBill()],pending:[{kind:'plan',independentReview:true}]}
  const person=vm.groups[0]
  assert.equal(vm.totals.pendingPeople,1)
  assert.equal(vm.totals.reviewEstimated,4350)
  assert.equal(vm.totals.reviewReceived,0)
  assert.equal(vm.employeeSelection.getCheckboxProps(person).props.disabled,false)
  vm.employeeSelection.onChange([person.key])
  assert.equal(vm.selectedPending.length,1)
  vm.openReview(vm.selectedPending)
  vm.review.items[0].reviewEstimated=4000
  assert.equal(person.reviews[0].reviewEstimated,4350)
  await vm.saveReviews(vm.review.items,false)
  assert.equal(calls[0].path,'/monthly/reviews/draft')
  assert.equal(calls[0].body.items[0].reviewEstimated,4000)
  assert.equal(calls[1].path,'/monthly')
  assert.equal(calls.length,2)
  vm.$destroy()
})

test('selected review rows exclude locked entries, and only current unposted balances count for submission',async()=>{
  const vm=component(()=>assert.fail('read-only review must not post'),{canPublish:true,canSubmit:true})
  vm.data={lines:[],progress:[reviewedBill({reviewStatus:'changed',reviewEstimated:3000,reviewReceived:1000}),
    reviewedBill({side:'commercial',reviewStatus:'published',reviewLocked:true,reviewEstimated:0,reviewReceived:200,availableAmount:0})],
    editSignature:'r2',previewLines:[row({batchId:undefined,userId:12})],pending:[{kind:'plan',independentReview:true}]}
  assert.equal(vm.submitBlockedReason,'')
  const employee=vm.groups.find(person=>person.userId===8)
  assert.equal(employee.reviewReceived,1200)
  vm.employeeSelection.onChange([employee.key])
  assert.equal(vm.selectedReviews.length,1)
  assert.equal(vm.selectedPending[0].side,'development')
  vm.openReview(vm.selectedPending,true)
  await vm.saveReviews(vm.review.items,false)
  assert.equal(vm.saving,false)
  vm.$destroy()
})

test('business balances hide unpublished amounts and keep the previous publication during recheck',()=>{
  const source=compiler.parseComponent(read('src/components/CommissionBalance.vue'))
  assert.deepEqual(compiler.compile(source.template.content).errors,[])
  const options=new Function(source.script.content.replace('export default','return'))()
  const vm=new Vue({...options,propsData:{field:'estimatedCommission',row:{estimatedCommission:0,commissionDetails:[{published:false,pendingReview:true}]}}})
  assert.equal(vm.balance('estimatedCommission'),'—')
  assert.equal(vm.reviewNotice,'待财务人员核查')
  vm.row={estimatedCommission:4000,commissionDetails:[{published:true,pendingReview:true}]}
  assert.equal(vm.balance('estimatedCommission'),'4,000.00')
  assert.match(vm.reviewNotice,/待重新核查/)
  vm.$destroy()
})

test('general commission management does not grant the independent publication action',async()=>{
  const {hasModuleAction}=await import('../../src/utils/modulePermission.js')
  const meta={moduleId:341410,perms:'finance:commission:list'}
  assert.equal(hasModuleAction(['module:341410:manage','finance:commission:adjust'],meta,'publish'),false)
  assert.equal(hasModuleAction(['finance:commission:publish'],meta,'publish'),true)
  assert.equal(hasModuleAction(['*:*:*'],meta,'publish'),true)
})

test('editing the total for a partially paid bill splits it to cents and preserves the full amount',()=>{
  const source=compiler.parseComponent(read('src/views/eos/crm/finance/modules/CommissionReviewDialog.vue'))
  assert.deepEqual(compiler.compile(source.template.content).errors,[])
  const deps={money:String,departmentRoleName:String,...ledger}
  const {methods}=new Function(...Object.keys(deps),source.script.content.replace(/^import .*$/gm,'').replace('export default','return'))(...Object.values(deps))
  const bill={billAmount:20000,netReceivedAmount:5000}
  methods.splitTotal(bill,4000)
  assert.equal(bill.reviewEstimated,3000)
  assert.equal(bill.reviewReceived,1000)
  methods.splitTotal(bill,4000.02)
  assert.equal(bill.reviewReceived,1000.01)
  assert.equal(bill.reviewEstimated,3000.01)
})

test('published estimates explain the wait and link to the exact bill without counting it as missing data',()=>{
  const vm=component(()=>assert.fail('waiting for cash must not write'),{canSubmit:true})
  const published=reviewedBill({reviewStatus:'published',reviewEstimated:300,serviceMonth:'2026-11',billAmount:20000,
    netReceivedAmount:0,invoicedAmount:20000,availableAmount:0,actionKind:'receipt',reasons:['尚未回款']})
  vm.data={progress:[published,{...published,userId:9}],previewLines:[],pending:[
    {kind:'plan',independentReview:true,statementId:6,reason:'待分配：商务、中后台。已明确的人员可先核查发布'},
    {sourceType:'department',id:-6,reason:'按账单累计净回款比例计算'}
  ]}
  assert.equal(vm.workflowStep,3)
  assert.match(vm.nextStep.title,/预估提成已发布，等待客户回款/)
  assert.match(vm.nextStep.text,/重新核查并发布/)
  assert.match(vm.submitBlockedReason,/待回款/)
  assert.equal(vm.pendingTitle,'待分配：商务、中后台')
  assert.equal(vm.pending.length,1)
  assert.equal(vm.waitingBills.length,1)
  let target
  vm.$on('prepare',r=>{target=r})
  vm.viewBills(vm.waitingBills)
  assert.equal(target.statementId,6)
  assert.equal(target.projectId,20)
  assert.equal(target.serviceMonth,'2026-11')
  assert.equal(target.kind,'receipt')
  vm.data.progress.push({...published,statementId:7,serviceMonth:'2026-12',invoicedAmount:0})
  vm.viewBills(vm.waitingBills)
  assert.equal(vm.billList.length,2)
  assert.equal(vm.billList[1].kind,'invoice')
  vm.$destroy()
})

test('partial receipts require publication, then the whole month submits only new amounts including reversals',()=>{
  const vm=component(()=>assert.fail('guidance must not write'),{canSubmit:true})
  const paid=reviewedBill({reviewStatus:'changed',publishedReceived:0,netReceivedAmount:5000,billAmount:20000,
    reviewReceived:75,reviewEstimated:225,availableAmount:null})
  vm.data={progress:[paid],previewLines:[],pending:[],editSignature:'cash'}
  assert.match(vm.nextStep.title,/重新核查并发布/)
  assert.match(vm.submitBlockedReason,/先核查发布/)
  vm.data.progress=[{...paid,reviewStatus:'published',availableAmount:75}]
  vm.data.previewLines=[row({amount:75}),row({userId:10,amount:-5})]
  vm.query.keyword='不匹配任何员工'
  assert.equal(vm.groups.length,0)
  assert.equal(vm.submitBlockedReason,'')
  assert.match(vm.nextStep.title,/70.00 元.*扣回/)
  assert.match(vm.nextStep.text,/无需等全部收齐/)
  assert.equal(vm.workflowStep,4)
  vm.data={...vm.data,previewLines:[],batch:{status:'approving'}}
  assert.match(vm.nextStep.title,/审批中/)
  vm.data.batch.status='approved'
  assert.equal(vm.workflowStep,5)
  assert.match(vm.nextStep.text,/人事/)
  vm.data.batch.status='linked'
  assert.match(vm.nextStep.title,/已入薪/)
  vm.$destroy()
})

test('real prerequisites outrank the ready message and published zero never prompts a receipt',()=>{
  const vm=component(()=>{}, {canSubmit:true})
  vm.data={previewLines:[row()],editSignature:'draft',pending:[{kind:'basis',reason:'待核定'}]}
  assert.equal(vm.nextStep.ready,undefined)
  assert.equal(vm.nextStep.text,'待核定')
  vm.data={progress:[reviewedBill({reviewStatus:'published',reviewEstimated:0,netReceivedAmount:0,billAmount:1000})],previewLines:[]}
  assert.equal(vm.waitingBills.length,0)
  assert.match(vm.nextStep.title,/暂无新增/)
  vm.$destroy()
})
