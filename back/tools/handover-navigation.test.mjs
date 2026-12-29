import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import compiler from 'vue-template-compiler'
import Vue from 'vue'
import * as fields from '../../src/views/eos/delivery/space/handoverFields.js'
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

test('cascade deletion is only in More when explicitly allowed for this handover', () => {
  const { vm } = makeVm()
  vm.showModuleAction = () => false
  const row = { id: 8, status: 'approved', projectId: 10 }
  assert.equal(vm.rowActions(row).more.some(a => a.key === 'deleteHandoverTree'), false)
  const actions = vm.rowActions({ ...row, canDeleteHandoverTree: true })
  assert.equal(actions.primary.key, 'project')
  const remove = actions.more.find(a => a.key === 'deleteHandoverTree')
  assert.equal(remove.danger, true)
  remove.run()
  assert.equal(vm.deletingHandover, 8)
})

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
  const options = new Function(...Object.keys(fields), editor.script.content.replace(/^import .*$/gm, '').replace('export default', 'return'))(...Object.values(fields))
  const form = { serviceType: 'full_risk_transfer', serviceTypeLabel: '历史名称' }
  const renamed = [{ value: 'full_risk_transfer', label: '已更名的风险服务' }]
  assert.deepEqual(options.computed.serviceTypeOptions.call({ form, project: {}, serviceTypes: renamed }), renamed)
  const retained = options.computed.serviceTypeOptions.call({ form, project: {}, serviceTypes: [] })
  assert.deepEqual(retained, [{ value: 'full_risk_transfer', label: '历史名称', disabled: true }])
  assert.equal(form.serviceType, 'full_risk_transfer')
})

test('the editable contract classification follows the chosen contract and preserves a saved override without a reset control', async () => {
  const options = [
    { ...contracts[0], serviceType: 'partial_risk_transfer', defaults: { ...contracts[0].defaults, serviceTypeLabel: '旧名称' } },
    { ...contracts[1], serviceType: 'partial_risk_transfer', defaults: { partyAName: '客户21' } }
  ]
  const { vm, writes } = makeVm({ request: async path => ({ data: path.endsWith('/options') ? { contracts: options, serviceTypes } : [] }) })
  await vm.load()
  assert.equal(vm.form.serviceType, 'full_risk_transfer')
  const editor = compiler.parseComponent(fs.readFileSync(new URL('../../src/views/eos/delivery/space/modules/HandoverEditor.vue', import.meta.url), 'utf8'))
  const component = new Function(...Object.keys(fields), editor.script.content.replace(/^import .*$/gm, '').replace('export default', 'return'))(...Object.values(fields))
  const child = new Vue({ ...component, propsData: { value: vm.form, project: vm.contract, serviceTypes } })
  child.$on('input', value => { vm.form = value })
  assert.doesNotMatch(editor.template.content, /恢复合同值|合同分类为/)
  assert.equal(child.serviceTypeOptions.find(t => t.value === child.form.serviceType).label, '全风险转移外包')
  child.selectServiceType('partial_risk_transfer')
  await Vue.nextTick()
  assert.equal(vm.form.serviceTypeLabel, '半风险转移外包')
  assert.equal(options[0].defaults.serviceType, 'full_risk_transfer')
  child.$destroy()
  await vm.save()
  const saved = writes[0][2].data
  assert.equal(saved.serviceType, 'partial_risk_transfer')
  const row = { id: 8, contractId: 20, title: '合作交接', status: 'approved', revision: 3, data: saved }
  vm.edit(row)
  assert.equal(vm.form.serviceType, 'partial_risk_transfer')
  await vm.change(row)
  assert.equal(vm.form.serviceType, 'partial_risk_transfer')
  await vm.create()
  vm.selectContract(20)
  assert.equal(vm.form.serviceType, 'full_risk_transfer')
  vm.selectContract(21)
  assert.equal(vm.form.serviceType, 'partial_risk_transfer')
  vm.edit({ ...row, data: {} })
  assert.equal(vm.form.serviceType, 'full_risk_transfer')
})

test('contracts without a classification need a manual choice before saving a handover', async () => {
  const contract = { ...contracts[0], defaults: { serviceType: '' } }
  const { vm, writes, warnings } = makeVm({ request: async path => ({ data: path.endsWith('/options') ? { contracts: [contract], serviceTypes } : [] }) })
  await vm.load()
  assert.equal(vm.form.serviceType, undefined)
  await vm.save()
  assert.deepEqual(warnings, ['请选择合作类型'])
  assert.equal(writes.length, 0)
  vm.form.serviceType = 'partial_risk_transfer'
  await vm.save()
  assert.equal(writes[0][2].data.serviceType, 'partial_risk_transfer')
  assert.equal(contract.defaults.serviceType, '')
})

function handoverActions(row, grants = ['handovers.edit', 'handovers.submit', 'projects.add']) {
  const { vm } = makeVm({ query: {} })
  const calls = []
  vm.$store = { getters: { userInfo: { userId: 17 } } }
  vm.showModuleAction = (module, action) => grants.includes(module + '.' + action)
  for (const name of ['view', 'edit', 'submit', 'change', 'createProject', 'openProject', 'cancelHandover', 'removeHandover']) {
    vm[name] = (...args) => calls.push([name, ...args])
  }
  vm.rows = [row]
  const { primary, more } = vm.tableRows[0].actions
  assert.ok(!primary?.danger)
  const all = [primary, ...more].filter(Boolean)
  assert.equal(new Set(all.map(item => item.key)).size, all.length)
  assert.ok(all.every(item => item.key !== 'details'))
  assert.equal(row.actions, undefined)
  assert.deepEqual(calls, [])
  return { vm, primary, more, calls }
}

test('one draft action is prominent and secondary actions retain the original record and confirmations', () => {
  const row = { id: 8, revision: 3, status: 'draft', canCancel: true, canDelete: true }
  const { vm, primary, more, calls } = handoverActions(row)
  assert.equal(primary.label, '提交审批')
  assert.deepEqual(more.map(a => a.label), ['修改', '取消交接单', '删除'])
  assert.deepEqual(more.filter(a => a.danger).map(a => a.key), ['cancel', 'delete'])
  primary.run()
  more.forEach(a => a.run())
  assert.equal(vm.viewing, null)
  assert.deepEqual(calls, [['submit', row], ['edit', row], ['cancelHandover', row], ['removeHandover', row]])
})

test('the title always opens the row snapshot, independently of an active or completed workflow', () => {
  const column = parsed.template.content.match(/<a-table-column title="交接主题"[\s\S]*?<\/a-table-column>/)[0]
  for (const status of ['draft', 'approving', 'handling', 'approved']) {
    const row = { id: 5, title: '交接主题', status, workflowRequestId: 41, data: { requirements: '本版本' } }
    const { vm, calls } = handoverActions(row)
    const component = new Vue({ ...compiler.compileToFunctions(column), methods: { showHandover: vm.showHandover.bind(vm) } })
    const link = component._render().data.scopedSlots.default(null, row).find(node => node.tag === 'a')
    assert.equal(link.children[0].text, row.title)
    link.data.on.click({ preventDefault() {} })
    assert.equal(vm.viewing, row)
    assert.deepEqual(calls, [])
    component.$destroy()
  }
})

test('the overview link filters the selected handover and can return to all records', async () => {
  const { vm } = makeVm({ query: { contractId: '20', focusHandoverId: '8' } })
  vm.rows = [{ id: 7, contractId: 20 }, { id: 8, contractId: 20 }, { id: 9, contractId: 21 }]
  assert.deepEqual(vm.filteredRows.map(r => r.id), [8])
  await vm.clearContractFilter()
  assert.equal(vm.filteredRows.length, 3)
})

test('the rendered action column exposes one primary button and a click-only menu with no duplicate action', () => {
  const column = parsed.template.content.match(/<a-table-column title="操作"[\s\S]*?<\/a-table-column>/)[0]
  const component = new Vue(compiler.compileToFunctions(column))
  const slot = component._render().data.scopedSlots.default
  const render = actions => slot(null, { actions })[0].children.filter(node => node.tag)
  const row = { id: 9, status: 'draft', canCancel: true, canDelete: true }
  const actions = handoverActions(row)
  const children = render(actions)
  assert.deepEqual(children.map(node => node.tag), ['a-button', 'a-dropdown'])
  const [button, dropdown] = children
  assert.equal(button.children[0].text.trim(), '提交审批')
  assert.deepEqual(dropdown.data.attrs.trigger, ['click'])
  const menu = dropdown.children.find(node => node.data?.slot === 'overlay')
  assert.deepEqual(menu.children.map(node => node.key), ['edit', 'cancel', 'delete'])
  button.data.on.click()
  menu.children.find(node => node.key === 'edit').data.on.click()
  assert.deepEqual(actions.calls, [['submit', row], ['edit', row]])
  assert.deepEqual(render(handoverActions({ status: 'draft' }, [])).map(node => node.tag), ['span'])
  component.$destroy()
})

test('returned handovers prioritize corrections and action permissions control fallback and empty menus', () => {
  const rejected = { status: 'rejected', workflowRequestId: 10, reviewRequestId: 10 }
  assert.equal(handoverActions(rejected).primary.key, 'edit')
  assert.equal(handoverActions(rejected, ['handovers.submit']).primary.key, 'submit')
  assert.equal(handoverActions({ status: 'withdrawn' }).primary.label, '重新提交')
  assert.equal(handoverActions({ status: 'submitted' }).primary.key, 'submit')
  assert.equal(handoverActions({ status: 'draft' }, ['handovers.edit']).primary.key, 'edit')
  const readOnly = handoverActions({ status: 'draft' }, [])
  assert.equal(readOnly.primary, undefined)
  assert.deepEqual(readOnly.more, [])
  const cancelled = handoverActions({ status: 'cancelled', canDelete: true })
  assert.equal(cancelled.primary, undefined)
  assert.deepEqual(cancelled.more.map(item => item.key), ['delete'])
})

test('workflow actions distinguish current approvers, handlers and observers and preserve the previous review record', () => {
  const row = { id: 2, status: 'approving', workflowRequestId: 3, reviewRequestId: 3 }
  const assigned = (userId, nodeType) => [{ nodeType, people: [{ userId }] }]
  assert.equal(handoverActions({ ...row, pendingWorkflows: assigned('17', 'approval') }).primary.label, '去审批')
  assert.equal(handoverActions({ ...row, pendingWorkflows: assigned(18, 'approval') }).primary.label, '查看进度')
  assert.equal(handoverActions(row).primary.readOnly, true)
  const handling = { ...row, status: 'backoffice', workflowRequestId: 4, assignmentRequestId: 4, pendingWorkflows: assigned(17, 'handling') }
  const { primary, more, calls } = handoverActions(handling)
  assert.equal(primary.label, '去办理')
  primary.run()
  more.find(a => a.key === 'review').run()
  assert.deepEqual(calls, [['view', handling], ['view', handling, 'review']])
})

test('effective handovers guide project creation or open the linked project without promoting a change', () => {
  const row = { id: 7, contractId: 3, status: 'approved' }
  const create = handoverActions(row)
  assert.equal(create.primary.label, '去创建项目')
  assert.deepEqual(create.more.map(a => a.key), ['change'])
  create.primary.run()
  assert.deepEqual(create.calls, [['createProject', row]])
  assert.equal(handoverActions(row, ['handovers.edit']).primary, undefined)
  const linked = handoverActions({ ...row, projectId: 26, status: 'confirmed' })
  assert.equal(linked.primary.label, '进入项目')
  linked.primary.run()
  assert.deepEqual(linked.calls, [['openProject', { id: 26 }]])
})
