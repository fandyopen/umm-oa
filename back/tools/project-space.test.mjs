import test from 'node:test'
import assert from 'node:assert/strict'
import { projectSpaceTab, projectSpaceStep, projectPayrollMonth } from '../../src/utils/projectSpace.js'

test('project-space staffing retains independent permissions and individual JD assignments', async () => {
  const fs = await import('node:fs')
  const { createRequire } = await import('node:module')
  const require = createRequire(import.meta.url)
  const compiler = require('vue-template-compiler')
  const Vue = require('vue')
  const source = fs.readFileSync(new URL('../../src/views/eos/delivery/space/modules/ProjectJobs.vue', import.meta.url), 'utf8')
  const parsed = compiler.parseComponent(source)
  assert.deepEqual(compiler.compile(parsed.template.content).errors, [])
  const options = new Function('withModuleContexts', 'RecruitmentForm', 'DeliveryPeople', parsed.script.content.replace(/^import .*$/gm, '').replace('export default', 'return'))(() => ({}), {}, {})
  const project = { id: 41, revision: 3, status: 'active', ownerUserId: 7, readyForAssignment: true }
  const vm = new Vue({ ...options, propsData: { project, canManage: false }, methods: { ...options.methods, showModuleAction: () => true } })
  const calls = []
  vm.submitConfiguredAction = async (...args) => { calls.push(args); return { data: { status: 'completed' } } }
  vm.$antdconfirm = ({ onOk }) => onOk()
  assert.equal(vm.canAssign, true, 'staffing permission does not require JD maintenance permission')
  const job = { id: 61, revision: 2, ownerUserId: 7, status: 'recruiting', customAssignment: 1 }
  assert.equal(vm.canAssignJob(job), true)
  vm.openJobAssignment(job)
  vm.ownerId = 8
  await vm.assign()
  assert.equal(calls[0][0], 'assign_job')
  assert.deepEqual(calls[0][1], { projectId: 41, revision: 3, ownerUserId: 8, operation: 'assign', assignmentMode: 'individual', jobId: 61, jobRevision: 2 })
  await vm.restoreAssignment(job)
  assert.equal(calls[1][1].assignmentMode, 'project')
  assert.equal(project.ownerUserId, 7)
  vm.readOnly = true
  assert.equal(vm.canAssign, false)
  assert.equal(vm.canAssignJob(job), false)
  vm.$destroy()
})

test('project-space links retain useful legacy tabs and reject inaccessible tabs',()=>{
  assert.equal(projectSpaceTab('forms'),'handover')
  assert.equal(projectSpaceTab('workforce'),'people')
  assert.equal(projectSpaceTab('finance',false),'overview')
  assert.equal(projectSpaceTab('unknown'),'overview')
})
test('project-space guidance leads through manager, handover, review and personnel without billing dependencies',()=>{
  const info={writable:true,project:{managerUserId:null},handovers:[]}
  assert.equal(projectSpaceStep(info).action,'settings')
  info.project.managerUserId=7
  assert.equal(projectSpaceStep(info).tab,'handover')
  info.handovers=[{status:'submitted'}]
  assert.match(projectSpaceStep(info).title,/确认接收/)
  info.handovers[0].status='approving'
  assert.match(projectSpaceStep(info).title,/审批/)
  assert.equal(projectSpaceStep(info).action,'approval')
  info.handovers=[{status:'rejected'},{status:'confirmed'}]
  assert.match(projectSpaceStep(info).description,/不会覆盖当前执行版本/)
  info.handovers=[{status:'confirmed'}]
  assert.equal(projectSpaceStep(info).tab,'people')
  assert.match(projectSpaceStep(info).description,/账单由财务独立/)
  info.writable=false
  assert.equal(projectSpaceStep(info).button,undefined)
})

test('default payroll month stays within the signed project service period',()=>{
 const project={projectStartDate:'2026-12-01',projectEndDate:'2027-02-28'}
 assert.equal(projectPayrollMonth(project,'2026-11'),'2026-12')
 assert.equal(projectPayrollMonth(project,'2027-01'),'2027-01')
 assert.equal(projectPayrollMonth(project,'2027-03'),'2027-02')
})


test('handover dates retain old on-date meaning while new deadline and invoice text remain explicit', async () => {
  const { handoverSchedule, handoverDraft } = await import('../../src/views/eos/delivery/space/handoverFields.js')
  const old = { collectionDay: 15, positions: [{ name: '销售', count: 2 }], invoiceNote: '历史开票要求', serviceConfig: { invoiceType: 'special', taxMethod: 'difference' } }
  const draft = handoverDraft(old)
  assert.equal(handoverSchedule(draft, 'collection'), '每月 15 日')
  draft.collectionTiming = 'by'
  assert.equal(handoverSchedule(draft, 'collection'), '每月 15 日前')
  draft.collectionMonthOffset = 1
  assert.equal(handoverSchedule(draft, 'collection'), '次月 15 日前')
  assert.equal(draft.invoiceType, 'special')
  assert.equal(draft.invoiceNote, '历史开票要求')
  draft.positions[0].count = 8
  assert.equal(old.positions[0].count, 2)
  assert.equal(handoverSchedule({}, 'payroll'), '未约定')
})

test('handover editor publishes complete draft changes without mutating the frozen input', async () => {
  const fs = await import('node:fs')
  const { createRequire } = await import('node:module')
  const require = createRequire(import.meta.url)
  const compiler = require('vue-template-compiler')
  const Vue = require('vue')
  const fields = await import('../../src/views/eos/delivery/space/handoverFields.js')
  const source = fs.readFileSync(new URL('../../src/views/eos/delivery/space/modules/HandoverEditor.vue', import.meta.url), 'utf8')
  const parsed = compiler.parseComponent(source)
  const compiled = compiler.compile(parsed.template.content)
  assert.deepEqual(compiled.errors, [])
  const options = new Function(...Object.keys(fields), parsed.script.content.replace(/^import .*$/gm, '').replace('export default', 'return'))(...Object.values(fields))
  const original = { positions: [{ name: '客服', count: 2 }], agreements: '原始约定' }
  const vm = new Vue({ ...options, propsData: { value: original, project: {} } })
  const changed = []
  vm.$on('input', draft => changed.push(draft))
  vm.$set(vm.form, 'invoiceBankAccount', '00352600040011325')
  vm.form.agreements = '第一条约定\n第二条约定'
  vm.addPosition()
  vm.form.positions[1].count = 3
  await Vue.nextTick()
  assert.equal(changed.at(-1).invoiceBankAccount, '00352600040011325')
  assert.equal(changed.at(-1).agreements, '第一条约定\n第二条约定')
  assert.equal(vm.initialCount, 5)
  assert.equal(original.positions.length, 1)
  assert.equal(original.agreements, '原始约定')
  vm.$set(vm.form, 'invoiceAddress', '已有地址')
  vm.$set(vm.form, 'invoiceType', 'special')
  vm.$set(vm.form, 'taxMethod', 'general')
  vm.pasteInvoice({ clipboardData: { getData: () => '开票类型：差额普票 成都市聚优荟选食品有限公司 纳税人识别号：91510124MAK3RG2W18 银行账号：4402 0031 0910 0179 995 开户银行：中国工商银行 开户网点：工行成都郫都安靖支行 开户行行号：102651000315' }, target: { selectionStart: 0, selectionEnd: 0 } })
  await Vue.nextTick()
  assert.equal(changed.at(-1).invoiceType, 'ordinary')
  assert.equal(changed.at(-1).taxMethod, 'difference')
  assert.equal(changed.at(-1).invoiceTitle, '成都市聚优荟选食品有限公司')
  assert.equal(changed.at(-1).invoiceBankAccount, '4402003109100179995')
  assert.equal(changed.at(-1).invoiceAddress, '已有地址')
  assert.equal(vm.invoiceWarnings.length, 0)
  assert.match(vm.invoiceRecognition, /已填入/)
  assert.equal(original.invoiceBankAccount, undefined)

  for (const file of ['index.vue', 'modules/HandoverView.vue']) {
    const part = compiler.parseComponent(fs.readFileSync(new URL('../../src/views/eos/delivery/space/' + file, import.meta.url), 'utf8'))
    assert.deepEqual(compiler.compile(part.template.content).errors, [], file)
  }
  vm.$destroy()
})


async function navigationContext() {
  const fs = await import('node:fs')
  const { createRequire } = await import('node:module')
  const require = createRequire(import.meta.url)
  const Vue = require('vue'), VueRouter = require('vue-router')
  Vue.use(VueRouter)
  const source = fs.readFileSync(new URL('../../src/views/eos/delivery/space/index.vue', import.meta.url), 'utf8')
  const parsed = require('vue-template-compiler').parseComponent(source)
  const deps = { ProjectJobs:{},RecruitmentRoster:{},RecruitmentWorkspace:{},storage: {}, Timeline: { Item: {} }, Empty: {}, ACCESS_TOKEN: '', withModuleContexts: () => ({}), workforceRequest: async () => ({}), withdrawStartedProcess: async () => {}, cancelWorkflowOrder: async () => {}, ProjectWorkforce: {}, ProjectMonthlyPayroll: {}, HandoverView: {}, HandoverEditor: {}, HandoverParticipants: {}, HandoverApprovalDetail: {}, FinanceStatements: {}, ProjectSettingsDialog: {}, LegacyProjectForms: {}, projectSpaceTab, projectSpaceStep, isNavigationFailure: VueRouter.isNavigationFailure, NavigationFailureType: VueRouter.NavigationFailureType }
  const options = new Function(...Object.keys(deps), parsed.script.content.replace(/^import .*$/gm, '').replace(/import\.meta\.env/g, '({})').replace('export default', 'return'))(...Object.values(deps))
  const router = new VueRouter({ mode: 'abstract', routes: [{ path: '/delivery/projects/:id/space', component: {} }] })
  await router.push('/delivery/projects/19/space?tab=handover&keep=1#sheet')
  const ctx = { ...options.methods, $router: router, tab: 'handover', selectedId: null, editing: null, info: { writable: true, project: { managerUserId: 61 }, handovers: [{ id: 9, status: 'submitted' }] } }
  Object.defineProperty(ctx, '$route', { get: () => router.currentRoute })
  for (const [name, getter] of Object.entries(options.computed)) Object.defineProperty(ctx, name, { get: () => getter.call(ctx) })
  return { ctx, router }
}

test('the pending-handover shortcut and version link do not navigate again when already on that tab', async () => {
  const { ctx, router } = await navigationContext()
  let calls = 0
  const replace = router.replace.bind(router)
  router.replace = (...args) => { calls++; return replace(...args) }
  await ctx.runNextStep()
  await ctx.runNextStep()
  await ctx.openHandover(9)
  assert.equal(calls, 0)
  assert.equal(ctx.selectedId, 9)
  assert.equal(ctx.tab, 'handover')
  assert.equal(ctx.editing, null)
})

test('switching project-space tabs retains the other route filters and anchor', async () => {
  const { ctx, router } = await navigationContext()
  await ctx.changeTab('members')
  assert.equal(router.currentRoute.query.tab, 'members')
  assert.equal(router.currentRoute.query.keep, '1')
  assert.equal(router.currentRoute.hash, '#sheet')
})

test('a duplicate that races with navigation is ignored while genuine navigation errors remain visible', async () => {
  const { ctx, router } = await navigationContext()
  let duplicate
  try { await router.replace(router.currentRoute.fullPath) } catch (error) { duplicate = error }
  assert.equal(duplicate.name, 'NavigationDuplicated')
  ctx.$router = { resolve: () => ({ route: { fullPath: '/pending-route' } }), replace: async () => { throw duplicate } }
  await ctx.changeTab('handover')
  const failure = new Error('route loading failed')
  ctx.$router.replace = async () => { throw failure }
  await assert.rejects(() => ctx.changeTab('members'), failure)
})


test('view handover approval opens the actual task drawer and preserves readonly versus approver access', async () => {
  const { ctx } = await navigationContext()
  let requested, drawer
  ctx.info.handovers[0].status = 'approving'
  ctx.approvalOpening = false
  ctx.api = async path => { requested = path; return { data: { taskId: 'task-1', canApprove: true, data: { projectHandover: true }, approvalEditableFields: ['handlerUserId'] } } }
  ctx.$createAntdDrawer = value => { drawer = value }
  await ctx.runNextStep()
  assert.equal(requested, '/handover/9/approval')
  assert.equal(drawer.content.props.isOnlyShowProcess, false)
  assert.equal(drawer.content.props.todoItem.approvalEditableFields[0], 'handlerUserId')
  assert.equal(ctx.approvalOpening, false)
  ctx.api = async () => ({ data: { canApprove: false, data: {} } })
  await ctx.openApproval({ id: 9 })
  assert.equal(drawer.content.props.isOnlyShowProcess, true)
})


test('handover flow design offers the handler field from module buttons and the workflow catalog', async () => {
  const fs = await import('node:fs')
  const { createRequire } = await import('node:module')
  const compiler = createRequire(import.meta.url)('vue-template-compiler')
  const parsed = compiler.parseComponent(fs.readFileSync(new URL('../../src/views/lowCode/processDesign/index.vue', import.meta.url), 'utf8'))
  const deps = { Process: {}, GET_MOCK_CONF: {}, setProcess: () => {}, detailProcess: () => {}, getWorkflowCatalog: () => {}, saveWorkflowCatalog: () => {}, getModuleActions: () => {} }
  const options = new Function(...Object.keys(deps), parsed.script.content.replace(/^import .*$/gm, '').replace('export default', 'return'))(...Object.values(deps))
  const fields = options.computed.editableFieldOptions
  assert.deepEqual(fields.call({ catalogMode: false, actionCode: 'handover_submit', selectedAction: { handlerKey: 'delivery.space.handover' } }), [{ label: '办事负责人', value: 'handlerUserId' }])
  assert.deepEqual(fields.call({ catalogMode: true, $route: { query: { actionCode: 'handover_submit' } } }), [{ label: '办事负责人', value: 'handlerUserId' }])
  assert.deepEqual(fields.call({ catalogMode: false, actionCode: 'edit', selectedAction: {} }), [])
})

test('recruitment projects use project jobs, assignment and pipeline steps after handover',()=>{
 const info={writable:true,project:{managerUserId:7,recruitmentRequired:true},handovers:[{status:'confirmed'}]}
 assert.equal(projectSpaceStep(info).tab,'jobs')
 Object.assign(info.project,{jobCount:1,readyForAssignment:true,ownerUserId:9})
 assert.equal(projectSpaceStep(info).tab,'progress')
 info.personalView=true;info.project.canAccept=true
 assert.equal(projectSpaceStep(info).tab,'jobs')
 assert.equal(projectSpaceTab('jobs',true,false),'overview')
 assert.equal(projectSpaceTab('pipeline',true,true),'progress')
})
