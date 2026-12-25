import assert from 'node:assert/strict'
import fs from 'node:fs'
import test from 'node:test'
import { parse } from '@babel/parser'
import compiler from 'vue-template-compiler'

const read = file => fs.readFileSync(new URL('../../' + file, import.meta.url), 'utf8')
const source = read('src/views/eos/todoItem/customerReminder.js')
  .replace(/^import .*$/gm, '')
  .replaceAll('export const ', 'const ')
  .replace('export default', 'return')
const reminder = new Function('withModuleContexts', 'crmModules', 'hrModules', source)(() => ({}), { customer: {} }, {})
const type = 'crmCustomerFollowup'

function method(file, block, name) {
  const script = compiler.parseComponent(read(file)).script.content
  const definition = parse(script, { sourceType: 'module', plugins: ['jsx'] }).program.body.find(node => node.type === 'ExportDefaultDeclaration').declaration
  const container = definition.properties.find(node => node.key.name === block).value
  const node = container.properties.find(node => node.key.name === name || node.key.value === name)
  return new Function('CUSTOMER_FOLLOWUP_TODO', 'OPPORTUNITY_FOLLOWUP_TODO', 'return ({' + script.slice(node.start, node.end) + '})')(type, 'crmOpportunityFollowup')[name]
}

function navigation(allowed = true) {
  const destinations = [], events = [], warnings = [], checks = []
  const vm = {
    $route: { path: '/todoItem/todo', query: {} },
    $router: { push: async value => destinations.push(value) },
    $message: { warning: value => warnings.push(value) },
    $emit: value => events.push(value),
    checkModuleAction: async value => { checks.push(value); return allowed }
  }
  return { vm, destinations, events, warnings, checks }
}

test('workflow notices avoid approval read APIs and open only their readonly reminder entry', async () => {
  const row = { businessType: 'workflowNotice', id: 33 }
  method('src/views/eos/todoItem/todo/todo.vue', 'methods', 'handleReadClick').call({}, row)
  const calls = []
  await method('src/views/eos/todoItem/todo/todo.vue', 'methods', 'handleDetail').call({ openWorkflowNotice: async value => calls.push(value) }, row)
  assert.deepEqual(calls, [row])
})

test('handover handling row opens the business page without opening an approval drawer', async () => {
  const row = { businessType: 'workflowAction', nodeType: 'handling', form: { standaloneHandover: true, handoverId: 3 } }
  const calls = []
  await method('src/views/eos/todoItem/todo/todo.vue', 'methods', 'handleDetail').call({ openHandoverHandling: async value => calls.push(value) }, row)
  assert.deepEqual(calls, [row])
})

test('customer reminder opens a filtered customer list after checking module access', async () => {
  const { vm, destinations, events, checks } = navigation()
  await reminder.methods.openCustomerReminder.call(vm, { form: { customerId: 782 } })
  assert.deepEqual(destinations, [{ path: '/crm/customers', query: { customerId: '782', source: 'followupReminder' } }])
  assert.equal(checks[0].module, 'customer')
  assert.deepEqual(events, ['read'])
})

test('denied customer access does not navigate or mark the reminder handled', async () => {
  const { vm, destinations, events } = navigation(false)
  await reminder.methods.openCustomerReminder.call(vm, { businessId: 782 })
  assert.deepEqual(destinations, [])
  assert.deepEqual(events, [])
})

test('sales contract setup opens handover creation instead of the unauthorized project ledger', async () => {
  const { vm, destinations, checks, events } = navigation()
  await reminder.methods.openProjectSetupReminder.call(vm, { businessId: 20 })
  assert.deepEqual(destinations, [{ path: '/delivery/handovers', query: { create: '1', contractId: '20' } }])
  assert.deepEqual(checks, [{ module: 'handovers', action: 'add', label: '填写项目交接单' }])
  assert.deepEqual(events, ['read'])
})

test('completed setup reminders view handovers without opening another creation form', async () => {
  const { vm, destinations, checks } = navigation()
  await reminder.methods.openProjectSetupReminder.call(vm, { businessId: 20 }, false)
  assert.deepEqual(destinations, [{ path: '/delivery/handovers', query: { contractId: '20' } }])
  assert.equal(checks[0].action, 'view')
})

test('contract setup rejects invalid IDs and denied handover permissions before navigating', async () => {
  for (const businessId of [undefined, '', 0, -1, 'bad', 1.5, Number.MAX_SAFE_INTEGER + 1]) {
    const { vm, destinations, checks, events, warnings } = navigation()
    await reminder.methods.openProjectSetupReminder.call(vm, { businessId })
    assert.equal(warnings.length, 1)
    assert.deepEqual([destinations, checks, events], [[], [], []])
  }
  const { vm, destinations, events } = navigation(false)
  await reminder.methods.openProjectSetupReminder.call(vm, { businessId: 20 })
  assert.deepEqual([destinations, events], [[], []])
})

test('setup row clicks share the guarded handover entry in pending and completed lists', async () => {
  const calls = []
  const vm = { openProjectSetupReminder: async (...args) => calls.push(args) }
  const row = { businessType: 'deliveryProjectSetup', businessId: 20 }
  await method('src/views/eos/todoItem/todo/todo.vue', 'methods', 'handleDetail').call(vm, row)
  await method('src/views/eos/todoItem/done/done.vue', 'methods', 'handleDetail').call(vm, row)
  assert.deepEqual(calls, [[row], [row, false]])
  const todo = compiler.parseComponent(read('src/views/eos/todoItem/todo/todo.vue')).template.content
  assert.ok(todo.includes('@click.stop="openProjectSetupReminder(item)"'))
})

test('invalid customer references do not invoke navigation', async () => {
  for (const customerId of [null, -1, 'bad', '1.5', Number.MAX_SAFE_INTEGER + 1]) {
    const { vm, destinations, warnings } = navigation()
    await reminder.methods.openCustomerReminder.call(vm, { form: { customerId } })
    assert.deepEqual(destinations, [])
    assert.equal(warnings.length, 1)
  }
})

test('opportunity reminder checks access and opens its exact business detail route', async () => {
  const { vm, destinations, events, checks } = navigation()
  await reminder.methods.openOpportunityReminder.call(vm, { businessId: 783 })
  assert.deepEqual(destinations, [{ path: '/crm/opportunities', query: { businessId: '783', source: 'followupReminder' } }])
  assert.equal(checks[0].module, 'opportunity')
  assert.deepEqual(events, ['read'])
})

test('opportunity reminders reject missing references and denied access without navigation', async () => {
  for (const businessId of [null, -1, 'bad', '1.5', Number.MAX_SAFE_INTEGER + 1]) {
    const { vm, destinations, warnings } = navigation()
    await reminder.methods.openOpportunityReminder.call(vm, { form: { businessId } })
    assert.deepEqual(destinations, [])
    assert.equal(warnings.length, 1)
  }
  const { vm, destinations, events } = navigation(false)
  await reminder.methods.openOpportunityReminder.call(vm, { businessId: 783 })
  assert.deepEqual(destinations, [])
  assert.deepEqual(events, [])
})

for (const file of ['todo/todo.vue', 'done/done.vue']) {
  test(file + ' row clicks use customer navigation without opening approval drawers', async () => {
    let opened = 0
    const vm = { isHrReminder: () => false, openCustomerReminder: async row => { assert.equal(row.businessId, 782); opened++ } }
    await method('src/views/eos/todoItem/' + file, 'methods', 'handleDetail').call(vm, { businessType: type, businessId: 782 })
    assert.equal(opened, 1)
  })
  test(file + ' opportunity reminders open the business instead of an approval drawer', async () => {
    let opened = 0
    const vm = { isHrReminder: () => false, openOpportunityReminder: async row => { assert.equal(row.businessId, 783); opened++ } }
    await method('src/views/eos/todoItem/' + file, 'methods', 'handleDetail').call(vm, { businessType: 'crmOpportunityFollowup', businessId: 783 })
    assert.equal(opened, 1)
  })
}

test('opportunity reminder route opens its detail and ignores invalid IDs', () => {
  const watcher = method('src/views/eos/business/index.vue', 'watch', '$route.query.businessId')
  const opened = []
  const vm = { $nextTick: callback => callback(), handleDetail: row => opened.push(row) }
  watcher.handler.call(vm, '783')
  for (const id of [undefined, 'bad', '0', '-1', '1.5']) watcher.handler.call(vm, id)
  assert.deepEqual(opened, [{ id: 783 }])
})

test('reading an opportunity reminder does not call workflow read or completion APIs', () => {
  const readTask = method('src/views/eos/todoItem/todo/todo.vue', 'methods', 'handleReadClick')
  const row = { businessType: 'crmOpportunityFollowup' }
  readTask.call({ isHrReminder: () => false, $set: (target, key, value) => { target[key] = value } }, row)
  assert.equal(row.isRead, true)
})

test('opening the customer reminder filters the list and avoids an automatic detail drawer', () => {
  const readRoute = method('src/views/eos/crm/customer/index.vue', 'methods', 'readCustomerRoute')
  let refreshed = 0
  const vm = {
    activePool: 'public', queryParam: { name: 'old' },
    $route: { query: { source: 'followupReminder',customerId:'782' } },
    $refs: { table: { refresh: reset => { assert.equal(reset, true); refreshed++ } } },
    $nextTick: fn => fn(),
    handleDetail: () => assert.fail('should enter customer list')
  }
  readRoute.call(vm)
  assert.equal(vm.activePool, 'mine')
  assert.deepEqual(vm.queryParam, { customerId: 782 })
  assert.equal(refreshed, 1)
  delete vm.$route.query.customerId;readRoute.call(vm)
  assert.deepEqual(vm.queryParam, {})
})

test('customer reminders are registered and do not render generic approval buttons', () => {
  const todo = compiler.parseComponent(read('src/views/eos/todoItem/todo/todo.vue')).template.content
  assert.match(todo, /item.businessType === 'crmCustomerFollowup'/)
  assert.ok(todo.includes('@click.stop="openCustomerReminder(item)"'))
  assert.match(read('src/views/eos/config/busUtil.js'), /crmCustomerFollowup:/)
  const detail = compiler.parseComponent(read('src/views/eos/todoItem/todo/busDetail.vue')).template.content
  assert.ok(detail.includes("!['crmRisk', 'crmContractApproval', 'crmCustomerFollowup', 'crmOpportunityFollowup']"))
})
