import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import compiler from 'vue-template-compiler'
import { handoverDraft } from '../../src/views/eos/delivery/space/handoverFields.js'
import { statusInfo,projectStatuses,handoverStatuses } from '../../src/views/eos/delivery/shared.js'
import { handoverProjectCreateLocation } from '../../src/utils/projectPortfolio.js'

const parsed = compiler.parseComponent(fs.readFileSync(new URL('../../src/views/eos/delivery/handovers/index.vue', import.meta.url), 'utf8'))
const contracts = [20, 21].map(id => ({ id, customerName: `客户${id}`, defaults: { contractId: id, serviceType: 'full_risk_transfer', partyAName: `客户${id}`, positions: [] } }))
const serviceTypes = [{ value: 'full_risk_transfer', label: '全风险转移外包' }, { value: 'partial_risk_transfer', label: '半风险转移外包' }]
function makeVm({ allowed = true, request,writeRequest=async()=>({data:{id:99}}), query = { create: '1', contractId: '20', source: 'todo' } } = {}) {
  const writes=[],successes=[]
  const deps = { withModuleContexts: () => ({}), HandoverEditor: {}, HandoverView: {}, HandoverHandling: {}, handoverDraft,statusInfo,projectStatuses,handoverStatuses,handoverProjectCreateLocation,handoverRequest:async(...args)=>{writes.push(args);return writeRequest(...args)}, deliveryRequest: request || (async path => ({ data: path.endsWith('/options') ? { contracts, serviceTypes } : [{ id: 1, contractId: 20 }, { id: 2, contractId: 21 }] })) }
  const options = new Function(...Object.keys(deps), parsed.script.content.replace(/^import .*$/gm, '').replace('export default', 'return'))(...Object.values(deps))
  const warnings = [], replacements = [], checks = []
  const vm = {
    ...options.data(), ...options.methods, $route: { path: '/delivery/handovers', query, meta: { component: 'eos/delivery/handovers/index' } },
    $message: { warning: message => warnings.push(message), error: message => assert.fail(message),success:message=>successes.push(message) },
    checkModuleAction: async check => { checks.push(check); return allowed },
    $router: { replace: async location => { replacements.push(location); vm.$route.query = location.query } }
  }
  for (const [key, getter] of Object.entries(options.computed)) Object.defineProperty(vm, key, { get: () => getter.call(vm) })
  return { vm, warnings, replacements, checks,writes,successes }
}

test('handover destination compiles and waits for options before prefilling the reminder contract', async () => {
  assert.deepEqual(compiler.compile(parsed.template.content).errors, [])
  let finishOptions
  const ready = new Promise(resolve => { finishOptions = resolve })
  const { vm, replacements } = makeVm({ request: async path => path.endsWith('/options') ? ready : { data: [{ id: 1, contractId: 20 }, { id: 2, contractId: 21 }] } })
  const loading = vm.load()
  assert.equal(vm.visible, false)
  finishOptions({ data: { contracts, serviceTypes } })
  await loading
  assert.equal(vm.visible, true)
  assert.equal(vm.contractId, 20)
  assert.equal(vm.form.partyAName, '客户20')
  assert.equal(vm.form.serviceType, 'full_risk_transfer')
  assert.deepEqual(vm.options.serviceTypes, serviceTypes)
  assert.deepEqual(vm.filteredRows, [{ id: 1, contractId: 20 }])
  assert.deepEqual(replacements, [{ path: '/delivery/handovers', query: { contractId: '20', source: 'todo' } }])
  vm.visible = false
  await vm.readRoute()
  assert.equal(vm.visible, false, 'refreshing the filtered list must not reopen creation')
})

test('the overview shortcut opens the editor once and prefills only a single pending contract', async () => {
  for (const count of [0, 1, 2]) {
    const choices = contracts.map((c, i) => ({ ...c, pendingHandover: i >= contracts.length - count }))
    const { vm, warnings, writes } = makeVm({
      query: { create: '1' },
      request: async path => ({ data: path.endsWith('/options') ? { contracts: choices } : [] })
    })
    await vm.load()
    assert.equal(vm.visible, true)
    assert.equal(vm.contractId, count === 1 ? 21 : undefined)
    if (count === 1) {
      assert.equal(vm.form.partyAName, '客户21')
      assert.equal(vm.contractChoices[0].id, 21)
    }
    assert.equal(warnings.length, 0)
    assert.equal(writes.length, 0)
    vm.cancelEditor()
    await vm.readRoute()
    assert.equal(vm.visible, false)
  }
  const denied = makeVm({ allowed: false, query: { create: '1' } })
  await denied.vm.load()
  assert.equal(denied.vm.visible, false)
})

test('reusing the handover page switches the selected contract and clears prior editor data', async () => {
  const { vm } = makeVm()
  await vm.load()
  vm.editing = { id: 9 }
  vm.form.remark = '上一份草稿'
  vm.$route.query = { create: '1', contractId: '21' }
  await vm.readRoute()
  assert.equal(vm.contractId, 21)
  assert.equal(vm.editing, null)
  assert.equal(vm.form.remark, undefined)
  assert.equal(vm.form.partyAName, '客户21')
})

test('unavailable contracts and denied add permission do not open an unusable form', async () => {
  const missing = makeVm({ query: { create: '1', contractId: '999' } })
  await missing.vm.load()
  assert.equal(missing.vm.visible, false)
  assert.equal(missing.warnings.length, 1)
  assert.equal(missing.checks.length, 0)
  const denied = makeVm({ allowed: false })
  await denied.vm.load()
  assert.equal(denied.vm.visible, false)
  assert.equal(denied.checks[0].action, 'add')
})

test('viewing a completed handover reminder only filters records and can return to all contracts', async () => {
  const { vm, checks } = makeVm({ query: { contractId: '20', source: 'todo' } })
  await vm.load()
  assert.equal(vm.visible, false)
  assert.deepEqual(checks, [])
  assert.equal(vm.filteredRows.length, 1)
  await vm.clearContractFilter()
  assert.deepEqual(vm.$route.query, { source: 'todo' })
  assert.equal(vm.filteredRows.length, 2)
})

test('continuing a contract draft clears stale filters and opens the existing form without creating a new record',async()=>{
 const draft={id:8,contractId:20,status:'draft',title:'继续现有交接',data:{partyAName:'已有客户',requirements:'保留资料'}}
 const {vm,replacements,checks}=makeVm({query:{contractId:'20',handoverId:'8',editDraft:'1'},request:async path=>({data:path.endsWith('/options')?{contracts,serviceTypes}:[draft]})})
 vm.query={keyword:'旧筛选',status:'effective',projectStatus:'active',executionStatus:'done'};await vm.load()
 assert.equal(vm.visible,true);assert.equal(vm.editing.id,8);assert.equal(vm.title,draft.title);assert.equal(vm.form.requirements,'保留资料');assert.equal(vm.query.projectStatus,'all');assert.equal(vm.query.keyword,'');assert.equal(checks[0].action,'edit');assert.deepEqual(replacements[0].query,{contractId:'20'})
 vm.visible=false;await vm.readRoute();assert.equal(vm.visible,false)
})

test('submitted or missing drafts and revoked editing permission never open a new form',async()=>{
 for(const status of ['approved','approving','missing']){
  const {vm,warnings}=makeVm({query:{contractId:'20',handoverId:'8',editDraft:'1'},request:async path=>({data:path.endsWith('/options')?{contracts,serviceTypes}:status==='missing'?[]:[{id:8,contractId:20,status,data:{}}]})});await vm.load();assert.equal(vm.visible,false);assert.equal(vm.editing,null);assert.equal(warnings.length,1)
 }
 const {vm,checks}=makeVm({allowed:false,query:{contractId:'20',handoverId:'8',editDraft:'1'},request:async path=>({data:path.endsWith('/options')?{contracts,serviceTypes}:[{id:8,contractId:20,status:'draft',data:{}}]})});await vm.load();assert.equal(vm.visible,false);assert.equal(checks[0].action,'edit')
})

test('opening and cancelling a handover change never writes a version or changes the approved source',async()=>{
 const {vm,writes}=makeVm({query:{}});await vm.load()
 const row={id:7,contractId:20,title:'原交接',status:'approved',revision:3,data:{requirements:'原资料',positions:[{name:'原岗位'}]}};const before=JSON.parse(JSON.stringify(row))
 await vm.change(row);assert.equal(vm.visible,true);assert.equal(vm.editing,null);assert.deepEqual(vm.changeSource,{id:7,revision:3});assert.deepEqual(writes,[])
 vm.form.positions[0].name='未保存的调整';vm.form.requirements='未保存资料';vm.cancelEditor();assert.equal(vm.visible,false);assert.equal(vm.changeSource,null);assert.deepEqual(writes,[]);assert.deepEqual(row,before)
})

test('only saving a change sends one complete request and does not create a draft before validation',async()=>{
 let finish;const {vm,writes,successes,warnings}=makeVm({query:{},writeRequest:()=>new Promise(resolve=>{finish=resolve})});await vm.load()
 await vm.change({id:7,contractId:20,title:'原主题',status:'approved',revision:3,data:{requirements:'原资料'}});vm.title='';await vm.save();assert.equal(writes.length,0);assert.equal(warnings.length,1)
 vm.title=' 确认新主题 ';vm.form.requirements='确认修改';const first=vm.save();await vm.save();assert.equal(writes.length,1);assert.equal(vm.visible,true);vm.cancelEditor();assert.equal(vm.visible,true)
 assert.equal(writes[0][0],'/handovers/7/change');assert.equal(writes[0][1],'post');assert.equal(writes[0][2].revision,3);assert.equal(writes[0][2].title,'确认新主题');assert.equal(writes[0][2].data.requirements,'确认修改');assert.equal(writes[0][2].id,undefined)
 finish({data:{id:9}});await first;assert.equal(vm.visible,false);assert.equal(vm.changeSource,null);assert.deepEqual(successes,['变更草稿已保存'])
})

test('failed change saving retains the editor and source identity for correction',async()=>{
 const {vm,writes}=makeVm({query:{},writeRequest:async()=>{throw new Error('原版本已变化')}});const errors=[];vm.$message.error=message=>errors.push(message);await vm.load()
 await vm.change({id:7,contractId:20,title:'变更',status:'approved',revision:3,data:{requirements:'保留'}});await vm.save();assert.equal(writes.length,1);assert.equal(vm.visible,true);assert.equal(vm.form.requirements,'保留');assert.equal(vm.changeSource.id,7);assert.equal(vm.saving,false);assert.deepEqual(errors,['原版本已变化'])
})

test('approved unlinked handovers guide authorized users to create a project with the same contract and handover',async()=>{
 const {vm,checks}=makeVm({query:{}}),routes=[];vm.$store={getters:{addRouters:[{path:'/delivery/projects',component:'eos/delivery/projects/index'}]}};vm.$router={resolve:target=>({route:{path:target.path}}),push:async target=>routes.push(target)}
 await vm.createProject({id:7,contractId:20,status:'approved'});assert.equal(checks[0].module,'projects');assert.equal(checks[0].action,'add');assert.deepEqual(routes,[{path:'/delivery/projects',query:{create:'1',contractId:'20',handoverId:'7'}}])
 assert.equal(handoverProjectCreateLocation(vm.$store.getters.addRouters,{id:7,contractId:20,status:'draft'}),null)
 const denied=makeVm({allowed:false});denied.vm.$router.push=()=>assert.fail('permission denial must not navigate');await denied.vm.createProject({id:7,contractId:20,status:'approved'})
})

test('handover cooperation selector displays current dictionary labels while retaining stable codes', () => {
  const editor = compiler.parseComponent(fs.readFileSync(new URL('../../src/views/eos/delivery/space/modules/HandoverEditor.vue', import.meta.url), 'utf8'))
  assert.deepEqual(compiler.compile(editor.template.content).errors, [])
  const options = new Function(editor.script.content.replace(/^import .*$/gm, '').replace('export default', 'return'))()
  const form = { serviceType: 'full_risk_transfer', serviceTypeLabel: '历史名称' }
  const renamed = [{ value: 'full_risk_transfer', label: '已更名的风险服务' }]
  assert.deepEqual(options.computed.serviceTypeOptions.call({ form, project: {}, serviceTypes: renamed }), renamed)
  const retained = options.computed.serviceTypeOptions.call({ form, project: {}, serviceTypes: [] })
  assert.deepEqual(retained, [{ value: 'full_risk_transfer', label: '历史名称', disabled: true }])
  assert.equal(form.serviceType, 'full_risk_transfer')
})
