import assert from 'node:assert/strict'
import fs from 'node:fs'
import { createRequire } from 'node:module'
import test from 'node:test'
import compiler from 'vue-template-compiler'
import { financeRecordTypes, financeStatuses, financeStatusColors, financeMoney, financeFiles, financeHistoryEntry, financeTime } from '../../src/views/eos/crm/finance/history.js'
import { normalizeStatementPayroll, statementSourceCostHint } from '../../src/views/eos/crm/finance/statementPayroll.js'
import { serviceFeeRuleDefinition } from '../../src/views/eos/crm/contract/serviceFeeRules.js'
import { serviceFormSnapshot } from '../../src/views/eos/delivery/serviceFormPresentation.js'
import { statementAccountingDisplay } from '../../src/views/eos/crm/finance/statementAccounting.js'

const { invoiceDraftHandoff, previousServiceMonth } = await import('../../src/views/eos/crm/finance/statement.js')
const { calculateSettlement, customerLineAmount, settlementTemplateSchemas, settlementSchema, newSettlementLine, normalizeSettlementLine, readSettlementRows } = await import('../../src/views/eos/crm/finance/settlementTemplates.js')
const Vue = createRequire(import.meta.url)('vue')
const read = file => fs.readFileSync(new URL('../../' + file, import.meta.url), 'utf8')
const { followupDisplayFields, formatApprovalValue } = await import('data:text/javascript;base64,' + Buffer.from(read('src/utils/workflowApproval.js')).toString('base64'))
const base = 'src/views/eos/crm/finance/'

test('customer settlement exports contain quotation lines without personal tax, bank accounts or internal profit',async()=>{
  const sheets={}
  const details={employeeCostVersion:2,serviceFeeRule:'Fee1',serviceConfig:{serviceFeeRule:'Fee1',managementFeeUnit:'h',pricingMode:'bundled',payrollService:true},lines:[{lineId:'A',name:'跟车员',quantity:1583,unitPrice:35}],payrollRows:[{name:'员工甲',phone:'13800000001',billingLineId:'A',grossPay:6000,incomeTax:100,bankAccount:'private-bank'}]}
  const {vm}=component(base+'statements.vue',{}, {getMonthlyStatement:async()=>({data:{id:1,settlementTemplate:'unit_price_quantity',settlementDetailsJson:JSON.stringify(details),customerName:'客户甲',projectName:'跟车服务',serviceMonth:'2026-11',amount:55405,grossMargin:12345,directCostAmount:6000,commissionableAmount:12345}}),XLSX:{utils:{book_new:()=>({}),aoa_to_sheet:r=>r,json_to_sheet:r=>r,book_append_sheet:(book,sheet,name)=>{sheets[name]=sheet}},write:()=>[]}})
  vm.checkModuleAction=async()=>true;await vm.exportStatement({id:1})
  const output=JSON.stringify(sheets)
  assert(output.includes('跟车员'));assert(output.includes('35'))
  for(const secret of ['private-bank','13800000001','员工甲','个税','内部成本','毛利','提成基数','12345'])assert(!output.includes(secret),secret)
  vm.$destroy()
})

function component(file, props = {}, overrides = {}) {
  const parsed = compiler.parseComponent(read(file))
  const requests = [], messages = []
  const dependencies = {
    statementAccountingDisplay,
    StatementAccountingDialog:{},StatementPayrollTable:{},normalizeStatementPayroll,statementSourceCostHint,DocumentVoidDialog:{},withdrawDocument:async()=>{},
    crmModules: { commission: { component: 'eos/crm/finance/commission', label: '提成核算' } },
    withModuleContexts: () => ({}), storage: { get: () => '' }, ACCESS_TOKEN: 'token',
    today: () => '2026-11-04', window: { crypto: { randomUUID: () => 'finance-test-token' } },
    deliveryRequest: async () => ({ data: [] }),
    handleProcessHistory: () => {},
    listFinanceRecords: async () => ({ data: { rows: [], total: 0 } }),
    listFinanceLedger: async () => ({ data: { rows: [], total: 0 } }),
    createReceivable: async () => {}, updateReceivable: async () => {}, financeReceivableAction: async () => {},
    createMonthlySettlement: async (...args) => { requests.push(args) }, reconcileMonthlySettlement: async (...args) => { requests.push(args) },
    listFinanceOptions: async () => ({ data: { sources: [], customers: [], jobs: [], owners: [] } }),
    listFinanceReceipts: async () => ({ data: [] }), listCollections: async () => ({ data: [] }),
    getFinanceRecord: async () => ({ data: {} }), executeWorkflowAction: async () => ({ data: {} }),
    createFinanceRecord: async (...args) => { requests.push(args) },
    updateFinanceRecord: async (...args) => { requests.push(args) },
    financeRecordAction: async (...args) => { requests.push(args) },
    createCollection: async data => { requests.push(data) },
    SDescriptions: {}, HrApprovalDetail: {}, ContractDetail: {}, ProjectServiceFollowupForm: {}, ProjectServiceFormDetails: {}, HandoverWorkflowFields: {}, serviceFormSnapshot, normalizeContractId: value => Number(value) || null,
    followupDisplayFields, formatApprovalValue,
    getFinanceReport: async () => ({ data: {} }), exportFinanceRows: async () => ({ data: [] }),
    XLSX: { utils: { book_new: () => ({}), json_to_sheet: rows => rows, book_append_sheet: () => {} }, write: () => [] },
    saveAs: () => {},
    FinanceRecordHistory: {}, FinanceHistoryTimeline: {}, Timeline: { Item: {} },
    financeRecordTypes, financeStatuses, financeStatusColors, financeMoney, financeFiles, financeHistoryEntry, financeTime,
    invoiceDraftHandoff, previousServiceMonth,
    calculateSettlement, customerLineAmount,settlementTemplateSchemas, settlementSchema, newSettlementLine, normalizeSettlementLine, readSettlementRows, serviceFeeRuleDefinition, downloadFixedTemplate: async()=>{}, downloadSettlementTemplate: ()=>{},
    listMonthlyStatements: async () => ({ data: { rows: [], total: 0 } }),
    getMonthlyStatement: async () => ({ data: {} }), updateMonthlyStatement: async (...args) => { requests.push(args) }, voidMonthlyStatement: async (...args) => { requests.push(args) },
    ...overrides
  }
  const source = parsed.script.content.replace(/^import .*$/gm, '').replaceAll('import.meta.env.VITE_APP_BASE_API', "'/api-qs'").replace('export default', 'return')
  const options = new Function(...Object.keys(dependencies), source)(...Object.values(dependencies))
  if (parsed.template) {
    const template = compiler.compile(parsed.template.content)
    assert.deepEqual(template.errors, [])
    options.render = new Function(template.render)
    options.staticRenderFns = template.staticRenderFns.map(fn => new Function(fn))
  }
  const vm = new Vue({ ...options, propsData: props })
  vm.$message = Object.fromEntries(['success', 'error', 'warning', 'info'].map(type => [type, text => messages.push({ type, text })]))
  vm.showModuleAction = () => true
  vm.moduleActionBinding = () => ({})
  vm.$store = { getters: { userInfo: { userId: 1 } } }
  return { vm, requests, messages }
}

const record = overrides => component(base + 'modules/FinanceRecords.vue', { recordType: 'invoice' }, overrides)
const proof = () => ({ name: 'receipt.pdf', status: 'done', fileName: '/profile/receipt.pdf' })
const textOf = node => node ? (node.text || '') + (node.children || []).map(textOf).join('') : ''

test('historical statements display the fixed project and contract without offering them to new bills',()=>{
  const {vm}=component(base+'statements.vue');vm.contracts=[{id:1}];vm.projects=[{id:10,contractId:1}]
  vm.form={id:7,projectId:8,projectName:'结案项目',contractId:2,contractName:'原合同',settlementDetails:{id:999,name:'不能替代项目身份',serviceConfig:{payrollService:true}}}
  assert.equal(vm.formContracts.find(c=>c.id===2).name,'原合同');assert.equal(vm.selectedServiceProject.name,'结案项目');assert.equal(vm.selectedServiceProject.id,8)
  assert.equal(vm.serviceConfig.payrollService,true);assert.deepEqual(vm.projectsForContract.map(p=>p.id),[8]);assert.deepEqual(vm.projects.map(p=>p.id),[10])
  vm.form={projectId:8,contractId:2,settlementDetails:{}};assert.deepEqual(vm.projectsForContract,[]);assert.deepEqual(vm.formContracts.map(c=>c.id),[1]);vm.$destroy()
})

test('reconciliation loads customer totals, aging and report basis on first entry', async () => {
  const calls = []
  const report = {
    rows: [{ customerId: 7, customerName: '测试客户', receivableAmount: 1999 }],
    aging: [{ bucket: '未到期', amount: 1999 }],
    basis: '按合同应收及已确认回款统计',
    summary: { receivableAmount: 1999 }
  }
  const source = component(base + 'modules/FinanceReconcile.vue', {}, {
    getFinanceReport: async query => { calls.push({ ...query }); return { data: report } }
  }).vm
  const page = component(base + 'reconcile.vue', {}, { FinanceReconcile: source.$options }).vm
  const summaries = []
  page.$on('summary', summary => summaries.push(summary))
  page.$mount()
  await Vue.nextTick()
  assert.deepEqual(calls, [{ startDate: undefined, endDate: undefined }])
  assert.deepEqual(page.rows, report.rows)
  assert.deepEqual(page.aging, report.aging)
  assert.equal(page.basis, report.basis)
  assert.equal(page.loading, false)
  assert.deepEqual(summaries, [report.summary])
  page.$destroy()
  source.$destroy()
})

test('ledger permits overdue and partial receipts, excluding draft, paid and closed sources', async () => {
  const { vm } = component(base + 'modules/FinanceLedger.vue')
  const row = { sourceKey: 'contract:4:fee-main', status: 'confirmed', paymentStatus: 'overdue', contractStatus: 'active', outstandingAmount: 1999, receiptAvailable: 1999 }
  assert.equal(vm.canRegisterReceipt(row), true)
  assert.equal(vm.canRegisterReceipt({ ...row, manual: true, sourceKey: 'manual:4', outstandingAmount: 200 }), true)
  for (const change of [{ status: 'draft' }, { outstandingAmount: 0 }, { contractStatus: 'completed' }, { contractDeleted: 1 }]) assert.equal(vm.canRegisterReceipt({ ...row, ...change }), false)
  const routes = []
  vm.$router = { push: route => routes.push(route) }
  vm.checkModuleAction = async () => false
  await vm.openReceipt(row)
  assert.equal(routes.length, 0)
  vm.checkModuleAction = async () => true
  await vm.openReceipt(row)
  assert.deepEqual(routes, [{ path: '/finance/receipt', query: { create: '1', sourceKey: row.sourceKey } }])
  vm.$destroy()
})

test('receipt shortcut refreshes the source, prefills available cash and keeps partial amounts editable', async () => {
  const source = { sourceKey: 'contract:4:fee-main', status: 'confirmed', paymentStatus: 'overdue', customerId: 7, contractId: 4, termKey: 'fee-main', outstandingAmount: 1999, receiptAvailable: 1700 }
  const { vm, requests } = component(base + 'modules/FinanceRecords.vue', { recordType: 'receipt' }, {
    listFinanceOptions: async () => ({ data: { sources: [source, { ...source, sourceKey: 'manual:8', contractId: undefined, termKey: undefined, receivableId: 8, receiptAvailable: 900 }] } })
  })
  vm.$route = { path: '/finance/receipt', query: { create: '1', sourceKey: source.sourceKey, keyword: '保留筛选' } }
  vm.$router = { replace: route => { vm.$route = route } }
  await vm.openReceiptFromRoute()
  assert.equal(vm.visible, true)
  assert.equal(vm.form.amount, 1700)
  assert.equal(vm.form.customerId, 7)
  assert.equal(vm.form.contractId, 4)
  assert.equal(vm.form.termKey, 'fee-main')
  assert.equal(vm.form.businessDate, '2026-11-04')
  assert.deepEqual(vm.$route.query, { keyword: '保留筛选' })
  vm.form.amount = 500
  assert.equal(vm.form.amount, 500)
  assert.equal(vm.available, 1700)
  vm.form.sourceKey = 'manual:8'
  vm.sourceChanged('manual:8')
  assert.equal(vm.available, 900)
  assert.equal(vm.form.amount, 500)
  assert.equal(vm.form.receivableId, 8)
  assert.equal(vm.form.contractId, undefined)
  assert.equal(vm.form.termKey, undefined)
  assert.equal(requests.length, 0)
  vm.$destroy()
})

test('receipt shortcut refuses missing, settled or fully reserved sources without opening or saving', async () => {
  for (const source of [null, { status: 'confirmed', receiptAvailable: 0 }, { status: 'draft', receiptAvailable: 100 }, { status: 'confirmed', receiptAvailable: 100, contractStatus: 'completed' }]) {
    const { vm, requests, messages } = component(base + 'modules/FinanceRecords.vue', { recordType: 'receipt' }, {
      listFinanceOptions: async () => ({ data: { sources: source ? [{ ...source, sourceKey: 'manual:8' }] : [] } })
    })
    assert.equal(await vm.openForm(null, 'receipt', 'manual:8'), false)
    assert.equal(vm.visible, false)
    assert.equal(requests.length, 0)
    assert.equal(messages[0].type, 'warning')
    vm.$destroy()
  }
})

test('blocked receipt never submits or automatically voids its draft', async () => {
  const { vm, requests, messages } = record()
  let submissions = 0
  vm.submitConfiguredAction = async () => { submissions++ }
  await vm.submitWorkflow({ id: 3, recordType: 'receipt', status: 'draft', revision: 3, submissionBlockedReason: '该节点已收齐，当前草稿无法提交' })
  assert.equal(submissions, 0)
  assert.equal(requests.length, 0)
  assert.match(messages[0].text, /已收齐/)
  vm.$destroy()
})

test('receipt refreshes balance before submission and stops when another receipt consumed it', async () => {
  const latest = { id: 3, recordType: 'receipt', status: 'draft', revision: 3, submissionBlockedReason: '待审申请已占用余额' }
  const { vm, messages } = record({
    getFinanceRecord: async () => ({ data: latest }),
    listFinanceRecords: async () => ({ data: { rows: [latest], total: 1 } })
  })
  let submissions = 0
  vm.submitConfiguredAction = async () => { submissions++ }
  await vm.submitWorkflow({ id: 3, recordType: 'receipt', status: 'draft', revision: 3 })
  assert.equal(submissions, 0)
  assert.equal(vm.rows[0].submissionBlockedReason, latest.submissionBlockedReason)
  assert.match(messages[0].text, /待审申请/)
  vm.$destroy()
})

test('receipt submits after balance is released while stale revisions require another review', async () => {
  for (const revision of [3, 4]) {
    const { vm, messages } = record({ getFinanceRecord: async () => ({ data: { id: 3, status: 'draft', revision, submissionBlockedReason: '' } }) })
    const submissions = []
    vm.submitConfiguredAction = async (...args) => { submissions.push(args); return { data: { status: 'confirmed' } } }
    await vm.submitWorkflow({ id: 3, recordType: 'receipt', status: 'draft', revision: 3 })
    assert.equal(submissions.length, revision === 3 ? 1 : 0)
    if (revision === 3) assert.deepEqual(submissions[0].slice(0, 2), ['receipt_confirm', { recordId: 3, revision: 3 }])
    else assert.match(messages[0].text, /记录已变更/)
    vm.$destroy()
  }
})

test('paid receipt source shows its balance without replacing the existing draft amount with zero', async () => {
  const { vm } = component(base + 'modules/FinanceRecords.vue', { recordType: 'receipt' }, {
    listFinanceOptions: async () => ({ data: { sources: [{ sourceKey: 'contract:1:fee-main', contractId: 1, termKey: 'fee-main', outstandingAmount: 0, receiptAvailable: 0 }] } })
  })
  await vm.openForm({ id: 3, contractId: 1, termKey: 'fee-main', amount: 5, status: 'draft' })
  assert.equal(vm.available, 0)
  assert.equal(vm.form.amount, 5)
  vm.sourceChanged('contract:1:fee-main')
  assert.equal(vm.form.amount, 5)
  assert.match(textOf(vm._render()), /未收余额/)
  vm.$destroy()
})

test('financial history shows business fields without exposing internal snapshots or stale status', () => {
  const { vm } = component(base + 'modules/FinanceHistoryTimeline.vue', { history: [{
    id: 2, action: '财务确认', createBy: '13610316814', createTime: '2026-11-05T08:40:53.734Z',
    content: JSON.stringify({ amount: 12222, businessDate: '2026-11-05', channel: '银行转账', referenceNo: 'PAY-1',
      remark: '收到款项\n凭证已核对', attachment: JSON.stringify([proof()]), status: 'draft', revision: 1, createToken: 'internal-token', customerId: 2 })
  }] })
  const entry = vm.entries[0]
  assert.equal(entry.action, '财务确认')
  assert.equal(entry.time, '2026-11-05 16:40:53')
  assert.deepEqual(entry.items.find(item => item.key === 'amount'), { key: 'amount', label: '金额', value: '￥12,222.00' })
  assert.equal(entry.items.find(item => item.key === 'remark').value, '收到款项\n凭证已核对')
  assert.equal(entry.files[0].url, '/profile/receipt.pdf')
  assert.ok(!JSON.stringify(entry).includes('internal-token'))
  assert.ok(!entry.items.some(item => ['status', 'revision', 'customerId'].includes(item.key)))
  assert.ok(vm.$options.components.ATimeline)
  assert.ok(vm.$options.components.ATimelineItem)
  vm.$destroy()
})

test('history tolerates empty and old notes while attachments only use valid local upload links', () => {
  for (const content of ['{}', null, '[1,2]', '{broken', { revision: 2 }]) {
    const entry = financeHistoryEntry({ action: '提交审批', content })
    assert.deepEqual(entry.items, [])
    assert.deepEqual(entry.files, [])
    assert.equal(entry.note, '')
  }
  assert.equal(financeHistoryEntry({ content: '客户确认收到发票' }).note, '客户确认收到发票')
  assert.deepEqual(financeFiles(JSON.stringify([
    { name: '有效凭证', url: '/profile/proof.pdf' }, { name: '外部链接', url: 'https://example.com/file.pdf' },
    { name: '脚本', fileName: 'javascript:alert(1)' }, { name: '目录穿越', fileName: '/profile/%2e%2e/config' }, null
  ])), [{ name: '有效凭证', url: '/profile/proof.pdf' }])
})

test('record history summary keeps attachments and handles a record without history', () => {
  const { vm } = component(base + 'modules/FinanceRecordHistory.vue', { record: {
    id: 2, recordType: 'receipt', amount: 12222, status: 'confirmed', customerName: '测试客户',
    businessDate: '2026-11-05', remark: '收到回款', attachment: JSON.stringify([proof()])
  } })
  const rendered = textOf(vm._render())
  assert.match(rendered, /回款申请/)
  assert.match(rendered, /已确认/)
  assert.match(rendered, /12,222\.00/)
  assert.equal(vm.files.length, 1)
  assert.equal(vm.files[0].name, 'receipt.pdf')
  vm.$destroy()
  const timeline = component(base + 'modules/FinanceHistoryTimeline.vue').vm
  assert.match(textOf(timeline._render()), /暂无操作记录/)
  timeline.$destroy()
})

test('finance routes render the requested workspace and preserve each record type', async () => {
  const { default: VueRouter } = await import('vue-router')
  const types = ['ledger', 'invoice', 'receipt', 'refund', 'adjustment', 'cost', 'collections', 'reconcile']
  const bases = {
    ledger: 'FinanceLedger', collections: 'FinanceCollections', reconcile: 'FinanceReconcile'
  }
  const pages = {}
  for (const type of types) {
    const parent = bases[type] || 'FinanceRecords'
    const source = component(base + 'modules/' + parent + '.vue', parent === 'FinanceRecords' ? { recordType: type } : {}, {
      listFinanceLedger: async () => ({ data: [] }), getFinanceReport: async () => ({ data: {} }),
      createReceivable: () => {}, updateReceivable: () => {}, financeReceivableAction: () => {}
    }).vm
    const page = component(base + type + '.vue', {}, { [parent]: source.$options }).vm
    assert.equal(typeof page.$options.render, 'function')
    assert.equal(page.$options.financeWorkspace, type)
    if (parent === 'FinanceRecords') {
      assert.equal(page.recordType, type)
      assert.equal(page.type, type === 'adjustment' ? 'writeoff' : type)
      assert.equal(page.$options.props.recordType.required, undefined)
    }
    pages[`../views/eos/crm/finance/${type}.vue`] = () => Promise.resolve(page.$options)
    page.$destroy()
    source.$destroy()
  }
  const shell = component(base + 'index.vue').vm
  pages['../views/eos/crm/finance/index.vue'] = () => Promise.resolve(shell.$options)
  const source = read('src/router/generator-routers.js').replace(/^import .*$/gm, '')
    .replace(/^const modules = import.meta.glob.*$/m, 'const modules = pageModules')
    .replaceAll('export const ', 'const ')
  const generator = new Function('pageModules', 'UserLayout', 'BasicLayout', 'BlankLayout', 'PageView', 'RouteView', 'indexRouterMap', 'validURL', source + '\nreturn generator')(
    pages, {}, {}, {}, {}, {}, [], () => false
  )
  const routes = generator([{ name: 'CustomerFinance', path: '/finance', component: 'eos/crm/finance/index', redirect: '/finance/ledger', children:
    types.map(type => ({ name: 'Finance' + type, path: type, component: 'eos/crm/finance/' + type })) }])
  const router = new VueRouter({ mode: 'abstract', routes })
  assert.equal(router.resolve('/finance').route.path, '/finance/ledger')
  for (const type of types) {
    const route = router.resolve('/finance/' + type).route
    assert.equal(route.matched.length, 2)
    assert.equal(route.matched[1].meta.component, 'eos/crm/finance/' + type)
    assert.equal(typeof route.matched[1].components.default, 'function')
    assert.equal(router.resolve({ name: 'Finance' + type }).route.path, '/finance/' + type)
  }
  shell.$destroy()
})

test('header navigation opens leaf menus even with an empty children array', () => {
  const parsed = compiler.parseComponent(read('src/components/layouts/GlobalHeader/RightContent.vue'))
  const source = parsed.script.content.replace(/^import .*$/gm, '').replace('export default', 'return')
  const options = new Function('AvatarDropdown', 'Ellipsis', 'IconFont', 'ThemeSwitcher', 'mapState', 'mapGetters', 'mapActions', source)(
    {}, {}, {}, {}, () => ({}), () => ({}), () => ({})
  )
  const visits = [], selections = []
  const context = { $router: { push: target => visits.push(target) }, SetCurrentLevelOneMenu: menus => selections.push(menus) }
  options.methods.changeCurrentFirstLevelMenu.call(context, { name: 'Standalone', children: [] })
  assert.deepEqual(visits.pop(), { name: 'Standalone' })
  const children = [{ name: 'Hidden', hidden: true }, { name: 'Ledger', hidden: false, children: [] }]
  options.methods.changeCurrentFirstLevelMenu.call(context, { name: 'Finance', children })
  assert.deepEqual(visits.pop(), { name: 'Ledger' })
  assert.equal(selections.at(-1)[0].name, 'Finance')
})

test('export uses the active route workspace and its filters', async () => {
  const calls = []
  const { vm } = component(base + 'index.vue', {}, { exportFinanceRows: async (type, filters) => { calls.push({ type, filters }); return { data: [] } } })
  vm.checkModuleAction = async () => true
  vm.$refs.workspace = { $options: { financeWorkspace: 'invoice' }, query: { keyword: '客户A' } }
  await vm.exportCurrent()
  assert.deepEqual(calls, [{ type: 'invoice', filters: { keyword: '客户A' } }])
  calls.length = 0
  vm.$refs.workspace = { $options: { financeWorkspace: 'reconcile' }, query: { customerId: 3 } }
  await vm.exportCurrent()
  assert.equal(calls.length, 7)
  assert.ok(calls.every(call => call.filters.customerId === 3))
  vm.$destroy()
})

test('adjustment list offers both writeoff and reversal and keeps their record types distinct', async () => {
  const { vm } = component(base + 'modules/FinanceRecords.vue', { recordType: 'adjustment' })
  const rendered = textOf(vm._render())
  assert.match(rendered, /登记核销或冲销/)
  assert.match(rendered, /到账冲销/)
  assert.doesNotMatch(rendered, /新建应收核销/)
  await vm.openForm(null, 'reversal')
  assert.equal(vm.type, 'reversal')
  await vm.openForm(null, 'writeoff')
  assert.equal(vm.type, 'writeoff')
  vm.$destroy()
})

test('statement page saves a draft and only continues to its invoice after confirmation', async () => {
  const { vm, requests } = component(base + 'statements.vue', {}, { createMonthlySettlement: async data => { requests.push(data); return { data: { id:41,revision:0,status:'draft',sourceKey: 'contract:5:month-202611' } } } })
  const routes = []
  vm.$router = { push: route => routes.push(route) }
  vm.contracts = [{ id: 5, settlementTemplate: 'unit_price_quantity', serviceConfig: { payrollService: false, socialInsuranceService: false, housingFundService: false, commercialInsuranceService: false } }]
  vm.form = { amount:1200, contractId: 5, projectId: 6, serviceMonth: '2026-11', settlementDetails: { lines: [{ name: '服务员', quantity: 120, unitPrice: 10 }] }, dueDate: '2026-12-20', statementSummary: '上月员工账单' }
  vm.files = [proof()]
  vm.continueInvoice = true
  vm.$refs.form = { validate: callback => callback(true) }
  await vm.save()
  assert.equal(requests.length, 1)
  assert.equal(requests[0].contractId, 5)
  assert.equal(requests[0].serviceMonth, '2026-11')
  assert.equal(requests[0].amount, 1200)
  assert.equal(requests[0].manualEntry,true)
  assert.equal('settlementDetails' in requests[0],false)
  assert.equal('commissionableAmount' in requests[0], false)
  assert.equal(JSON.parse(requests[0].statementAttachment)[0].fileName, '/profile/receipt.pdf')
  assert.equal(vm.visible, false)
  assert.deepEqual(routes,[])
  let confirmed
  vm.submitConfiguredAction=async(...args)=>{confirmed=args;return {data:{status:'completed'}}}
  await vm.confirmBill(vm.form,true)
  assert.equal(confirmed[0],'statement_confirm');assert.equal(confirmed[1].statementId,41)
  assert.deepEqual(routes, [{ path: '/finance/invoice', query: { create: '1', sourceKey: 'contract:5:month-202611', resume: '1' } }])
  vm.$destroy()
})

test('a statement pending approval never resumes invoicing',async()=>{
  const {vm,messages}=component(base+'statements.vue')
  const routes=[];vm.$router={push:route=>routes.push(route)};vm.submitConfiguredAction=async()=>({data:{status:'pendingApproval'}})
  vm.invoiceContinuationId=41
  await vm.confirmBill({id:41,revision:1,serviceMonth:'2026-11'},true)
  assert.deepEqual(routes,[]);assert(messages.some(message=>message.text.includes('提交审批')))
  vm.$destroy()
})

test('a statement draft can be saved without an attachment',async()=>{
  const saved=[]
  const {vm}=component(base+'statements.vue',{}, {createMonthlySettlement:async data=>{saved.push(data);return {data:{id:42,status:'draft'}}}})
  vm.contracts=[{id:5,settlementTemplate:'unit_price_quantity',serviceFeeRule:'Fee1',serviceConfig:{managementFeeUnit:'m'}}]
  vm.form={contractId:5,projectId:6,serviceMonth:'2026-11',dueDate:'2026-12-20',settlementDetails:{lines:[{name:'服务',quantity:2,unitPrice:100}]}}
  vm.$refs.form={validate:callback=>callback(true)};vm.files=[]
  await vm.save();assert.equal(saved.length,1);assert.equal(saved[0].statementAttachment,'[]')
  await vm.save(true);assert.equal(saved.length,1)
  vm.$destroy()
})

test('financial billing rows can be regrouped without changing frozen employee wages or fee rules',()=>{
  const {vm}=component(base+'statements.vue')
  const source={id:7,contractId:5,projectId:6,serviceMonth:'2026-11',settlementTemplate:'unit_price_quantity',details:{employeeCostVersion:2,billQuoteVersion:2,serviceFeeRule:'Fee1',serviceConfig:{managementFeeUnit:'m',payrollService:true},lines:[{lineId:'A',name:'原岗位',quantity:2,unitPrice:100,otherFees:3000}],payrollRows:[{name:'原员工',phone:'13800000001',billingLineId:'A',grossPay:2500}]}}
  const original=JSON.stringify(source)
  vm.contracts=[{id:5,serviceFeeRule:'Fee5',serviceConfig:{serviceFeePercent:99}}]
  vm.applyServiceSource(source)
  vm.form.settlementDetails.lines=[{lineId:'B',name:'财务归并',quantity:3,unitPrice:110,otherFees:3000}]
  assert.equal(vm.serviceConfig.serviceFeeRule,'Fee1');assert.equal(vm.calculation.amount,5830)
  assert(!vm.calculation.error);assert.equal(vm.form.settlementDetails.payrollRows[0].billingLineId,'')
  assert.equal(JSON.stringify(source),original)
  vm.$destroy()
})

test('invoice handoff reuses an existing monthly draft instead of creating a duplicate',async()=>{
  const existing={id:43,status:'draft',canEdit:true,contractId:5,projectId:6,serviceMonth:'2026-11'}
  const {vm}=component(base+'statements.vue',{}, {listMonthlyStatements:async()=>({data:{rows:[existing]}}),getMonthlyStatement:async()=>({data:existing})})
  vm.$route={path:'/finance/statements',query:{create:'1',contractId:'5',projectId:'6',serviceMonth:'2026-11',from:'invoice'}}
  vm.$router={replace:async route=>{vm.$route=route},push:async()=>{}}
  vm.loadOptions=async()=>{};vm.contracts=[{id:5}];vm.projects=[{id:6,contractId:5}]
  await vm.readRoute()
  assert.equal(vm.form.id,43);assert.equal(vm.visible,true);assert.equal(vm.continueInvoice,true);assert.equal(vm.$route.query.create,undefined)
  vm.$destroy()
})

test('invoice entry lists eligible concrete bills and preserves unavailable historical draft sources', () => {
  const { vm } = record()
  vm.sources = [
    { sourceKey: 'contract:2:month-202611-p8', projectId: 8, projectName: '项目甲', statementId: 1, contractId: 2, serviceMonth: '2026-11', status: 'confirmed', invoiceAvailable: 400 },
    { sourceKey: 'contract:2:month-202612-p8', projectId: 8, projectName: '项目甲', statementId: 2, contractId: 2, serviceMonth: '2026-12', status: 'confirmed', invoiceAvailable: 0 },
    { sourceKey: 'contract:2:month-202611-p9', projectId: 9, projectName: '项目乙', statementId: 3, contractId: 2, serviceMonth: '2026-11', status: 'confirmed', invoiceAvailable: 900 }
  ]
  assert.equal(vm.eligibleSources.length, 2)
  assert.match(vm.sourceLabel(vm.sources[0]), /项目甲.*2026-11.*账单 #1/)
  vm.form = { sourceKey: vm.sources[1].sourceKey, amount: 100 }
  assert.equal(vm.selectableSources.length, 3)
  assert.equal(vm.eligibleSource(vm.selectedSource), false)
  vm.form.sourceKey = vm.sources[0].sourceKey; vm.sourceChanged(vm.form.sourceKey)
  assert.equal(vm.form.contractId, 2); assert.equal(vm.form.amount, 100)
  vm.$destroy()
})

test('empty bill entry explains prerequisites and navigates to authorized statement management', async () => {
  const {vm}=record();const routes=[]
  vm.checkModuleAction=async()=>true;vm.$router={push:route=>routes.push(route)}
  await vm.openForm();assert.equal(vm.eligibleSources.length,0)
  assert(read(base+'modules/FinanceRecords.vue').includes('请先登记并确认客户账单'))
  await vm.openMonthlyStatement()
  assert.equal(vm.visible,false);assert.deepEqual(routes,[{path:'/finance/statements',query:{}}])
  vm.checkModuleAction=async()=>false;await vm.openMonthlyStatement();assert.equal(routes.length,1)
  vm.$destroy()
})

test('receipt picker excludes uninvoiced, fully paid and fully reserved bills and permits partial cash',()=>{
  const {vm}=component(base+'modules/FinanceRecords.vue',{recordType:'receipt'})
  const source={status:'confirmed',contractId:2,projectId:8,serviceMonth:'2026-11',amount:1000,outstandingAmount:800,invoicedAmount:600,netReceivedAmount:200,receiptReservedAmount:100}
  vm.sources=[{...source,sourceKey:'a'},{...source,sourceKey:'b',invoicedAmount:0},{...source,sourceKey:'c',receiptReservedAmount:400},{...source,sourceKey:'d',outstandingAmount:0}]
  assert.deepEqual(vm.eligibleSources.map(s=>s.sourceKey),['a'])
  vm.form={sourceKey:'a',amount:100};vm.sourceChanged('a');assert.equal(vm.available,300);assert.equal(vm.form.amount,100)
  vm.$destroy()
})

test('invoice continuation uses invoice balance even if the bill is already fully paid', async () => {
  const source = { sourceKey: 'contract:2:month-202611', contractId: 2, monthlySettlement: true, serviceMonth: '2026-11', status: 'confirmed', contractStatus: 'active', invoiceAvailable: 800, receiptAvailable: 0 }
  const { vm } = record({ listFinanceOptions: async () => ({ data: { sources: [source] } }) })
  assert.equal(await vm.openForm(null, 'invoice', source.sourceKey), true)
  assert.equal(vm.form.amount, 800)
  assert.equal(vm.selectedSource.serviceMonth, '2026-11')
  assert.equal(vm.form.projectBillBinding, true)
  vm.$destroy()
})

test('actual settlement carries record revision and complete proof', async () => {
  const { vm, requests } = record()
  vm.openSettle({ id: 8, revision: 4, recordType: 'invoice', invoiceType: 'special', taxMethod: 'general', taxRate: 6 }, 'issue')
  vm.settleForm.invoiceNo = 'INV-8'
  vm.settleFiles = [proof()]
  await vm.settleNow()
  assert.equal(requests.length, 1)
  assert.deepEqual(requests[0].slice(0, 3), ['invoice', 8, 'issue'])
  assert.equal(requests[0][3].revision, 4)
  assert.equal(JSON.parse(requests[0][3].attachment)[0].fileName, '/profile/receipt.pdf')
  assert.equal(vm.settle, null)
  vm.$destroy()
})

test('unfinished or failed vouchers block settlement even when another upload succeeded', async () => {
  for (const status of ['uploading', 'error']) {
    const { vm, requests } = record()
    vm.openSettle({ id: 8, revision: 4, recordType: 'invoice', invoiceType: 'special', taxMethod: 'general', taxRate: 6 }, 'issue')
    vm.settleForm.invoiceNo = 'INV-8'
    vm.settleFiles = [proof(), { name: 'pending.pdf', status }]
    await vm.settleNow()
    assert.equal(requests.length, 0)
    assert.equal(vm.settle.id, 8)
    vm.$destroy()
  }
})

test('failed actual settlement preserves user input and enables retry', async () => {
  const { vm } = record({ financeRecordAction: async () => { throw new Error('stale revision') } })
  vm.openSettle({ id: 9, revision: 3, recordType: 'refund' }, 'pay')
  vm.settleFiles = [proof()]
  await assert.rejects(vm.settleNow(), /stale revision/)
  assert.equal(vm.saving, false)
  assert.equal(vm.settle.id, 9)
  assert.equal(vm.settleFiles.length, 1)
  vm.$destroy()
})

test('changing receivable clears original receipt links before another refund is saved', () => {
  const { vm } = record()
  vm.form = { originalKey: 'record:7', originalRecordId: 7, originalReceiptId: 8 }
  vm.sources = [{ sourceKey: 'manual:2', customerId: 3, receivableId: 2 }]
  vm.sourceChanged('manual:2')
  assert.equal(vm.form.originalKey, undefined)
  assert.equal(vm.form.originalRecordId, undefined)
  assert.equal(vm.form.originalReceiptId, undefined)
  assert.equal(vm.form.customerId, 3)
  assert.equal(vm.form.receivableId, 2)
  vm.$destroy()
})

test('editing a collection sends the existing task identifier', async () => {
  const { vm, requests } = component(base + 'modules/FinanceCollections.vue')
  vm.sources = [{ sourceKey: 'manual:2', receivableId: 2, customerId: 3 }]
  vm.updatePlan({ id: 4, receivableId: 2, customerId: 3, ownerUserId: 1, nextDate: '2026-11-11', content: '下周回款' })
  await vm.save()
  assert.equal(requests.length, 1)
  assert.equal(requests[0].collectionId, 4)
  assert.equal(requests[0].receivableId, 2)
  vm.$destroy()
})

test('financial approval displays the transaction amount and vouchers instead of contract approval wording', () => {
  const { vm } = component('src/views/workflow/todoDetail.vue', { row: { financeRecord: true, contractId: 7, amount: 50, recordType: 'refund', attachment: JSON.stringify([proof()]) } })
  assert.equal(vm.normalizedRow.recordType, '退款申请')
  assert.equal(vm.formItems.find(item => item.prop === 'amount').label, '本次金额（元）')
  assert.equal(vm.financeFiles.length, 1)
  assert.doesNotMatch(textOf(vm._render()), /冻结的合同版本/)
  vm.$destroy()
})

test('voucher preview keeps every uploaded proof and ignores unsafe paths', () => {
  const { vm } = record()
  vm.preview({ attachment: JSON.stringify([
    { name: '到账凭证.pdf', fileName: '/profile/receipt.pdf' },
    { name: '银行流水.pdf', fileName: '/profile/bank.pdf' },
    { name: '无效文件', fileName: 'javascript:alert(1)' },
    { name: '无效路径', fileName: '/profile/../config' }
  ]) })
  assert.deepEqual(vm.previewFile.map(file => file.name), ['到账凭证.pdf', '银行流水.pdf'])
  vm.$destroy()
})

test('collection close preserves the task when the server rejects the operation', async () => {
  const { vm } = component(base + 'modules/FinanceCollections.vue', {}, {
    createCollection: async () => { throw new Error('task changed') }
  })
  vm.$prompt = async () => ({ value: '客户已确认' })
  await assert.rejects(vm.closePlan({ id: 4, receivableId: 2, customerId: 3, ownerUserId: 1 }), /task changed/)
  vm.$destroy()
})

test('changing cost contract clears an incompatible job but retains an unbound job', () => {
  const { vm } = component(base + 'modules/FinanceRecords.vue', { recordType: 'cost' })
  vm.jobs = [{ id: 1, customerId: 3, contractId: 7 }, { id: 2, customerId: 3, contractId: null }]
  vm.form = { customerId: 3, contractId: 8, jobId: 1 }
  vm.contractChanged()
  assert.equal(vm.form.jobId, undefined)
  vm.form.jobId = 2
  vm.contractChanged()
  assert.equal(vm.form.jobId, 2)
  vm.$destroy()
})

test('statement list forwards all filters and pagination; opening a stale bill never permits editing', async () => {
  const queries = []
  const { vm } = component(base + 'statements.vue', {}, {
    listMonthlyStatements: async query => { queries.push(query); return { data: { rows: [{ id: 9 }], total: 31 } } },
    getMonthlyStatement: async () => ({ data: { id: 9, canEdit: false, blockedReason: '已有回款' } })
  })
  vm.query.serviceMonth = '2026-11'
  vm.query.customerId = 7
  vm.query.invoiceStatus = 'unbilled'
  vm.pageNum = 2
  await vm.load()
  assert.equal(queries[0].pageNum, 2)
  assert.equal(queries[0].serviceMonth, '2026-11')
  assert.equal(queries[0].customerId, 7)
  assert.equal(queries[0].invoiceStatus, 'unbilled')
  assert.equal(vm.total, 31)
  await vm.openForm({ id: 9 })
  assert.equal(vm.visible, false)
  vm.$destroy()
})

test('statements workspace compiles its list, form and safe attachment detail', () => {
  const { vm } = component(base + 'statements.vue')
  assert.equal(vm.$options.financeWorkspace, 'statements')
  assert.equal(typeof vm.$options.render, 'function')
  vm._render()
  vm.$destroy()
})

test('the three settlement templates reproduce client examples without multiplying aggregated hours by headcount', () => {
  const payroll=calculateSettlement('payroll_service_fee_percentage',{lines:[{name:'工资代发',baseAmount:66978.33,payableAmount:66978.33}]},{serviceFeePercent:1})
  assert.equal(payroll.serviceFeeAmount,669.78)
  assert.equal(payroll.amount,67648.11)
  const hours=calculateSettlement('unit_price_quantity',{lines:[742,673,168].map(quantity=>({quantity,unitPrice:35,headcount:10}))})
  assert.equal(hours.amount,55405)
  const acceptance=calculateSettlement('person_acceptance_amount',{lines:[{amount:2000,passThroughAmount:1800,directCostAmount:50}],additionalAmount:60,taxAmount:40})
  assert.equal(acceptance.amount,2060)
  assert.equal(acceptance.grossMargin,170)
})

test('Excel settlement import uses stable field definitions and rejects precision loss in ID and bank account cells', () => {
  const [line]=readSettlementRows([{'姓名／费用项目':'员工甲','身份证号':'03601031963010338XX','银行账号':'06214830379228447','服务费计算基数':10000,'本期代付金额':9000}],'payroll_service_fee_percentage')
  assert.equal(line.bankAccount,'06214830379228447')
  assert.equal(line.baseAmount,10000)
  assert.equal(line.payableAmount,9000)
  assert.throws(()=>readSettlementRows([{'姓名／费用项目':'甲','银行账号':6214830379228447}],'payroll_service_fee_percentage'),/文本/)
  assert.throws(()=>readSettlementRows([{'岗位／服务地点':'跟车','实际工作量':-1}],'unit_price_quantity'),/非负数/)
})

test('monthly bill selection keeps both project and month independent on the same contract', () => {
  const {vm}=record()
  vm.sources=[{sourceKey:'contract:2:month-202611-p8',contractId:2,projectId:8,monthlySettlement:true,serviceMonth:'2026-11',invoiceAvailable:100,status:'confirmed'},{sourceKey:'contract:2:month-202611-p9',contractId:2,projectId:9,monthlySettlement:true,serviceMonth:'2026-11',invoiceAvailable:200,status:'confirmed'},{sourceKey:'contract:2:month-202612-p8',contractId:2,projectId:8,serviceMonth:'2026-12',invoiceAvailable:300,status:'confirmed'}]
  vm.form={};vm.$set(vm.form,'sourceKey',vm.sources[0].sourceKey);vm.sourceChanged(vm.form.sourceKey)
  assert.equal(vm.selectedSource.projectId,8);assert.equal(vm.available,100)
  vm.form.sourceKey=vm.sources[1].sourceKey;vm.sourceChanged(vm.form.sourceKey);assert.equal(vm.selectedSource.projectId,9);assert.equal(vm.available,200)
  vm.form.sourceKey=vm.sources[2].sourceKey;vm.sourceChanged(vm.form.sourceKey);assert.equal(vm.selectedSource.serviceMonth,'2026-12');assert.equal(vm.available,300)
  vm.$destroy()
})

test('signed service scope controls form and Excel fields and rejects disabled payroll on import', () => {
  const config = { payrollService: false, socialInsuranceService: true, housingFundService: false, commercialInsuranceService: false }
  const fields = settlementSchema('unit_price_quantity', config).fields.map(([key]) => key)
  assert.equal(fields.includes('payrollAmount'), false)
  assert.equal(fields.includes('passThroughAmount'), false)
  assert.equal(fields.includes('socialInsuranceAmount'), true)
  const { vm } = component(base + 'statements.vue')
  vm.contracts = [{ id: 5, settlementTemplate: 'unit_price_quantity', serviceConfig: config }]
  vm.form = { contractId: 5, settlementDetails: { lines: [newSettlementLine()] } }
  assert.equal(vm.lineColumns.some(column => column.key === 'payrollAmount'), false)
  assert.throws(() => readSettlementRows([{ '岗位／服务地点': '服务员', '实际工作量': 45, '客户结算单价': 10, '代发工资': 1000 }], 'unit_price_quantity', config), /未包含代发工资/)
  const [allowed] = readSettlementRows([{ '岗位／服务地点': '服务员', '实际工作量': 45, '客户结算单价': 10, '代缴社保': 100 }], 'unit_price_quantity', config)
  assert.equal(calculateSettlement('unit_price_quantity', { lines: [allowed] }, config).commissionableAmount, 350)
  vm.$destroy()
})

test('an invalid pass-through amount stops saving while a real loss preserves the service-fee basis', async () => {
  const { vm, requests, messages } = component(base + 'statements.vue', {}, { updateMonthlyStatement: async (id,data) => { requests.push(data); return { data: {} } } })
  vm.contracts = [{ id: 5, settlementTemplate: 'unit_price_quantity', serviceConfig: { payrollService: true } }]
  vm.form = { id:10, contractId: 5, projectId: 6, serviceMonth: '2026-11', dueDate: '2026-12-20', settlementDetails: { lines: [{ ...newSettlementLine(), name: '服务员', quantity: 45, unitPrice: 10, payrollAmount: 1000 }] } }
  vm.files = [proof()]
  vm.$refs.form = { validate: callback => callback(true) }
  assert.match(vm.calculation.error, /代付合计不能超过/)
  assert.equal(vm.calculation.commissionableAmount, 0)
  await vm.save()
  assert.equal(requests.length, 0)
  assert.match(messages[0].text, /代付合计不能超过/)
  vm.form.settlementDetails.lines[0].payrollAmount = 0
  vm.form.settlementDetails.lines[0].directCostAmount = 1000
  assert.equal(vm.calculation.error, '')
  assert.equal(vm.calculation.grossMargin, -550)
  assert.equal(vm.calculation.commissionableAmount, 450)
  await vm.save()
  assert.equal(requests.length, 1)
  assert.equal('commissionableAmount' in requests[0], false)
  vm.$destroy()
})

test('editing old payroll details preserves their original implicit pass-through amount', () => {
  const original = { name: '历史工资', baseAmount: 10000 }
  const line = normalizeSettlementLine(original, 'payroll_service_fee_percentage')
  assert.equal(line.payableAmount, 10000)
  assert.equal(calculateSettlement('payroll_service_fee_percentage', { lines: [line] }, { serviceFeePercent: 1 }).amount, 10100)
  assert.equal(original.payableAmount, undefined)
})

test('monthly rule inputs switch between management, percentage and combined fees without double charging wages', () => {
  const common = { managementFeeUnit: 'h', managementFeeUnitLabel: '（元/人/时）', serviceFeePercent: 2, payrollService: true }
  const managementFields = settlementSchema('payroll_service_fee_percentage', { ...common, serviceFeeRule: 'Fee1' }).fields.map(([key]) => key)
  assert.ok(managementFields.includes('quantity'))
  assert.ok(!managementFields.includes('baseAmount'))
  const percentageFields = settlementSchema('unit_price_quantity', { ...common, serviceFeeRule: 'Fee5' }).fields.map(([key]) => key)
  assert.ok(percentageFields.includes('baseAmount'))
  assert.ok(!percentageFields.includes('quantity'))
  const combinedConfig = { ...common, serviceFeeRule: 'Fee6' }
  const [line] = readSettlementRows([{ '姓名／费用项目': '服务员', '汇总工时': 45, '管理费单价（元/人/时）': 10, '代发计费基数': 1000, '代发工资': 1000 }], 'payroll_service_fee_percentage', combinedConfig)
  const result = calculateSettlement('payroll_service_fee_percentage', { lines: [line], additionalAmount: 20 }, combinedConfig)
  assert.equal(result.error, '')
  assert.equal(result.serviceFeeAmount, 470)
  assert.equal(result.amount, 1490)
  assert.equal(result.commissionableAmount, 470)
  const [renamed] = readSettlementRows([{ '姓名／费用项目': '服务员', '汇总工时': 45, '管理费单价旧的显示名称': 10, '代发计费基数': 1000, '代发工资': 1000 }], 'payroll_service_fee_percentage', combinedConfig)
  assert.equal(renamed.unitPrice, 10)
  assert.throws(() => readSettlementRows([{ '岗位／服务地点': '服务员', '计量单位': 'day', '实际工作量': 45, '客户结算单价': 10 }], 'unit_price_quantity', { ...common, serviceFeeRule: 'Fee1' }), /计量单位与合同不一致/)
})

test('fixed service fees preserve acceptance pricing and add payroll exactly once', () => {
  const config = { serviceFeeRule: 'Fee7', payrollService: true }
  const [line] = readSettlementRows([{ '姓名／费用项目': '服务项目', '固定服务费／验收服务费': 125, '代发工资': 600 }], 'person_acceptance_amount', config)
  const current = calculateSettlement('person_acceptance_amount', { lines: [line] }, config)
  assert.equal(current.amount, 725)
  assert.equal(current.commissionableAmount, 125)
  const previous = normalizeSettlementLine({ name: '历史验收', amount: 725, payrollAmount: 600 }, 'person_acceptance_amount', config)
  assert.equal(previous.fixedFeeAmount, 125)
  assert.equal(previous.amount, 0)
})

test('confirmed receipts return to the current project commission worksheet subject to access',async()=>{
  const {vm}=component(base+'modules/FinanceRecords.vue',{recordType:'receipt'})
  const routes=[]
  vm.$router={push:route=>routes.push(route)}
  const bill={contractId:18,projectId:28,statementId:6,serviceMonth:'2026-10'}
  vm.checkModuleAction=async()=>false
  await vm.reviewCommission(bill)
  assert.equal(routes.length,0)
  vm.checkModuleAction=async()=>true
  await vm.reviewCommission(bill)
  assert.deepEqual(routes,[{path:'/finance/commission',query:{tab:'monthly',period:'2026-11',contractId:'18',projectId:'28'}}])
  vm.$destroy()
})
