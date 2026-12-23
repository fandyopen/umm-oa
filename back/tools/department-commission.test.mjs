import assert from 'node:assert/strict'
import test from 'node:test'
import fs from 'node:fs'
import {createRequire} from 'node:module'
import compiler from 'vue-template-compiler'
import {departmentRoles,departmentRoleName,defaultDepartmentRule} from '../../src/views/eos/crm/finance/departmentRules.js'
const Vue=createRequire(import.meta.url)('vue')
const base='src/views/eos/crm/finance/modules/'
const read=file=>fs.readFileSync(new URL('../../'+file,import.meta.url),'utf8')
function component(file,props={},overrides={}){
  const parsed=compiler.parseComponent(read(file));assert.deepEqual(compiler.compile(parsed.template.content).errors,[],file)
  const deps={commission:async()=>({data:[]}),financeMoney:String,departmentRoles,departmentRoleName,defaultDepartmentRule,CommissionRuleFields:{},getData:async()=>({data:{}}),addData:async()=>{},updateData:async()=>{},...overrides}
  const options=new Function(...Object.keys(deps),parsed.script.content.replace(/^import .*$/gm,'').replace('export default','return'))(...Object.values(deps))
  const vm=new Vue({...options,propsData:props});vm.$message={success(){},warning(){}};return vm
}
test('dictionary rule form adds editable parameters and preserves codes when editing',async()=>{
  const vm=component('src/views/system/dict/modules/CreateDataForm.vue',{dictType:'CommissionRules',statusOptions:[]})
  vm.$refs.form={resetFields(){}}
  vm.handleAdd();assert.equal(vm.form.commissionConfig.salesRate,30);assert.equal(vm.fixedBusinessValue,false)
  vm.form.dictCode=123;assert.equal(vm.fixedBusinessValue,true)
  vm.$destroy()
})
test('dictionary template and tiers emit fresh structures without mutating saved configuration',()=>{
  const value=defaultDepartmentRule(),before=JSON.stringify(value),events=[]
  const vm=component(base+'CommissionRuleFields.vue',{value});vm.$on('input',v=>events.push(v))
  vm.setTier('supervisorTiers',0,'rate',6);assert.equal(events.at(-1).supervisorTiers[0].rate,6);assert.equal(JSON.stringify(value),before)
  vm.changeTemplate('recruitment');assert.equal(events.at(-1).salesRate,10);assert.equal(events.at(-1).backofficeRate,0)
  vm.$destroy()
})
test('project list ignores stale responses after switching projects and clears loading on empty selection',async()=>{
  let finish
  const vm=component(base+'DepartmentCommission.vue',{}, {commission:path=>path.includes('/1/')?new Promise(resolve=>finish=resolve):Promise.resolve({data:[{id:22}]})})
  vm.projectId=1;const first=vm.loadStatements();vm.projectId=2;vm.basisData={id:1};vm.planType='project';await vm.projectChanged()
  finish({data:[{id:11}]});await first;assert.equal(vm.statements[0].id,22);assert.equal(vm.basisData,null);assert.equal(vm.planType,'');assert.equal(vm.loading,false)
  vm.projectId=undefined;await vm.loadStatements();assert.equal(vm.loading,false);assert.equal(vm.statements.length,0);vm.$destroy()
})
test('plan history is copied for editing and submit includes the selected revision and month',async()=>{
  const calls=[]
  const vm=component(base+'DepartmentCommission.vue',{canManage:true},{commission:async(path,method,body)=>{calls.push({path,method,body});return {data:[]}}})
  const plan={id:5,effectiveMonth:'2026-11',revision:3,plan:{rule:{code:'transfer_monthly'},options:{cooperationStart:'2025-01'},participants:[{side:'development',userId:9,share:100}]}}
  vm.options={projects:[{id:2,contractId:7}],people:[]};vm.projectId=2;vm.planData={plans:[plan]};vm.planType='project';vm.planEntityId=2;vm.selectVersion(5)
  vm.planForm.participants[0].share=50;assert.equal(plan.plan.participants[0].share,100)
  vm.planForm.participants[0].share=100
  await vm.savePlan();assert.equal(calls[0].path,'/department/plans/project/2');assert.equal(calls[0].body.revision,3);assert.equal(calls[0].body.effectiveMonth,'2026-11');vm.$destroy()
})
test('view-only finance users cannot save basis and authorized save keeps invoice and revision evidence',async()=>{
  const calls=[];const basis={statement:{id:44},plan:{rule:{}},revision:3,invoicedAmount:10000,result:{}}
  const vm=component(base+'DepartmentCommission.vue',{}, {commission:async(path,method,body)=>{calls.push({path,method,body});return {data:basis}}})
  vm.options={canAccount:false};vm.basisData=basis;vm.basisForm={wages:9000};await vm.saveBasis();assert.equal(calls.length,0)
  vm.options.canAccount=true;await vm.saveBasis();assert.equal(calls[0].path,'/department/statements/44');assert.equal(calls[0].body.revision,3);assert.equal(calls[0].body.invoicedAmount,10000);assert.equal(calls[0].body.wages,9000);vm.$destroy()
})
test('an authorized historical project can show its bills without becoming a new project choice',async()=>{
  const calls=[];const old={id:8,name:'已结案项目',contractId:7}
  const vm=component(base+'DepartmentCommission.vue',{initialProjectId:8},{commission:async path=>{calls.push(path);return {data:path==='/department/options'?{projects:[{id:9,name:'履约项目'}]}:path==='/department/plans/project/8'?{entity:old,plans:[]}:[{id:44}]}}})
  await vm.reload();assert.equal(vm.projectId,8);assert.equal(vm.activeProject,false);assert.equal(vm.projectChoices.find(p=>p.id===8).historical,true)
  assert.deepEqual(vm.options.projects.map(p=>p.id),[9]);assert.equal(vm.statements[0].id,44);assert(calls.includes('/department/plans/project/8'))
  vm.projectId=9;await vm.projectChanged();assert.deepEqual(vm.projectChoices.map(p=>p.id),[9]);vm.$destroy()
})

test('contract default can be configured before creating a project',async()=>{
  const calls=[]
  const vm=component(base+'DepartmentCommission.vue',{canManage:true,initialContractId:7},{commission:async(path,method,body)=>{calls.push({path,method,body});return {data:path==='/department/options'?{projects:[],rules:[],people:[]}:{entity:{id:7},plans:[]}}}})
  await vm.reload();await vm.openPlan('contract');assert.equal(vm.planEntityId,7);assert.equal(vm.planType,'contract')
  vm.planForm.ruleCode='transfer_monthly';vm.planForm.participants=[{side:'development',userId:9,share:100}];await vm.savePlan();assert.equal(calls.at(-1).path,'/department/plans/contract/7');vm.$destroy()
})

const validPlan=()=>({ruleCode:'transfer_monthly',effectiveMonth:'2026-12',cooperationStart:'2026-12',participants:[{side:'development',userId:9,share:100}]})
function editablePlan(api){const vm=component(base+'DepartmentCommission.vue',{canManage:true},{commission:api});vm.planType='project';vm.planEntityId=2;vm.planForm=validPlan();return vm}
test('the reported incomplete employees are blocked before sending a request and keep the dialog open',async()=>{
  const vm=editablePlan(()=>assert.fail('incomplete people must not reach API'))
  vm.planForm.participants=[{side:'development',userId:9,share:40},{side:'commercial',share:100},{side:'backoffice',share:0}]
  await vm.savePlan();assert.match(vm.planError,/商务提成.*请选择内部员工/);assert.match(vm.planError,/中后台提成.*请选择内部员工/);assert.match(vm.planError,/个人份额须大于0/)
  assert.equal(vm.planType,'project');assert.equal(vm.planForm.participants[0].share,40);assert.equal(vm.busy,false);vm.$destroy()
})
test('role shares are validated separately and 40 percent of a single employee is not a department rate',async()=>{
  const vm=editablePlan(()=>assert.fail('invalid distribution must not reach API'))
  vm.planForm.participants=[{side:'development',userId:9,share:40}]
  await vm.savePlan();assert.match(vm.planError,/销售提成.*40%.*100%/)
  vm.planForm.participants.push({side:'development',userId:10,share:60});assert.equal(vm.planValidationError(),'')
  vm.planForm.participants.push({side:'pm',userId:11,share:50});assert.match(vm.planValidationError(),/PM提成.*50%.*100%/);vm.$destroy()
})
test('duplicate employees, zero shares and missing required departments are identified by role',()=>{
  const vm=editablePlan(()=>assert.fail('validation only'))
  vm.planForm.participants=[{side:'development',userId:9,share:50},{side:'development',userId:9,share:50}];assert.match(vm.planValidationError(),/重复选择同一员工/)
  vm.planForm.participants=[{side:'development',userId:9,share:0}];assert.match(vm.planValidationError(),/个人份额须大于0/)
  vm.planForm=validPlan();vm.options.rules=[{code:'transfer_monthly',config:{salesRate:30,commercialLow:3,commercialHigh:0}}];assert.match(vm.planValidationError(),/需要配置商务提成/)
  vm.options.rules=[];vm.planForm.supervisorEnabled=true;assert.match(vm.planValidationError(),/请选择主管/);vm.$destroy()
})
test('a valid multi-person plan can be saved and decimal shares sum without floating point errors',async()=>{
  const requests=[],vm=editablePlan(async(path,method,body)=>{requests.push({path,method,body});return {data:[]}})
  vm.planForm.participants=[{side:'development',userId:9,share:33.3333},{side:'development',userId:10,share:66.6667}]
  await vm.savePlan();assert.equal(requests.length,1);assert.equal(requests[0].path,'/department/plans/project/2');assert.equal(vm.planType,'');assert.equal(vm.planError,'');vm.$destroy()
})
test('server validation failure is handled with the edited form retained for correction',async()=>{
  const vm=editablePlan(async()=>{throw new Error('所选内部员工已失效，请重新选择')});const before=JSON.stringify(vm.planForm)
  await assert.doesNotReject(()=>vm.savePlan());assert.match(vm.planError,/内部员工已失效/);assert.equal(vm.planType,'project');assert.equal(vm.busy,false);assert.equal(JSON.stringify(vm.planForm),before);vm.$destroy()
})
test('missing project context cannot produce a malformed save request',async()=>{
  const vm=editablePlan(()=>assert.fail('missing entity id must not reach API'));vm.planEntityId=0
  await vm.savePlan();assert.match(vm.planError,/请先选择项目或合同/);vm.$destroy()
})
test('rules-page editor selects the saved version with its revision and refreshes the catalog after save',async()=>{
  const requests=[],events=[]
  const saved={id:12,effectiveMonth:'2026-12',revision:2,plan:{rule:{code:'transfer_monthly'},options:{cooperationStart:'2026-11',pmCoefficient:25},participants:[{side:'development',userId:9,share:100}]}}
  const vm=component(base+'DepartmentCommission.vue',{canManage:true,editorOnly:true},{commission:async(path,method,body)=>{requests.push({path,method,body});return {data:path==='/department/options'?{projects:[],rules:[],people:[]}:{entity:{name:'合同甲'},plans:[saved]}}}})
  vm.$on('plan-saved',()=>events.push('saved'));await vm.showPlan('contract',3,12)
  assert.equal(vm.planType,'contract');assert.equal(vm.planEntityId,3);assert.equal(vm.planForm.revision,2);assert.equal(vm.planForm.pmCoefficient,25)
  await vm.savePlan();assert.equal(requests.at(-1).path,'/department/plans/contract/3');assert.equal(requests.at(-1).body.revision,2);assert.deepEqual(events,['saved']);vm.$destroy()
})
test('PM and reward roles keep distinct labels in payroll and employee views',()=>{
  for(const [side,label] of [['pm','PM提成'],['commercial','商务提成'],['backoffice','中后台提成'],['supervisor','主管团提'],['manual','财务调整']])assert.equal(departmentRoleName(side),label)
  for(const file of ['src/views/docs/components/CommissionRules.vue','src/views/enterprise/hr/PayrollWorkspace.vue','src/views/enterprise/hr/self.vue','src/views/eos/delivery/space/index.vue','src/views/eos/crm/finance/ContractCommission.vue'])assert.deepEqual(compiler.compile(compiler.parseComponent(read(file)).template.content).errors,[],file)
})
