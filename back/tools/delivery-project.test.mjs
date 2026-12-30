import assert from 'node:assert/strict'
import fs from 'node:fs'
import test from 'node:test'
import Vue from 'vue'
import compiler from 'vue-template-compiler'
import { projectRowActions } from '../../src/views/eos/delivery/projectRowActions.js'
import { isNonRecruitment, projectListColumns, projectStep, recruitmentNextStep } from '../../src/views/eos/delivery/projectList.js'
import { departmentMemberTree } from '../../src/utils/departmentMembers.js'
import { jobAssignmentInfo, projectLifecycleStatus, projectStatuses, statusInfo, recruitmentStages, recruitmentStageInfo, handoverStatusLabels, handoverStatuses } from '../../src/views/eos/delivery/shared.js'

const read = name => compiler.parseComponent(fs.readFileSync(new URL('../../src/views/eos/delivery/components/' + name + '.vue', import.meta.url), 'utf8'))
const workspace = read('DeliveryWorkspace')
const people = read('DeliveryPeople')

test('member tree scopes by department ID, preserves descendants and distinguishes names', () => {
  const company = { id: 1, name: '公司' }, project = { id: 2, name: '项目管理部' }
  const members = [
    { id: 3, name: '小李', phone: '13800002345', deptPath: [company, project, { id: 4, name: '一组' }] },
    { userId: 7, userName: '小李', employeeNo: 'U007', deptPath: [company, project, { id: 5, name: '一组' }] },
    { id: '3', name: '小李', deptPath: [company, project] },
    { id: 9, name: '小林', deptPath: [company, { id: 6, name: '其他部门' }] },
    { id: 10, name: '小王' }
  ]
  const tree = departmentMemberTree(members, { rootId: '2', disabledId: '7' })
  assert.equal(tree.length, 1)
  assert.equal(tree[0].title, '项目管理部')
  assert.equal(tree[0].selectable, false)
  assert.deepEqual(tree[0].children.map(n => n.key), ['dept:4', 'dept:5'])
  const leaves = tree[0].children.flatMap(n => n.children)
  assert.deepEqual(leaves.map(n => n.value), [3, 7])
  assert.match(leaves[0].title, /2345/)
  assert.match(leaves[0].search, /项目管理部 一组 小李/)
  assert.match(leaves[1].title, /U007/)
  assert.equal(leaves[1].disabled, true)
  assert.equal(departmentMemberTree(members).find(n => n.title === '公司直属成员').children[0].value, 10)
  assert.deepEqual(departmentMemberTree(members, { rootId: 999 }), [])
})

test('handover deletion requires its own preview, confirmation and signature even for soft deletion', async () => {
  const dialog = read('ProjectDeletionDialog')
  const executions = []
  const options = new Function('previewHandoverDeletion', 'executeHandoverDeletion',
    dialog.script.content.replace(/^import .*$/gm, '').replace('export default', 'return'))(
    async id => ({ data: { code: 'JJ-' + id, signature: 'snapshot', tables: [], projects: [], versions: 2, hidden: false } }),
    async (id, body) => executions.push({ id, body })
  )
  const vm = new Vue({ ...options, propsData: { handoverId: 8 } })
  vm.$message = { success() {} }
  await vm.load()
  assert.equal(vm.mode, 'soft')
  await vm.submit()
  vm.code = 'JJ-9'
  await vm.submit()
  assert.equal(executions.length, 0)
  vm.code = 'JJ-8'
  await vm.submit()
  assert.deepEqual(executions, [{ id: 8, body: { mode: 'soft', code: 'JJ-8', signature: 'snapshot' } }])
  vm.$destroy()
})

test('new projects offer the shared basic commission schemes without requiring one',async()=>{
  const schemes=[{code:'company-base',name:'公司基础方案',config:{salesRate:30,pmRate:15,commercialRate:5,backofficeRate:1}}]
  const {vm}=component(workspace,{deliveryRequest:async()=>({data:{contracts:[],commissionSchemes:schemes}})})
  await vm.openForm('add');assert.equal(vm.form.commissionSchemeCode,undefined)
  vm.form.commissionSchemeCode='company-base';assert.equal(vm.selectedCommissionScheme.name,'公司基础方案')
  vm.form.commissionSchemeCode=undefined;assert.equal(vm.selectedCommissionScheme,undefined)
  assert.match(workspace.template.content,/label="提成方案"/);assert.match(workspace.template.content,/不选择则本项目不设提成/);assert.doesNotMatch(workspace.template.content,/label="提成方案" required/)
  vm.$destroy()
})
test('reopening a project draft preserves its scheme and changing contracts does not choose a default',async()=>{
  const {vm}=component(workspace,{deliveryRequest:async()=>({data:{contracts:[{id:7,name:'合同',projectEndDate:'2027-12-31'}],commissionSchemes:[]}})})
  await vm.openForm('add',{id:24,status:'draft',contractId:7,draftPayload:{commissionSchemeCode:'company-base',contractId:7}})
  assert.equal(vm.form.commissionSchemeCode,'company-base');await vm.selectProjectContract(7);assert.equal(vm.form.commissionSchemeCode,'company-base');vm.$destroy()
})
test('editing reloads a legacy project scheme and clearing it sends an explicit null',async()=>{
  const calls=[],project={id:24,revision:3,contractId:7,name:'旧项目',managerUserId:8,targetDate:'2027-12-31',serviceType:'outsourcing',commissionSchemeCode:'old-company-base',commissionSchemeName:'原基础方案',commissionSchemeSnapshot:{code:'old-company-base',config:{salesRate:30,pmRate:0,commercialRate:5,backofficeRate:1}}}
  const {vm}=component(workspace,{deliveryRequest:async path=>{calls.push(path);return {data:path==='/projects/24'?project:{contracts:[{id:7}],managers:[{id:8}],commissionSchemes:[]}}}})
  await vm.openForm('edit',{id:24})
  assert.deepEqual(calls,['/projects/24','/options']);assert.equal(vm.form.commissionSchemeCode,'old-company-base');assert.equal(vm.form.revision,3)
  assert.equal(vm.selectedCommissionScheme.config.salesRate,30);assert.equal(vm.commissionSchemeOptions[0].disabled,true)
  assert.doesNotMatch(workspace.template.content,/v-if="formMode === 'add'" label="提成方案"/)
  let saved;vm.submit=async(action,payload)=>{saved=JSON.parse(JSON.stringify({action,payload}));return true}
  vm.form.commissionSchemeCode=undefined;await vm.save();assert.equal(saved.action,'edit');assert.equal(saved.payload.commissionSchemeCode,null)
  vm.$destroy()
})
test('project-space settings read back schemes, display the saved version and save only on confirmation',async()=>{
  const parsed=compiler.parseComponent(fs.readFileSync(new URL('../../src/views/eos/delivery/space/modules/ProjectSettingsDialog.vue',import.meta.url),'utf8'))
  assert.deepEqual(compiler.compile(parsed.template.content).errors,[])
  const project={id:24,revision:3,contractId:7,name:'旧项目',managerUserId:8,targetDate:'2027-12-31',serviceType:'outsourcing',commissionSchemeCode:'old-company-base',commissionSchemeName:'原基础方案',commissionSchemeSnapshot:{code:'old-company-base',config:{salesRate:30,pmRate:0,commercialRate:5,backofficeRate:1}}}
  const dependencies={ProjectServiceSettings:{},withModuleContexts:()=>({}),deliveryRequest:async()=>({data:{managers:[{id:8}],commissionSchemes:[{code:'new-company-base',name:'新基础方案',config:{salesRate:15,pmRate:15,commercialRate:0,backofficeRate:1}}]}})}
  const options=new Function(...Object.keys(dependencies),parsed.script.content.replace(/^import .*$/gm,'').replace('export default','return'))(...Object.values(dependencies))
  const vm=new Vue({...options,propsData:{visible:false,project}});const calls=[];vm.$message={success:()=>{},warning:assert.fail};vm.submitConfiguredAction=async(...args)=>{calls.push(JSON.parse(JSON.stringify(args)));return {data:{status:'completed'}}}
  await vm.open();assert.equal(vm.form.commissionSchemeCode,'old-company-base');assert.equal(vm.commissionSchemeOptions.find(r=>r.code==='old-company-base').disabled,true);assert.equal(vm.selectedCommissionScheme.config.salesRate,30)
  vm.close();assert.equal(calls.length,0)
  vm.form.commissionSchemeCode='new-company-base';assert.equal(vm.selectedCommissionScheme.config.pmRate,15);await vm.save();assert.equal(calls[0][0],'edit');assert.equal(calls[0][1].commissionSchemeCode,'new-company-base')
  vm.form.commissionSchemeCode=undefined;await vm.save();assert.equal(calls[1][1].commissionSchemeCode,null)
  vm.$destroy()
})

test('staffing loads the dedicated complete project choices without overview pagination',async()=>{
  const calls=[];const options=Array.from({length:230},(_,i)=>({id:i+1,name:'履约项目'+i}))
  const {vm}=component(workspace,{deliveryRequest:async path=>{calls.push(path);return {data:options}}})
  const person={id:77};await vm.chooseProject(person)
  assert.deepEqual(calls,['/assignable-projects']);assert.equal(vm.assignableProjects.length,230);assert.equal(vm.assignPerson.id,77);vm.$destroy()
})
test('project list and project creation show the service dates of the selected signed contract',()=>{
  const {vm}=component(workspace);vm.options={contracts:[{id:7,projectStartDate:'2026-01-01',projectEndDate:'2026-12-31'},{id:8,projectStartDate:'2027-01-01',projectEndDate:'2027-12-31'}]};vm.form={contractId:7}
  assert.deepEqual(vm.projectFormPeriod,{start:'2026-01-01',end:'2026-12-31'});vm.form.contractId=8;assert.equal(vm.projectFormPeriod.start,'2027-01-01');assert(vm.projectColumns.some(c=>c.key==='projectPeriod'));vm.$destroy()
})
test('project overview adapts to the container and only overflows at readable minimum width',()=>{
 const {vm}=component(workspace)
 assert(vm.projectColumns.slice(0,-1).every(column=>!column.width&&!column.fixed))
 assert.equal(vm.projectColumns.at(-1).className,'project-actions-cell')
 assert.match(workspace.template.content,/project-action-table/)
 assert.match(workspace.styles[0].content,/min-width:1320px/)
 vm.$destroy()
})

test('project status prioritizes a named task and the execution receipt over routine monthly work', () => {
  const {vm} = component(workspace)
  const row = { status: 'active', managerUserId: 15, recruitmentRequired: false, monthlyProgress: { status: 'missing', month: '2026-12' } }
  row.executionProgress = {status:'pending_submit'}
  assert.equal(projectStep(row).target,'launch')
  row.workflowStatus = 'running'
  row.pendingWorkflows = [{nodeType:'approval',taskName:'销售资料审核'}]
  assert.equal(projectStep(row).node,'销售资料审核')
  assert.match(projectStep(row).action,/审批意见/)
  row.pendingWorkflows = [{nodeType:'handling',taskName:'分配执行人'}]
  row.executionProgress = {status:'handling',assignExecutor:true}
  assert.match(projectStep(row).action,/指定执行人/)
  row.pendingWorkflows = []
  row.workflowStatus = 'approved'
  row.executionProgress = {status:'pending',assigneeName:'测试执行人'}
  assert.equal(projectStep(row).node,'执行办理')
  assert.match(projectStep(row).person,/测试执行人/)
  assert.match(projectStep(row).action,/我的待办/)
  assert.equal(projectRowActions(row).primary.label,'查看进度')
  row.executionProgress = {status:'done'}
  assert.match(projectStep(row).action,/登记本月/)
  vm.$destroy()
})

function component(parsed, overrides = {}) {
  const dependencies = {
    ProjectRowActions: {}, ProjectListCell: {}, isNonRecruitment, projectListColumns, recruitmentNextStep, withModuleContexts: () => ({}), deliveryRequest: async () => ({ rows: [], total: 0 }), handoverRequest: async () => ({ data: [] }), ProjectDeletionDialog: {}, ProjectDepartmentPeople: {}, ProjectServiceSettings: {}, DeliveryPeople: {}, RecruitmentForm: {}, ProjectWorkforce: {},
    jobAssignmentInfo, field: (key, label, type, extra) => ({ key, label, type, ...extra }), saveServiceJob: async () => ({ data: {} }), completeServiceJob: async () => ({}), jobFields: () => [], recruitmentRequest: async () => ({ data: {} }),
    deliveryModules: {}, projectStatuses, projectLifecycleStatus, statusInfo, recruitmentStages, recruitmentStageInfo, handoverStatusLabels, handoverStatuses, confirmProjectRecordDeletion:async()=>{}, formatTime: String,
    finished: row => ['completed', 'cancelled'].includes(row.status), eventLabels: {}, ...overrides
  }
  const options = new Function(...Object.keys(dependencies), parsed.script.content.replace(/^import .*$/gm, '').replace('export default', 'return'))(...Object.values(dependencies))
  delete options.created
  if (!overrides.keepWatch) delete options.watch
  options.methods = { ...options.methods, showModuleAction: () => true, checkModuleAction: async () => true }
  const vm = new Vue(options)
  const messages = []
  vm.$message = Object.fromEntries(['success', 'warning', 'error'].map(type => [type, message => messages.push({ type, message })]))
  return { vm, messages }
}

test('overview reminders separate unsubmitted handovers, pending reviews and approved work', async () => {
  const { vm } = component(workspace)
  const targets = []
  vm.$router = { push: target => targets.push(target) }
  vm.openForm = () => assert.fail('a pending handover must not open project creation')
  vm.pendingContracts = [{ id: 1 }, { id: 2, handoverId: 20, handoverStatus: 'draft' }, { id: 2, handoverId: 21, handoverStatus: 'approving' }]
  assert.deepEqual(vm.pendingGroups.map(group => group.key), ['submit', 'review'])
  assert.deepEqual(vm.pendingGroups.map(group => group.button), ['去提交审批', '查看审批进度'])
  await vm.openPendingGroup(vm.pendingGroups[0])
  await vm.openPendingGroup(vm.pendingGroups[1])
  assert.deepEqual(targets, [
    { path: '/delivery/handovers', query: { contractId: '2', focusHandoverId: '20' } },
    { path: '/delivery/handovers', query: { contractId: '2', focusHandoverId: '21', handoverId: '21' } }
  ])
  vm.checkModuleAction = async () => false
  await vm.openPendingGroup(vm.pendingGroups[0])
  assert.equal(targets.length, 2)
  vm.pendingContracts = [{ id: 2, handoverId: 22, handoverStatus: 'handling' }]
  assert.deepEqual(vm.pendingGroups.map(group => group.button), ['查看办理进度'])
  vm.$destroy()
})

test('the overview preselects only the chosen approved handover on its own contract', async () => {
  const { vm } = component(workspace, {
    deliveryRequest: async () => ({ data: { contracts: [{ id: 9, name: '已签合同' }] } }),
    handoverRequest: async path => {
      assert.equal(path, '/contracts/9/handovers/available')
      return { data: [{ id: 66, data: { serviceType: 'payroll_only' } }, { id: 67, data: { serviceType: 'position_outsourcing' } }] }
    }
  })
  vm.pendingContracts = [{ id: 9, handoverId: 66, handoverStatus: 'approved' }, { id: 9, handoverId: 67, handoverStatus: 'confirmed' }]
  assert.equal(vm.pendingGroups.length, 1)
  await vm.openPendingGroup(vm.pendingGroups[0])
  assert.equal(vm.pendingGroup.key, 'create')
  assert.equal(vm.formMode, '')
  await vm.followPending(vm.pendingGroup.rows[1])
  assert.equal(vm.pendingVisible, false)
  assert.equal(vm.formMode, 'add')
  assert.equal(vm.form.contractId, 9)
  assert.equal(vm.form.handoverId, 67)
  assert.equal(vm.form.serviceType, 'position_outsourcing')
  vm.$destroy()
})

test('a stale approval reminder does not leave an unlinked project form open', async () => {
  const { vm, messages } = component(workspace, { deliveryRequest: async () => ({ data: { contracts: [{ id: 9 }] } }) })
  let reloaded = false
  vm.load = async () => { reloaded = true }
  vm.pendingContracts = [{ id: 9, handoverId: 66, handoverStatus: 'approved' }]
  await vm.openPendingGroup(vm.pendingGroups[0])
  assert.equal(vm.formMode, '')
  assert.equal(reloaded, true)
  assert.equal(messages[0].type, 'warning')
  vm.$destroy()
})

test('creating from an approved handover preselects that handover and consumes the one-time route action',async()=>{
 const {vm,messages}=component(workspace,{deliveryModules:{projects:{component:'eos/delivery/projects/index'}}});let replaced
 Object.defineProperty(vm,'$route',{value:{path:'/delivery/projects',meta:{component:'eos/delivery/projects/index'},query:{create:'1',contractId:'20',handoverId:'7'}}});vm.$router={replace:async target=>{replaced=target}}
 vm.openForm=async()=>{vm.form={};return true};vm.selectProjectContract=async id=>{vm.form.contractId=id;vm.availableHandovers=[{id:7,title:'已审批交接单',data:{serviceType:'payroll_only'}}]}
 await vm.readRoute();assert.equal(vm.form.contractId,20);assert.equal(vm.form.handoverId,7);assert.equal(vm.form.serviceType,'payroll_only');assert.equal(replaced.query.create,undefined);assert.equal(replaced.query.handoverId,undefined);assert.equal(replaced.query.contractId,'20');assert.equal(messages.length,0);vm.$destroy()
})

test('an unavailable or unapproved handover is not silently attached to the new project',async()=>{
 const {vm,messages}=component(workspace,{deliveryModules:{projects:{component:'eos/delivery/projects/index'}}})
 Object.defineProperty(vm,'$route',{value:{path:'/delivery/projects',meta:{component:'eos/delivery/projects/index'},query:{create:'1',contractId:'20',handoverId:'7'}}});vm.$router={replace:async()=>{}};vm.openForm=async()=>true;vm.selectProjectContract=async()=>{vm.availableHandovers=[]}
 await vm.readRoute();assert.equal(vm.form.handoverId,undefined);assert.equal(messages[0].type,'warning');vm.$destroy()
})

test('the simplified overview keeps all statuses and recruitment stages in the list filters', async () => {
  const calls=[]
  const {vm}=component(workspace,{deliveryRequest:async(path,query)=>{calls.push({...query});return {rows:[],total:0}}})
  assert.deepEqual(vm.availableStatuses.map(s=>s.value),['all','draft','active','paused','completed','cancelled'])
  assert.deepEqual(vm.overviewMetrics.map(metric=>metric.key),['total','active','overdue'])
  assert(vm.recruitmentStages.some(item=>item.value==='pending'))
  vm.query.recruitmentStage='pending'
  vm.refresh()
  await Vue.nextTick();assert.equal(calls.at(-1).status,'active');assert.equal(calls.at(-1).recruitmentStage,'pending')
  vm.query.recruitmentRequired='0';vm.recruitmentFilterChanged();assert.equal(vm.query.recruitmentStage,undefined)
  vm.$destroy()
})

test('the handover shortcut checks permission and leaves project filters alone', async () => {
  const {vm}=component(workspace)
  assert.match(workspace.template.content,/待创建交接单/)
  assert.match(workspace.template.content,/@click="createHandover"/)
  const targets=[]
  vm.$router={push:target=>targets.push(target)}
  vm.page=3
  vm.query.status='paused'
  vm.checkModuleAction=async check=>{
    assert.equal(check.module,'handovers')
    assert.equal(check.action,'add')
    return false
  }
  await vm.createHandover()
  assert.equal(targets.length,0)
  vm.checkModuleAction=async()=>true
  await vm.createHandover()
  assert.deepEqual(targets,[{path:'/delivery/handovers',query:{create:'1'}}])
  assert.equal(vm.query.status,'paused')
  assert.equal(vm.page,3)
  vm.summary = { pendingHandover: 1, pendingHandoverSignature: 1 }
  let info
  vm.$message.info = text => { info = text }
  await vm.createHandover()
  assert.match(info, /签署/)
  assert.equal(targets.length, 1)
  vm.$destroy()
})

test('saving a project draft does not submit creation approval or require a manager', async () => {
  let saved
  const {vm}=component(workspace,{handoverRequest:async(...args)=>{saved=args;return {data:{id:9}}}})
  vm.form={name:'稍后完善',contractId:7};vm.submitConfiguredAction=()=>assert.fail('draft must not submit a workflow');vm.load=async()=>{}
  await vm.saveProjectDraft();assert.equal(saved[0],'/projects/drafts');assert.equal(saved[1],'post');assert.equal(saved[2].managerUserId,undefined);assert.equal(vm.query.status,'draft');vm.$destroy()
})

test('monthly fulfillment template compiles and its confirmation never submits project conclusion', async () => {
  const source=read('ProjectMonthlyFulfillment');assert.deepEqual(compiler.compile(source.template.content).errors,[])
  const deps={withModuleContexts:()=>({}),BusDetail:{},workforceRequest:async()=>({data:{ready:true,missing:[]}})}
  const options=new Function(...Object.keys(deps),source.script.content.replace(/^import .*$/gm,'').replace('export default','return'))(...Object.values(deps))
  let confirmation,submitted
  const ctx={project:{id:41,name:'月结项目'},$antdconfirm:value=>{confirmation=value},submitConfiguredAction:async(...args)=>{submitted=args;return undefined}}
  await options.methods.complete.call(ctx,{id:8,serviceMonth:'2026-12',revision:3});assert.equal(submitted,undefined);assert.match(confirmation.content,/整个项目继续履约/)
  await confirmation.onOk();assert.equal(submitted[0],'month_complete');assert.deepEqual(submitted[1],{projectId:41,fulfillmentId:8,revision:3,title:'月结项目 2026-12月度履约确认'});assert.equal(submitted[1].status,undefined)
})

test('monthly confirmation lists every unfinished item before offering final confirmation',async()=>{
 const source=read('ProjectMonthlyFulfillment'),missing=[{key:'payrollService',label:'本月工资资料',description:'尚未录入本月工资资料',nextStep:'由项目负责人录入并保存工资资料'},{key:'socialInsuranceService',label:'代缴社保',description:'尚未勾选已办理',nextStep:'在月度履约修改'}]
 let checkedPath
 const deps={withModuleContexts:()=>({}),BusDetail:{},workforceRequest:async(project,path)=>{assert.equal(project,41);checkedPath=path;return {data:{ready:false,missing}}}}
 const options=new Function(...Object.keys(deps),source.script.content.replace(/^import .*$/gm,'').replace('export default','return'))(...Object.values(deps))
 const ctx={project:{id:41},$antdconfirm:()=>assert.fail('unfinished services cannot open final confirmation'),submitConfiguredAction:()=>assert.fail('precheck must not submit workflow')}
 await options.methods.complete.call(ctx,{id:8,serviceMonth:'2026-12',revision:3});assert.equal(checkedPath,'/monthly-fulfillments/8/completion-check');assert.equal(ctx.completionReview.check.missing.length,2);assert.equal(ctx.checkingId,null)
})

test('completed month guides to a bill with the exact project and month and reuses an existing bill',async()=>{
 const source=read('ProjectMonthlyFulfillment'),deps={withModuleContexts:()=>({}),BusDetail:{}}
 const options=new Function(...Object.keys(deps),source.script.content.replace(/^import .*$/gm,'').replace('export default','return'))(...Object.values(deps))
 let target,grant
 const ctx={project:{id:41,contractId:27},checkModuleAction:async value=>{grant=value;return true},$router:{push:value=>{target=value}}}
 await options.methods.openBill.call(ctx,{id:8,serviceMonth:'2026-12',statementId:0})
 assert.equal(grant.module,'finance');assert.equal(grant.action,'add');assert.equal(target.path,'/finance/statements');assert.deepEqual(target.query,{create:'1',projectId:'41',contractId:'27',serviceMonth:'2026-12',from:'monthly-fulfillment'})
 await options.methods.openBill.call(ctx,{id:8,serviceMonth:'2026-12',statementId:56});assert.equal(target.query.statementId,'56');assert.equal(target.query.create,undefined)
 ctx.checkModuleAction=async()=>false;target=null;await options.methods.openBill.call(ctx,{serviceMonth:'2026-12',statementId:0});assert.equal(target,null)
})

test('lifecycle labels are independent from monthly form progress and preserve terminal or paused states',()=>{
 const {vm}=component(workspace)
 const service={status:'unassigned',managerUserId:7,recruitmentRequired:false,serviceFormActiveCount:2,serviceFormPendingCount:1}
 assert.equal(vm.projectState(service).label,'履约中')
 assert.equal(vm.projectState({...service,managerUserId:null}).label,'履约中')
 assert.equal(vm.projectState({...service,status:'paused',managerUserId:null}).label,'已暂停')
 assert.equal(vm.projectState({...service,status:'completed',managerUserId:null}).label,'已结案')
 assert.equal(vm.projectState({...service,recruitmentRequired:true}).label,'履约中');vm.$destroy()
})
test('summary cards filter the current paginated workspace without discarding the other business filters',async()=>{
 const calls=[]
 const {vm}=component(workspace,{deliveryRequest:async(path,query)=>{calls.push({path,query});return {rows:[],total:31,summary:{active:12},serviceTypes:[{value:'a',label:'自定义服务'}]}}})
 vm.query.keyword='客户';vm.query.serviceType='a';vm.query.recruitmentRequired='1';vm.page=3
 vm.selectMetric(vm.overviewMetrics.find(metric=>metric.key==='active'))
 await Vue.nextTick();assert.equal(vm.page,1);assert.equal(calls.at(-1).path,'/projects')
 assert.equal(calls.at(-1).query.status,'active');assert.equal(calls.at(-1).query.serviceType,'a');assert.equal(calls.at(-1).query.recruitmentRequired,'1')
 assert.equal(vm.total,31);assert.equal(vm.summary.active,12);assert.equal(vm.serviceTypes[0].label,'自定义服务')
 vm.selectMetric(vm.overviewMetrics.find(metric=>metric.key==='overdue'));assert.equal(vm.query.status,'active');assert.equal(vm.overdue,true)
 vm.selectMetric(vm.overviewMetrics.find(metric=>metric.key==='active'));assert.equal(vm.query.status,'active')
 vm.reset();assert.equal(vm.query.serviceType,undefined);assert.equal(vm.query.recruitmentRequired,undefined);assert.equal(vm.overdue,false);vm.$destroy()
})
test('non-recruitment filtering clears inapplicable statuses and keeps manager and lifecycle filters',()=>{
 const {vm}=component(workspace);vm.load=()=>{}
 vm.query.status='pending';vm.query.recruitmentRequired='0';vm.recruitmentFilterChanged();assert.equal(vm.query.status,'active')
 assert(!vm.availableStatuses.some(item=>['unassigned','pending','guarantee'].includes(item.value)))
 vm.query.status='manager_unassigned';vm.recruitmentFilterChanged();assert.equal(vm.query.status,'active')
 assert(vm.availableStatuses.some(item=>item.value==='active'));vm.$destroy()
})

test('service JD uses only basic fields and insurance notes, saves a draft without recruitment requests', async () => {
  let saved
  const { vm } = component(workspace, {
    deliveryRequest: async () => ({ data: { managers: [{ id: 7, name: 'PM' }], currentUserId: 7, contracts: [] } }),
    jobFields: () => ['title','customerId','contractId','ownerUserId','headcount','salaryMin'].map(key => ({ key })),
    recruitmentRequest: () => assert.fail('service JD must not create a recruitment job'),
    saveServiceJob: async (...args) => { saved = args; return { data: { id: 90 } } }
  })
  vm.detail = { id: 8, revision: 3, customerId: 4, contractId: 12, serviceType: 'full_risk_transfer', recruitmentRequired:false, managerUserId: 7 }
  await vm.createJob()
  assert.equal(vm.jobEditor.service, true)
  assert.deepEqual(vm.jobEditor.fields.map(item => item.key), ['title','customerId','contractId','ownerUserId','socialInsurance','housingFund','commercialInsurance'])
  vm.load = async () => {}
  vm.openDetail = async () => {}
  await vm.saveProjectJob({ title: '客服挂靠', ownerUserId: 7, socialInsurance: '五险' })
  assert.equal(saved[0], 8)
  assert.equal(saved[2].socialInsurance, '五险')
  vm.$destroy()
})

test('service JD submits the existing configured workflow after confirmation with its own revision', async () => {
  const { vm } = component(workspace)
  let confirmation, submitted
  vm.detail = { id: 8, revision: 3 }
  vm.$antdconfirm = value => { confirmation = value }
  vm.submitConfiguredAction = async (...args) => { submitted = args; return { data: {} } }
  vm.load = async () => {}
  vm.openDetail = async () => {}
  await vm.submitServiceJob({ id: 90, title: '客服', revision: 2 })
  assert.equal(submitted, undefined)
  await confirmation.onOk()
  assert.equal(submitted[0], 'service_followup')
  assert.equal(submitted[1].jobId, 90)
  assert.equal(submitted[1].jobRevision, 2)
  assert.equal(submitted[3], 'projects')
  vm.$destroy()
})

test('project detail and staffing templates compile for Vue 2', () => {
  for (const source of [workspace, people]) assert.deepEqual(compiler.compile(source.template.content).errors, [])
})

test('handover association remains visible before selecting a contract and when approved options are empty', async () => {
  const { vm } = component(workspace, { window: { innerWidth: 1440 } })
  vm.$route = { query: {} }
  Object.assign(vm.$options, compiler.compileToFunctions(workspace.template.content))
  vm.formMode = 'add'
  const find = (node, label) => {
    if (node?.data?.attrs?.label === label) return node
    return (node?.children || []).map(child => find(child, label)).find(Boolean)
  }
  assert(find(vm._render(), '关联交接单'))
  vm.options = { contracts: [{ id: 12, name: '生效合同' }] }
  await vm.selectProjectContract(12)
  assert.equal(vm.availableHandovers.length, 0)
  assert(find(vm._render(), '关联交接单'))
  vm.formMode = 'edit'
  assert.equal(find(vm._render(), '关联交接单'), undefined)
  vm.$destroy()
})

test('project creation uses a wide form with a separate footer and compact service options', () => {
  const { vm } = component(workspace, { window: { innerWidth: 1440 }, ProjectServiceSettings: { props: { compact: Boolean } } })
  vm.$route = { query: {} }
  Object.assign(vm.$options, compiler.compileToFunctions(workspace.template.content))
  vm.formMode = 'add'
  const visit = (node, match) => match(node) ? node : (node.children || []).map(child => visit(child, match)).find(Boolean)
  const modal = visit(vm._render(), node => node.tag === 'a-modal' && node.data.attrs.title === vm.formTitle)
  assert.equal(modal.data.attrs.width, 'min(1240px, 96vw)')
  assert.equal(vm.projectBodyStyle.overflowY, 'auto')
  assert.ok(visit(modal, node => node.data?.staticClass === 'project-basics'))
  const settings = visit(modal, node => node.componentOptions?.tag === 'project-service-settings')
  assert.equal(settings.componentOptions.propsData.compact, '')
  assert.ok(modal.children.some(node => node.data?.slot === 'footer'))
  const service = read('ProjectServiceSettings')
  assert.deepEqual(compiler.compile(service.template.content).errors, [])
  vm.formMode = 'jobs'
  assert.deepEqual(vm.projectBodyStyle, {})
  vm.$destroy()
})

test('handover codes prefill new projects and empty legacy drafts but never replace manual edits on reload', async () => {
  const handovers = [{ id: 41, data: { serviceType: 'position_outsourcing' } }, { id: 42, data: { serviceType: 'payroll_only' } }]
  const { vm } = component(workspace, { handoverRequest: async () => ({ data: handovers }) })
  vm.form = { contractId: 12 }
  await vm.loadAvailableHandovers()
  vm.selectProjectHandover(41)
  assert.equal(vm.form.serviceType, 'position_outsourcing')
  vm.form.serviceType = 'custom'
  await vm.loadAvailableHandovers()
  assert.equal(vm.form.serviceType, 'custom')
  assert.equal(handovers[0].data.serviceType, 'position_outsourcing')
  vm.selectProjectHandover(42)
  assert.equal(vm.form.serviceType, 'payroll_only')
  vm.selectProjectHandover(undefined)
  assert.equal(vm.form.serviceType, undefined)
  vm.form = { contractId: 12, handoverId: 41 }
  await vm.loadAvailableHandovers()
  assert.equal(vm.form.serviceType, 'position_outsourcing')
  vm.$destroy()
})

test('inactive handover service types prompt a new choice instead of showing an invalid code', async () => {
  const { vm, messages } = component(workspace)
  vm.options = { serviceTypes: [{ value: 'active' }] }
  vm.availableHandovers = [{ id: 60, data: { serviceType: 'retired' } }]
  vm.form = { contractId: 12, serviceType: 'active' }
  vm.selectProjectHandover(60)
  assert.equal(vm.form.handoverId, 60)
  assert.equal(vm.form.serviceType, undefined)
  assert.equal(messages[0].type, 'warning')
  vm.$destroy()
})

test('switching contracts clears the selected handover and ignores responses from the previous contract', async () => {
  const pending = new Map()
  const { vm } = component(workspace, { handoverRequest: path => new Promise((resolve, reject) => pending.set(path, { resolve, reject })) })
  vm.options = { contracts: [{ id: 12, name: '合同甲' }, { id: 13, name: '合同乙' }] }
  vm.form = { handoverId: 77 }
  const first = vm.selectProjectContract(12)
  assert.equal(vm.form.handoverId, undefined)
  const second = vm.selectProjectContract(13)
  pending.get('/contracts/13/handovers/available').resolve({ data: [{ id: 82, title: '乙交接单', status: 'approved' }] })
  await second
  pending.get('/contracts/12/handovers/available').resolve({ data: [{ id: 81, title: '甲交接单', status: 'approved' }] })
  await first
  assert.equal(vm.form.contractId, 13)
  assert.deepEqual(vm.availableHandovers.map(h => h.id), [82])
  assert.equal(vm.handoversLoading, false)
  vm.$destroy()
})

test('handover loading failures can be retried and closing the dialog ignores late results', async () => {
  let reject, resolve
  const { vm, messages } = component(workspace, { handoverRequest: () => new Promise((ok, fail) => { resolve = ok; reject = fail }) })
  vm.form = { contractId: 12 }
  const failure = vm.loadAvailableHandovers()
  reject(new Error('网络错误'))
  await failure
  assert.equal(vm.handoverLoadError, true)
  assert.equal(vm.handoversLoading, false)
  assert.equal(messages.at(-1).message, '网络错误')
  const retry = vm.loadAvailableHandovers()
  resolve({ data: [{ id: 88, title: '已通过交接单', status: 'approved' }] })
  await retry
  assert.equal(vm.handoverLoadError, false)
  assert.equal(vm.availableHandovers[0].id, 88)
  const closed = vm.loadAvailableHandovers()
  vm.closeForm()
  resolve({ data: [{ id: 99 }] })
  await closed
  assert.equal(vm.availableHandovers.length, 0)
  assert.equal(vm.handoversLoading, false)
  vm.$destroy()
})

test('creating a project sends the selected approved handover through the configured creation workflow', async () => {
  const { vm } = component(workspace)
  vm.formMode = 'add'
  vm.options = { managers: [{ id: 7 }] }
  vm.form = { name: '关联交接项目', contractId: 12, managerUserId: 7, targetDate: '2027-01-01', serviceType: 'custom', handoverId: 88 }
  let submitted
  vm.submit = async (action, payload) => { submitted = { action, payload }; return true }
  await vm.save()
  assert.equal(submitted.action, 'add')
  assert.equal(submitted.payload.handoverId, 88)
  assert.equal(submitted.payload.contractId, 12)
  assert.equal(vm.formMode, '')
  vm.$destroy()
})

test('an approved handover stays selectable when it already serves active or finished projects', async () => {
  const handover = { id: 88, title: '共用交接', status: 'approved', sourceVersionNo: 1, projectCount: 3, activeProjectCount: 1, completedProjectCount: 1, cancelledProjectCount: 1 }
  const { vm } = component(workspace, { handoverRequest: async () => ({ data: [handover] }) })
  vm.form = { contractId: 12, handoverId: 88 }
  await vm.loadAvailableHandovers()
  assert.equal(vm.form.handoverId, 88)
  assert.equal(vm.availableHandovers.length, 1)
  assert.equal(vm.handoverUsage(vm.availableHandovers[0]), '已关联3个进行中项目')
  vm.$destroy()
})

test('handover management finds the source through every linked project and opens the selected project', async () => {
  const parsed = compiler.parseComponent(fs.readFileSync(new URL('../../src/views/eos/delivery/handovers/index.vue', import.meta.url), 'utf8'))
  assert.deepEqual(compiler.compile(parsed.template.content).errors, [])
  const { vm } = component(parsed, { HandoverEditor: {}, HandoverView: {}, HandoverHandling: {} })
  vm.$route = { query: { projectId: '23' } }
  vm.rows = [{ id: 3, rowKey: '3:22', projectId: 22 }, { id: 3, rowKey: '3:23', projectId: 23 }, { id: 4, rowKey: '4:24', projectId: 24 }]
  assert.deepEqual(vm.filteredRows.map(h => h.rowKey), ['3:23'])
  let opened
  vm.$router = { push: target => { opened = target } }
  vm.openProject({ id: 23 })
  assert.equal(opened, '/delivery/projects/23/space?tab=handover')
  vm.$destroy()
})

test('personal projects default to the existing active state and reset preserves this filter', async () => {
  const calls = []
  const { vm } = component(workspace, { deliveryRequest: async (path, query) => { calls.push({ path, query: { ...query } }); return { rows: [], total: 0 } } })
  vm.mode = 'my'
  assert.equal(vm.query.status, 'active')
  assert(vm.projectColumns.some(column => column.key === 'state'))
  assert(!vm.availableStatuses.some(status => status.value === 'ongoing' || status.label === '进行中的'))
  assert(vm.availableStatuses.some(status => status.value === 'completed'))
  await vm.load()
  assert.equal(calls.at(-1).path, '/my-projects')
  assert.equal(calls.at(-1).query.status, 'active')
  vm.query.status = 'cancelled'
  vm.reset()
  assert.equal(vm.query.status, 'active')
  assert.equal(calls.at(-1).query.status, 'active')
  vm.$destroy()
})
test('assignment requires explicit staff selection and retains input after a failed submission', async () => {
  const { vm, messages } = component(workspace)
  let attempts = 0
  vm.formMode = 'assign'
  vm.form = { projectId: 8, revision: 2, reason: '项目分配' }
  vm.submitConfiguredAction = async () => { attempts++; throw new Error('数据已更新') }
  await vm.save()
  assert.equal(attempts, 0)
  vm.form.ownerUserId = 27
  await vm.save()
  assert.equal(attempts, 1)
  assert.equal(vm.formMode, 'assign')
  assert.equal(vm.form.reason, '项目分配')
  assert.equal(vm.saving, false)
  assert.equal(messages.at(-1).type, 'error')
  vm.$destroy()
})
test('project status selection is reactive when the status form opens', async () => {
  const { vm } = component(workspace)
  const row = { id: 8, revision: 2, status: 'active' }
  await vm.openForm('status', row)
  let observed
  vm.$watch('form.status', value => { observed = value })
  vm.form.status = 'guarantee'
  await Vue.nextTick()
  assert.equal(vm.form.status, 'guarantee')
  assert.equal(observed, 'guarantee')
  vm.$destroy()
})
test('published approval submission refreshes server state without claiming allocation is effective', async () => {
  const { vm, messages } = component(workspace)
  let refreshed = 0, submitted
  vm.formMode = 'assign'
  vm.formRow = { name: '广州招聘项目' }
  vm.form = { projectId: 8, revision: 2, ownerUserId: 27, collaborators: [], reason: '调整分工' }
  vm.load = async () => { refreshed++ }
  vm.submitConfiguredAction = async (action, payload) => { submitted = { action, payload }; return { data: { status: 'pendingApproval' } } }
  await vm.save()
  assert.equal(submitted.action, 'assign')
  assert.equal(submitted.payload.revision, 2)
  assert.equal(vm.formMode, '')
  assert.equal(refreshed, 1)
  assert.match(messages.at(-1).message, /审批，通过后生效/)
  vm.$destroy()
})
test('my projects shows recruitment tasks only and keeps project lifecycle actions in the ledger', () => {
  const { vm } = component(workspace)
  assert.deepEqual(vm.moreActions({ status: 'completed' }), [])
  assert.deepEqual(vm.moreActions({ status: 'active', workflowStatus: 'running' }), [])
  assert(!vm.moreActions({ status: 'pending', canAccept: false }).some(action => action.key === 'accept'))
  assert(vm.moreActions({ status: 'pending', canAccept: true }).some(action => action.key === 'accept'))
  vm.mode = 'my'
  vm.showModuleAction = () => true
  assert.deepEqual(vm.moreActions({ status: 'active', canManageJobs: true }), [])
  assert.deepEqual(vm.moreActions({ status: 'pending', canAccept: true, canManageJobs: true }).map(action => action.key), ['accept'])
  assert.deepEqual(vm.visibleEvents({ events: [{ eventType: 'followup' }, { eventType: 'accept' }] }).map(event => event.eventType), ['accept'])
  vm.mode = 'projects'
  for (const mode of ['projects', 'overview']) {
    vm.mode = mode
    assert(!vm.moreActions({ status: 'active' }).some(action => action.key === 'followup'))
    assert.deepEqual(vm.visibleEvents({ events: [{ eventType: 'followup' }, { eventType: 'accept' }] }).map(event => event.eventType), ['followup', 'accept'])
  }
  vm.$destroy()
})

test('project ledger retains job linking and editing in the guided action menu', async () => {
  const row = { id: 8, revision: 3, name: '签约交付项目', status: 'unassigned' }
  const { vm } = component(workspace, { deliveryRequest: async path => ({ data: path === '/projects/8' ? { ...row, customerId: 4, contractId: 12 } : [] }) })
  const template = workspace.template.content
  assert(vm.tableOperations({...row,managerUserId:7,status:'active',recruitmentRequired:true}).some(action=>action.key==='createJob'))
  const menu=projectRowActions({...row, managerUserId:7}, {operations:vm.tableOperations(row)})
  assert.equal(menu.primary.key,'createJob')
  for (const key of ['edit','associateJob']) assert(menu.more.some(action=>action.key===key))
  assert.doesNotMatch(template, />准备 JD<\/a>/)
  assert.match(template, /association-empty/)
  assert.match(template, /@click="prepareJobFromAssociation"[^>]*>新建 JD 并关联/)
  assert.match(workspace.script.content, /import RecruitmentForm from '\.\.\/\.\.\/recruitment\/components\/RecruitmentForm\.vue'/)
  assert(!vm.moreActions(row).some(action => action.key === 'jobs'))

  let prepared
  vm.formRow = row
  vm.formMode = 'jobs'
  vm.createJob = async () => { prepared = vm.detail }
  await vm.prepareJobFromAssociation()
  assert.equal(vm.formMode, '')
  assert.equal(prepared.id, row.id)
  assert.equal(prepared.contractId, 12)
  vm.$destroy()
})

test('acceptance opens the registered Ant confirmation and submits only after confirmation', async () => {
  const { vm } = component(workspace)
  let dialog, submitted
  vm.$antdconfirm = options => { dialog = options }
  vm.submit = async (...args) => { submitted = args; return true }
  const project = { id: 8, revision: 3, name: '客户招聘项目', targetDate: '2027-01-01' }
  await vm.runAction('accept', project)
  assert.equal(dialog.title, '确认接单？')
  assert.match(dialog.content, /客户招聘项目/)
  assert.equal(submitted, undefined)
  assert.equal(await dialog.onOk(), true)
  assert.deepEqual(submitted, ['accept', { projectId: 8, revision: 3 }])
  vm.$destroy()
})

test('unlinking a job confirms first and propagates rejection so the dialog remains open', async () => {
  const { vm } = component(workspace)
  let dialog, submitted
  vm.detail = { id: 8, revision: 4 }
  vm.$antdconfirm = options => { dialog = options }
  vm.submit = async (...args) => { submitted = args; throw new Error('已有招聘记录，请保留关联') }
  vm.unlinkJob({ id: 12 })
  assert.equal(dialog.title, '解除职位关联？')
  assert.equal(submitted, undefined)
  await assert.rejects(dialog.onOk(), /已有招聘记录/)
  assert.deepEqual(submitted, ['unlink_job', { projectId: 8, revision: 4, operation: 'unlink', jobId: 12, reason: '解除尚无招聘记录的职位关联' }])
  vm.$destroy()
})
test('automatic project loads in overview and remains editable through configured actions', async () => {
  const contract = { id: 12, name: '客户招聘合同', customerName: '客户甲', projectCount: 1 }
  const project = { id: 8, revision: 0, name: contract.name, serviceType: 'recruitment', contractId: 12, managerUserId: 7, targetDate: '2027-01-01', status: 'unassigned' }
  const { vm } = component(workspace, { deliveryRequest: async path => path === '/projects'
    ? { summary: { unassigned: 1 }, rows: [project],total:1 }
    : path === '/projects/8' ? { data: project } : { data: { contracts: [contract], managers: [{ id: 7, name: '项目经理' }], currentUserId: 7 } } })
  vm.mode = 'overview'
  await vm.load()
  assert.equal(vm.rows[0].id, 8)
  assert.equal(vm.summary.unassigned, 1)
  await vm.openForm('edit', project)
  assert.equal(vm.form.contractId, 12)
  assert.equal(vm.form.name, contract.name)
  assert.equal(vm.form.projectId, 8)
  assert.equal(vm.form.managerUserId, 7)
  vm.form.targetDate = '2027-01-01'
  let submitted
  vm.submitConfiguredAction = async (...args) => { submitted = args; return { data: { status: 'pendingApproval' } } }
  await vm.save()
  assert.equal(submitted[0], 'edit')
  assert.equal(submitted[1].contractId, 12)
  assert.equal(submitted[3], 'projects')
  assert.equal(vm.formMode, '')
  assert(vm.moreActions({ status: 'unassigned' }).some(action => action.key === 'assign'))
  assert(!vm.tableOperations({ status: 'unassigned' }).some(action => action.key === 'assign'))
  assert(vm.tableOperations({ status: 'active' }).some(action => action.key === 'assign'))
  vm.$destroy()
})

test('editing a legacy project leaves manager empty until explicitly selected and requires it before submission', async () => {
  const { vm, messages } = component(workspace, { deliveryRequest: async path => path === '/projects/8' ? {data:project} : ({ data: { contracts: [{ id: 12 }], managers: [{ id: 7, name: '项目人员' }], currentUserId: 7 } }) })
  const project = { id: 8, revision: 0, name: '签约后待安排', serviceType: 'recruitment', contractId: 12, targetDate: '2027-01-01', managerUserId: null }
  await vm.openForm('edit', project)
  assert.equal(vm.form.managerUserId, undefined)
  let submitted
  vm.submit = async (action, payload) => { submitted = { action, payload }; return true }
  await vm.save()
  assert.equal(submitted, undefined)
  assert.equal(messages.at(-1).message, '请选择项目负责人')
  vm.form.managerUserId = 7
  await vm.save()
  assert.equal(submitted.action, 'edit')
  assert.equal(submitted.payload.managerUserId, 7)
  vm.$destroy()
})

test('shared project lists show all three responsibilities inside one column', () => {
  const { vm } = component(workspace)
  assert.equal(vm.projectColumns.filter(column => column.key === 'owners').length, 1)
  const template = workspace.template.content
  const responsibilities = read('ProjectListCell').template.content
  assert.match(responsibilities, /销售负责人：.*row.salesName/)
  assert.match(responsibilities, /项目负责人：.*row.managerName/)
  assert.match(responsibilities, /交付负责人：.*row.ownerName/)
  assert(vm.projectColumns.some(column => column.key === 'associatedJobs' && column.title === '关联职位 / 服务内容'))
  assert.match(template, /v-for="job in row.jobs"/)
  assert.match(template, /class="unlinked-job">未关联职位/)
  assert.match(template, /已关联职位（无查看权限）/)
  vm.$destroy()
})

test('a delayed staff search cannot overwrite a newer search result', async () => {
  let completeOld
  const { vm } = component(people, { deliveryRequest: (_, query) => query.keyword === '旧查询' ? new Promise(resolve => { completeOld = resolve }) : Promise.resolve({ rows: [{ id: 2, name: '新查询结果' }], total: 1 }) })
  vm.keyword = '旧查询'
  const old = vm.load()
  vm.keyword = '新查询'
  await vm.load()
  completeOld({ rows: [{ id: 1, name: '旧查询结果' }], total: 1 })
  await old
  assert.equal(vm.rows[0].id, 2)
  assert.equal(vm.loading, false)
  vm.$destroy()
})

test('personal project page uses its own list, detail and action module without ledger access', async () => {
  const calls = []
  const row = { id: 8, revision: 2, name: '我的招聘项目', status: 'active', canManageJobs: true }
  const { vm } = component(workspace, { deliveryRequest: async (path, query) => {
    calls.push({ path, query })
    return path === '/my-projects' ? { rows: [row], total: 1 } : { data: row }
  } })
  vm.mode = 'my'
  vm.showModuleAction = module => module !== 'projects'
  const navigations=[];vm.$router={push:async route=>navigations.push(route)}
  const checked = []
  vm.checkModuleAction = async options => { checked.push(options.module); return options.module === 'my' }
  await vm.load()
  await vm.openDetail(8, 'jobs')
  assert.deepEqual(calls.map(call => call.path), ['/my-projects', '/my-projects/8'])
  assert.deepEqual(navigations,[{path:'/delivery/projects/8/space',query:{tab:'jobs'}}])
  assert.equal(vm.detailVisible,false)
  assert.deepEqual(checked, ['my'])
  assert(!vm.canAct('jobs', row))
  assert(!vm.canAct('edit', row))
  assert(!vm.canAct('assign', row))
  assert(!vm.canAct('status', row))
  assert(!vm.canAct('jobs', { ...row, canManageJobs: false }))
  assert.deepEqual(vm.projectColumns.map(column => column.key), ['project', 'state', 'owners', 'progress', 'recruitmentService', 'associatedJobs', 'projectPeriod', 'createTime', 'actions'])
  assert.match(vm.pageDescription, /招聘进度/)
  assert.doesNotMatch(vm.pageDescription, /登记跟进/)
  assert.equal(vm.query.bucket, undefined)
  let submission
  vm.submitConfiguredAction = async (...args) => { submission = args; return { data: { status: 'pendingApproval' } } }
  assert.equal(vm.visibleEvents({ events: [{ eventType: 'followup' }, { eventType: 'accept' }] }).length, 1)
  assert(vm.moreActions(row).every(action => ['accept'].includes(action.key)))
  assert.doesNotMatch(workspace.template.content, /登记跟进/)
  vm.$destroy()
})

test('job assignment submits its separate configured button', async () => {
  const { vm } = component(workspace)
  vm.formMode = 'jobAssign'
  vm.form = { projectId: 8, revision: 2, jobId: 12, jobRevision: 3, operation: 'assign', ownerUserId: 27, reason: '按职位安排负责人员' }
  let action
  vm.submit = async code => { action = code; return true }
  await vm.save()
  assert.equal(action, 'assign_job')
  vm.$destroy()
})

test('PM creates a JD with fixed customer and contract and saves the project identity atomically', async () => {
  const requests = []
  const project = { id: 8, revision: 3, name: '客户交付项目', customerId: 4, customerName: '客户甲', contractId: 12, contractName: '招聘合同', managerUserId: 7, targetDate: '2027-01-01' }
  const { vm, messages } = component(workspace, {
    jobFields: () => [{ key: 'title' }, { key: 'customerId' }, { key: 'contractId' }],
    recruitmentRequest: async (path, method, data) => {
      requests.push({ path, method, data })
      return path === '/options' ? { data: { customers: [], contracts: [], users: [{ id: 7, name: 'PM' }], currentUserId: 7 } } : { data: { id: 90 } }
    }
  })
  vm.detail = project
  await vm.createJob()
  assert.equal(vm.jobEditor.projectId, 8)
  assert.equal(vm.jobEditor.initial.customerId, 4)
  assert.equal(vm.jobEditor.initial.contractId, 12)
  assert(vm.jobEditor.fields.filter(f => ['customerId', 'contractId'].includes(f.key)).every(f => f.disabled))
  const refreshes = []
  vm.load = async () => refreshes.push('list')
  vm.openDetail = async (id, tab) => refreshes.push({ id, tab })
  await vm.saveProjectJob({ title: '门店运营', headcount: 3 })
  assert.equal(requests.at(-1).path, '/jobs')
  assert.equal(requests.at(-1).data.projectId, 8)
  assert.equal(requests.at(-1).data.projectRevision, 3)
  assert.deepEqual(refreshes, ['list', { id: 8, tab: 'jobs' }])
  assert.equal(vm.jobEditor, null)
  assert.match(messages.at(-1).message, /自动关联/)
  vm.$destroy()
})

test('unfinished JD sends PM to job preparation before allocating staff, while demand confirmation uses the job module', async () => {
  const { vm } = component(workspace)
  let detail, submission
  vm.openDetail = async (...args) => { detail = args }
  await vm.openForm('assign', { id: 8, status: 'unassigned', readyForAssignment: false, assignmentBlockedReason: '请先确认 JD' })
  assert.deepEqual(detail, [8, 'jobs'])
  assert.equal(vm.formMode, '')
  vm.detail = { id: 8 }
  vm.load = async () => {}
  vm.submitConfiguredAction = async (...args) => { submission = args; return { data: { status: 'pendingApproval' } } }
  await vm.confirmDemand({ id: 90, revision: 2, title: '门店运营' })
  assert.equal(submission[0], 'demand')
  assert.equal(submission[1].entityId, 90)
  assert.equal(submission[1].revision, 2)
  assert.equal(submission[3], 'jobs')
  vm.$destroy()
})

test('choosing a project in the standalone JD form keeps both its customer and contract', async () => {
  const form = compiler.parseComponent(fs.readFileSync(new URL('../../src/views/eos/recruitment/components/RecruitmentForm.vue', import.meta.url), 'utf8'))
  const { vm } = component(form, { IndustrySelect: {}, keepWatch: true })
  vm.fields = [{ key: 'projectId', type: 'project', required: true, options: [{ id: 8, customerId: 4, contractId: 12, name: '客户交付项目' }] }, { key: 'customerId', required: true }, { key: 'contractId', required: true }]
  vm.$set(vm.form, 'projectId', 8)
  await Vue.nextTick()
  assert.equal(vm.form.customerId, 4)
  assert.equal(vm.form.contractId, 12)
  let submitted
  vm.$on('submit', values => { submitted = values })
  vm.submit()
  assert.equal(submitted.projectId, 8)
  assert.equal(submitted.customerId, 4)
  assert.equal(submitted.contractId, 12)
  vm.form.projectId = undefined
  await Vue.nextTick()
  assert.equal(vm.form.customerId, undefined)
  assert.equal(vm.form.contractId, undefined)
  vm.$destroy()
})


test('project assignment is the prerequisite for per-job overrides, with a single link entry in detail', async () => {
  const { vm, messages } = component(workspace)
  const job = { id: 12, revision: 3, ownerUserId: 7, ownerName: 'PM', status: 'recruiting' }
  vm.detail = { id: 8, revision: 2, status: 'unassigned', ownerUserId: 0 }
  assert.equal(vm.canAssignJob(job), false)
  assert.deepEqual(vm.jobAssignmentInfo(job, vm.detail), { label: '待分配', ownerName: '' })
  await vm.openJobAssign(job)
  assert.equal(vm.formMode, '')
  assert.equal(messages.at(-1).type, 'warning')
  assert(!vm.detailActions(vm.detail).some(action => action.key === 'jobs'))
  vm.detail = { ...vm.detail, status: 'pending', ownerUserId: 27, ownerName: '张三' }
  assert.equal(vm.canAssignJob(job), true)
  assert.equal(vm.jobAssignmentInfo({ ...job, ownerName: '张三' }, vm.detail).label, '跟随项目')
  await vm.openJobAssign(job)
  assert.equal(vm.formMode, 'jobAssign')
  assert.equal(vm.form.assignmentMode, 'individual')
  assert.equal(vm.form.jobRevision, 3)
  assert.equal(vm.canAssignJob({ ...job, status: 'closed' }), false)
  vm.detail.status = 'paused'
  assert.equal(vm.canAssignJob(job), false)
  vm.$destroy()
})

test('non-recruitment projects guide to service employees and retain handover access without JD or allocation', async () => {
  const { vm } = component(workspace)
  const row = { id: 8, status: 'active', managerUserId: 7, recruitmentRequired: false, serviceType: 'a_custom_type', jobCount: 0 }
  row.spaceTabs = ['overview','handover','people']
  const menu = projectRowActions(row, {operations: vm.tableOperations(row)})
  assert.equal(menu.primary.tab, 'people')
  assert(menu.more.some(a => a.tab === 'handover'))
  assert(!vm.moreActions(row).some(a => a.key === 'assign'))
  assert.equal(projectRowActions({ ...row, managerUserId: undefined }, {operations: vm.tableOperations(row)}).primary.key, 'edit')
  vm.$destroy()
})

test('restoring a job follows the existing assignment button and waits for confirmation', async () => {
  const { vm } = component(workspace)
  vm.detail = { id: 8, revision: 2, status: 'active', ownerUserId: 27, ownerName: '张三' }
  const job = { id: 12, revision: 3, status: 'recruiting', title: '店长', customAssignment: 1, ownerName: '王五' }
  assert.deepEqual(vm.jobAssignmentInfo(job, vm.detail), { label: '单独指定', ownerName: '王五' })
  let dialog, submitted
  vm.$antdconfirm = options => { dialog = options }
  vm.submit = async (...args) => { submitted = args; return true }
  vm.restoreJobAssignment({ ...job, customAssignment: 0 })
  assert.equal(dialog, undefined)
  vm.restoreJobAssignment(job)
  assert.equal(submitted, undefined)
  assert.match(dialog.content, /张三/)
  await dialog.onOk()
  assert.equal(submitted[0], 'assign_job')
  assert.equal(submitted[1].assignmentMode, 'project')
  assert.equal(submitted[1].operation, 'assign')
  assert.equal(submitted[1].jobRevision, 3)
  assert.equal(submitted[1].ownerUserId, undefined)
  vm.$destroy()
})


test('project service selector can load existing dictionaries when the project API omits dictionary fields',async()=>{
  const {serviceFeeRuleDefinition}=await import('../../src/views/eos/crm/contract/serviceFeeRules.js')
  const parsed=read('ProjectServiceSettings');assert.deepEqual(compiler.compile(parsed.template.content).errors,[])
  const source=parsed.script.content.replace(/^import .*$/gm,'').replace('export default','return')
  const calls=[]
  const options=new Function('serviceFeeRuleDefinition','getDicts',source)(serviceFeeRuleDefinition,async type=>{calls.push(type);return {data:type==='ServiceFeeRules'?[{dictValue:'Fee1',dictLabel:'自定义管理费名称'}]:[{dictValue:'h',dictLabel:'元/人/小时'}]}})
  const vm=new Vue({...options,propsData:{value:{serviceConfig:{}},options:{}}})
  vm.$message={error:()=>assert.fail('dictionary request should succeed')}
  await options.mounted.call(vm)
  assert.deepEqual(calls,['ServiceFeeRules','FeeJldw'])
  assert.equal(vm.rules[0].value,'Fee1');assert.equal(vm.rules[0].label,'自定义管理费名称');assert.equal(vm.feeUnits[0].value,'h')
  let emitted;vm.$on('input',v=>{emitted=v});vm.setRule('Fee1');assert.equal(emitted.serviceFeeRule,'Fee1')
  assert.equal(vm.value.serviceFeeRule,undefined);vm.$destroy()
})

test('department person drilldown selects all related projects and preserves common filters',async()=>{
 let sent;const {vm}=component(workspace,{deliveryRequest:async(path,query)=>{sent={...query};return {rows:[],total:0,canViewDepartment:true}}})
 vm.managementTab='people';vm.query.status='active';vm.query.customerId=8;vm.query.serviceType='a';vm.query.startMonth='2026-10';vm.overdue=true;vm.mine=true
 vm.selectManagementMember({userId:77,userName:'PM'});await Vue.nextTick();assert.equal(vm.managementTab,'projects');assert.equal(sent.userId,77);assert.equal(sent.status,'all');assert.equal(sent.customerId,8);assert.equal(sent.startMonth,'2026-10');assert.equal(sent.overdue,undefined);assert.equal(sent.mine,undefined);vm.$destroy()
})

test('merged project overview hides business profit and staff commission independently',()=>{
 const {vm}=component(workspace);assert(!vm.projectColumns.some(c=>c.key==='settlement'));assert(!vm.projectColumns.some(c=>c.key==='profit'))
 vm.canViewBusiness=true;assert(vm.projectColumns.some(c=>c.key==='settlement'));assert(!vm.projectColumns.some(c=>c.key==='profit'));vm.canViewProfit=true;assert(vm.projectColumns.some(c=>c.key==='profit'))
 assert(!vm.managementMetrics.some(c=>c.key==='estimatedCommission'));vm.canViewCommission=true;assert(vm.managementMetrics.some(c=>c.key==='estimatedCommission'));vm.$destroy()
})

test('failed workspace requests clear previously visible staff and financial results',async()=>{
 const {vm}=component(workspace,{deliveryRequest:async()=>{throw new Error('权限已变更')}});vm.rows=[{id:7}];vm.total=1;vm.canViewBusiness=true;vm.canViewProfit=true;vm.managementPeople=[{userId:1}];vm.businessSummary={grossMargin:999};await vm.load();assert.equal(vm.rows.length,0);assert.equal(vm.total,0);assert.equal(vm.canViewBusiness,false);assert.equal(vm.canViewProfit,false);assert.equal(vm.managementPeople.length,0);assert.deepEqual(vm.businessSummary,{});vm.$destroy()
})

test('staff statistics compile and expose only explicitly authorized amount columns',()=>{
 const parsed=read('ProjectDepartmentPeople');assert.deepEqual(compiler.compile(parsed.template.content).errors,[]);const options=new Function(parsed.script.content.replace('export default','return'))();const vm=new Vue({...options,propsData:{people:[]}});assert.equal(vm.columns.length,3);vm.canViewCommission=true;assert(vm.columns.some(c=>c.dataIndex==='estimatedCommission'));assert(!vm.columns.some(c=>c.dataIndex==='settlementAmount'));vm.$destroy()
})

test('project deletion requires a fresh preview and matching project code for permanent deletion', async () => {
  const dialog = read('ProjectDeletionDialog')
  assert.deepEqual(compiler.compile(dialog.template.content).errors, [])
  const executions = [], events = []
  const options = new Function('previewProjectDeletion', 'executeProjectDeletion',
    dialog.script.content.replace(/^import .*$/gm, '').replace('export default', 'return'))(
    async () => ({ data: { code: 'P-2', signature: 'preview', tables: [], hidden: false } }),
    async (id, body) => executions.push({ id, body })
  )
  const vm = new Vue({ ...options, propsData: { projectId: 2 } })
  vm.$message = { success() {} }
  vm.$on('done', () => events.push('done'))
  await vm.load()
  assert.equal(vm.mode, 'soft')
  vm.mode = 'physical'
  await vm.submit()
  assert.equal(executions.length, 0)
  vm.code = 'P-2'
  await vm.submit()
  assert.deepEqual(executions, [{ id: 2, body: { mode: 'physical', code: 'P-2', signature: 'preview' } }])
  assert.deepEqual(events, ['done'])
  vm.$destroy()
})
