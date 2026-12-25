import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { createRequire } from 'node:module'
import { fileURLToPath } from 'node:url'
import test from 'node:test'
import { parse } from '@babel/parser'
import compiler from 'vue-template-compiler'

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..')
const read = file => fs.readFileSync(path.join(root, file), 'utf8')
const require = createRequire(import.meta.url)
const Vue = require('vue')
const importSource = source => import('data:text/javascript;base64,' + Buffer.from(source).toString('base64'))
const { createModuleContextResolver, normalizeModuleContext } = await importSource(read('src/utils/moduleContextResolver.js'))
const { withModuleActionGuards } = await importSource(read('src/utils/moduleActionGuard.js'))
const { submitModuleWorkflowAction } = await importSource(read('src/utils/workflowActionSubmit.js'))
const permissionSource = read('src/utils/modulePermission.js').replace(/^import .*$/gm, '')
const { hasModuleAction } = await importSource('const getModuleActionConfiguration = () => null;\n' + permissionSource)
const customer = 'eos/crm/customer/index'
const contract = 'eos/crm/contract/index'
const fee = 'eos/crm/contract/fees'
const context = (component, moduleId, perms = 'business:item:list') => ({ component, moduleId, perms, status: '0' })

function environment(fetchModules, permissions = ['*:*:*'], routeMeta = {}, moduleMeta = null, bindings = { contract, customer, fee }, actions = {}, methods = {}, execute = () => assert.fail('unexpected workflow submission')) {
  const source = read('src/utils/moduleContext.js')
    .replace(/^import .*$/gm, '')
    .replace(/export /g, '')
  const api = new Function('Vue', 'resolveModuleContexts', 'hasModuleAction', 'createModuleContextResolver', 'withModuleActionGuards', 'executeWorkflowAction', 'submitModuleWorkflowAction', source + '\nreturn { withModuleContexts, resetModuleContexts }')(
    Vue,
    async selectors => ({ data: await fetchModules(selectors) }),
    hasModuleAction,
    createModuleContextResolver,
    withModuleActionGuards,
    execute,
    submitModuleWorkflowAction
  )
  const messages = []
  const vm = new Vue({
    mixins: [api.withModuleContexts(bindings, actions)],
    methods,
    propsData: { moduleMeta },
    beforeCreate() {
      this.$route = { meta: routeMeta }
      this.$store = { getters: { permissions } }
      this.$message = { warning: message => messages.push(message), error: message => messages.push(message) }
    }
  })
  return { vm, messages, reset: api.resetModuleContexts }
}

function componentMethod(file, section, name, names, values) {
  const script = compiler.parseComponent(read(file)).script.content
  const ast = parse(script, { sourceType: 'module', plugins: ['jsx'] })
  const definition = ast.program.body.find(node => node.type === 'ExportDefaultDeclaration').declaration
  const block = definition.properties.find(node => node.key.name === section).value
  const method = block.properties.find(node => node.key.name === name)
  return new Function(...names, 'return ({' + script.slice(method.start, method.end) + '}).' + name)(...values)
}

test('configured actions default to the owning form module even on a different module route', async () => {
  const sent = []
  const { vm } = environment(
    async selectors => Object.fromEntries(selectors.map(component => [component, context(component, component === customer ? 12 : 13)])),
    ['*:*:*'], context(contract, 13), null, { customer, contract }, {}, {},
    async input => { sent.push(input); return { data: { status: 'pendingApproval' } } }
  )
  const response = await vm.submitConfiguredAction('track', { customerId: 7, content: '跟进内容' }, '保存跟进')
  assert.equal(response.data.status, 'pendingApproval')
  assert.equal(sent[0].moduleId, 12)
  assert.equal(sent[0].actionCode, 'track')
  assert.deepEqual(sent[0].payload, { customerId: 7, content: '跟进内容' })
  assert.ok(sent[0].submissionKey)
  await vm.submitConfiguredAction('submit', { contractId: 8 }, undefined, 'contract')
  assert.equal(sent[1].moduleId, 13)
  assert.equal(sent[1].actionCode, 'submit')
  vm.$destroy()
})

test('owning module inference preserves button permission checks without dispatching denied actions', async () => {
  const { vm, messages } = environment(
    async () => ({ [customer]: context(customer, 12) }), [], {}, null, { customer }
  )
  assert.equal(await vm.submitConfiguredAction('track', { content: '保留内容' }, '保存跟进'), null)
  assert.ok(messages.some(message => message.includes('没有该操作的权限')))
  vm.$destroy()
})

test('legacy module-name checks retain the same view authorization and reject ungranted operations', async () => {
  const commission = 'eos/crm/finance/commission'
  const { vm, messages } = environment(async () => ({ [commission]: context(commission, 341410, 'finance:commission:list') }),
    ['finance:commission:list'], {}, null, { commission: { component: commission, label: '提成核算' } })
  assert.equal(await vm.checkModuleAction('commission'), true)
  assert.equal(await vm.checkModuleAction({ module: 'commission', action: 'attribute', label: '修改方案' }), false)
  assert.ok(messages.some(message => message.includes('修改方案') && message.includes('没有该操作的权限')))
  vm.$destroy()
})

test('missing or undeclared module checks show a useful message without throwing or granting access', async () => {
  const { vm, messages } = environment(async () => ({}), [], {}, null, { customer })
  for (const value of ['commission', null, undefined, {}, { module: 'commission', label: '部门提成核定' }]) {
    assert.equal(await vm.checkModuleAction(value), false)
  }
  assert.ok(messages.every(message => message.includes('未声明对应的业务模块') && !message.includes('undefined')))
  vm.$destroy()
})

test('customer bill accounting deep links respect edit permissions and keep read-only users in detail', async () => {
  const open = componentMethod('src/views/eos/crm/finance/statements.vue', 'methods', 'readRoute', [], [])
  for (const allowed of [true, false]) {
    const calls=[]
    await open.call({$route:{query:{statementId:'5',accounting:'1'}},showModuleAction:()=>allowed,openAccounting:row=>calls.push(['accounting',row.id]),showDetail:row=>calls.push(['detail',row.id])})
    assert.deepEqual(calls,[[allowed?'accounting':'detail',5]])
  }
})

test('normalization rejects missing, unrelated, disabled and invalid identifiers', () => {
  for (const value of [null, {}, context(customer, 4), ...[0, 'bad', 1.5, true, [], '', '0x10', '1e3'].map(id => context(contract, id)), { ...context(contract, 3), status: '1' }]) {
    assert.equal(normalizeModuleContext(value, contract), null)
  }
  assert.equal(normalizeModuleContext(context(contract, '992345'), contract).moduleId, 992345)
})

test('explicit owner metadata takes priority over route and needs no lookup', async () => {
  const resolver = createModuleContextResolver(() => assert.fail('unexpected lookup'))
  const owner = context(contract, 9001)
  const result = await resolver.ensure([contract], [owner, context(contract, 9002)])
  assert.equal(result[contract].moduleId, 9001)
})

test('an unrelated route cannot substitute for the requested cross module', async () => {
  const resolver = createModuleContextResolver(async selectors => {
    assert.deepEqual(selectors, [contract])
    return { [contract]: context(contract, 9003) }
  })
  assert.equal(resolver.get(contract, [context(customer, 9004)]), null)
  const result = await resolver.ensure([contract], [context(customer, 9004)])
  assert.equal(result[contract].moduleId, 9003)
})

test('overlapping consumers share one pending lookup and reuse cached metadata', async () => {
  let release
  let calls = 0
  const resolver = createModuleContextResolver(async () => {
    calls++
    return await new Promise(resolve => {
      release = resolve
    })
  })
  const first = resolver.ensure([contract, fee, contract])
  const second = resolver.ensure([fee])
  await Promise.resolve()
  assert.equal(calls, 1)
  release({ [contract]: context(contract, 9011), [fee]: context(fee, 9012) })
  await Promise.all([first, second])
  assert.equal((await resolver.ensure([fee]))[fee].moduleId, 9012)
  assert.equal(calls, 1)
})

test('unknown module stays unavailable without fallback numeric IDs', async () => {
  const resolver = createModuleContextResolver(async () => ({}))
  const result = await resolver.ensure([contract])
  assert.equal(result[contract], null)
  assert.equal(resolver.get(contract), null)
})

test('failed requests are retryable and never install fallback permissions', async () => {
  let calls = 0
  const resolver = createModuleContextResolver(async () => {
    if (++calls === 1) throw new Error('offline')
    return { [contract]: context(contract, 9021) }
  })
  await assert.rejects(resolver.ensure([contract]), /offline/)
  assert.equal(resolver.get(contract), null)
  assert.equal((await resolver.ensure([contract]))[contract].moduleId, 9021)
})

test('invalid or disabled API metadata is not cached as an active module', async () => {
  for (const payload of [null, undefined, []]) {
    const resolver = createModuleContextResolver(async () => payload)
    await assert.rejects(resolver.ensure([contract]), /模块信息无效/)
    assert.equal(resolver.get(contract), null)
  }
  for (const row of [{ ...context(contract, 9), status: '1' }, context(customer, 9)]) {
    const resolver = createModuleContextResolver(async () => ({ [contract]: row }))
    await assert.rejects(resolver.ensure([contract]), /模块信息无效/)
    assert.equal(resolver.get(contract), null)
  }
})

test('reset invalidates cached context and rejects late replies from the previous session', async () => {
  let release
  let calls = 0
  const resolver = createModuleContextResolver(async () => {
    if (++calls === 1)
      return await new Promise(resolve => {
        release = resolve
      })
    return { [contract]: context(contract, 9032) }
  })
  const old = resolver.ensure([contract])
  await Promise.resolve()
  resolver.reset()
  assert.equal((await resolver.ensure([contract]))[contract].moduleId, 9032)
  release({ [contract]: context(contract, 9031) })
  await assert.rejects(old, /会话已变化/)
  assert.equal(resolver.get(contract).moduleId, 9032)
})

test('Vue context permissions update after async metadata arrives from another business page', async () => {
  const { vm } = environment(async selectors => Object.fromEntries(selectors.map((key, index) => [key, context(key, 9100 + index)])), ['*:*:*'], context(customer, 9199))
  assert.equal(vm.canModule('contract', 'submit'), false)
  await vm.ensureModuleContexts()
  await Vue.nextTick()
  assert.equal(vm.moduleContexts.customer.moduleId, 9199)
  assert.notEqual(vm.moduleContexts.contract.moduleId, 9199)
  assert.equal(vm.canModule('contract', 'submit'), true)
  assert.equal(vm.moduleActionBinding('contract', 'submit').moduleId, vm.moduleContexts.contract.moduleId)
  vm.$destroy()
})

test('owner prop is forwarded while cross module permissions resolve independently', async () => {
  let requested
  const { vm } = environment(
    async selectors => {
      requested = selectors
      return { [customer]: context(customer, 9202), [fee]: context(fee, 9203) }
    },
    ['module:9201:submit'],
    context(customer, 9299),
    { moduleId: 9201, perms: 'crm:contract:list' }
  )
  await vm.ensureModuleContexts()
  assert.deepEqual(requested, [fee])
  assert.equal(vm.moduleContexts.contract.moduleId, 9201)
  assert.equal(vm.canModule('contract', 'submit'), true)
  assert.equal(vm.canModule('fee', 'receive'), false)
  vm.$destroy()
})

test('missing module denies authorization silently during page initialization', async () => {
  const { vm, messages } = environment(async () => ({}))
  await vm.ensureModuleContexts()
  assert.equal(vm.canModule('contract', 'submit'), false)
  assert.equal(vm.canViewModule('contract'), false)
  assert.equal(messages.length, 0)
  vm.$destroy()
})

test('prefetch failure never displays a page-wide notification', async () => {
  const { vm, messages } = environment(async () => {
    throw new Error('offline')
  })
  await assert.rejects(vm.ensureModuleContexts(), /offline/)
  assert.equal(vm.canModule('fee', 'receive'), false)
  assert.equal(messages.length, 0)
  vm.$destroy()
})

test('HR workflow dispatch uses the passed module context even on another route', async () => {
  const dispatch = componentMethod('src/views/enterprise/components/memberElement/index.vue', 'methods', 'submitConfiguredAction', [], [])
  for (const owner of ['enterprise/hr/index', 'enterprise/Contacts/contactsOp']) {
    const sent = []
    const { vm } = environment(async () => ({}), ['module:934567:transfer'], context(customer, 999999), { moduleId: 934567, perms: 'members:list' }, { members: { component: owner, label: '成员' } }, {}, {}, async input => {
      sent.push(input)
      return { data: { status: 'completed' } }
    })
    const response = await dispatch.call({ configuredActionSubmitter: vm.submitConfiguredAction }, 'transfer', { userIds: [7], deptId: 8 }, '调整部门')
    assert.equal(response.data.status, 'completed')
    assert.equal(sent[0].moduleId, 934567)
    assert.equal(sent[0].actionCode, 'transfer')
    assert.deepEqual(sent[0].payload, { userIds: [7], deptId: 8 })
    assert.ok(read('src/views/' + owner + '.vue').includes(':configured-action-submitter="submitConfiguredAction"'))
    vm.$destroy()
  }
})

test('HR cannot send an action without resolved metadata or granted permission', async () => {
  const dispatch = componentMethod('src/views/enterprise/components/memberElement/index.vue', 'methods', 'submitConfiguredAction', [], [])
  const warnings = []
  assert.equal(await dispatch.call({ $message: { warning: text => warnings.push(text) } }, 'invite', {}), null)
  assert.equal(warnings.length, 1)
  for (const moduleMeta of [null, context('enterprise/hr/index', 934567)]) {
    const { vm } = environment(async () => ({}), [], {}, moduleMeta, { members: { component: 'enterprise/hr/index', label: '人事成员' } })
    assert.equal(await dispatch.call({ configuredActionSubmitter: vm.submitConfiguredAction }, 'invite', {}, '邀请成员'), null)
    vm.$destroy()
  }
})

test('action table treats explicit unresolved metadata as unavailable', () => {
  const readContext = componentMethod('src/components/Table/ActionColumns.vue', 'computed', 'actionModuleMeta', [], [])
  const route = context(customer, 888)
  assert.equal(readContext.call({ moduleMeta: null, $route: { meta: route } }), null)
  assert.equal(readContext.call({ moduleMeta: undefined, $route: { meta: route } }), route)
})

const feeBinding = { fee: { component: fee, label: '合同回款' } }
const receiveCheck = { module: 'fee', action: 'receive', label: '登记回款' }

test('unresolved action remains visible but cannot authorize or run a business request', async () => {
  let dispatched = 0
  const { vm, messages } = environment(
    async () => ({}),
    ['*:*:*'],
    {},
    null,
    feeBinding,
    { receive: receiveCheck },
    {
      receive() {
        dispatched++
      }
    }
  )
  await vm.ensureModuleContexts()
  assert.deepEqual(messages, [])
  assert.equal(vm.showModuleAction('fee', 'receive'), true)
  assert.equal(vm.canModule('fee', 'receive'), false)
  assert.equal(await vm.receive(), false)
  assert.equal(dispatched, 0)
  assert.deepEqual(messages, ['登记回款暂不可用：合同回款模块未配置或已停用，请联系管理员。'])
  assert.equal(vm.moduleActionBusy.receive, false)
  vm.$destroy()
})

test('click retries a missing module and queries only the selected business dependency', async () => {
  const requests = []
  const { vm, messages } = environment(
    async selectors => {
      requests.push(selectors)
      return {}
    },
    ['*:*:*'],
    {},
    null,
    { contract: { component: contract, label: '合同列表' }, ...feeBinding }
  )
  await vm.ensureModuleContexts()
  await vm.checkModuleAction(receiveCheck)
  assert.deepEqual(requests, [[contract, fee], [fee]])
  assert.equal(messages.length, 1)
  assert.ok(messages[0].includes('登记回款'))
  assert.ok(!messages[0].includes('合同列表'))
  vm.$destroy()
})

test('metadata lookup failure is silent until click and uses a retryable specific message', async () => {
  const { vm, messages } = environment(
    async () => {
      throw new Error('offline')
    },
    ['*:*:*'],
    {},
    null,
    feeBinding
  )
  await vm.ensureModuleContexts().catch(() => {})
  assert.deepEqual(messages, [])
  assert.equal(await vm.checkModuleAction(receiveCheck), false)
  assert.deepEqual(messages, ['登记回款暂不可用：合同回款模块信息加载失败，请重试。'])
  vm.$destroy()
})

test('duplicate module configuration names the failing action and business module', async () => {
  const { vm, messages } = environment(
    async () => {
      throw Object.assign(new Error('duplicate'), { code: 409 })
    },
    ['*:*:*'],
    {},
    null,
    feeBinding
  )
  await vm.ensureModuleContexts().catch(() => {})
  await vm.checkModuleAction(receiveCheck)
  assert.deepEqual(messages, ['登记回款暂不可用：合同回款模块配置重复，请联系管理员。'])
  vm.$destroy()
})

test('known permission denial stays hidden and never runs the action', async () => {
  let dispatched = 0
  const { vm, messages } = environment(
    async () => ({ [fee]: context(fee, 7201) }),
    [],
    {},
    null,
    feeBinding,
    { receive: receiveCheck },
    {
      receive() {
        dispatched++
      }
    }
  )
  await vm.ensureModuleContexts()
  assert.equal(vm.showModuleAction('fee', 'receive'), false)
  assert.equal(await vm.receive(), false)
  assert.equal(dispatched, 0)
  assert.deepEqual(messages, ['登记回款暂不可用：你没有该操作的权限。'])
  vm.$destroy()
})

test('missing module can recover on the next click without refreshing the entire page', async () => {
  let ready = false
  let dispatched = 0
  const { vm, messages } = environment(
    async () => (ready ? { [fee]: context(fee, 7202) } : {}),
    ['module:7202:receive'],
    {},
    null,
    feeBinding,
    { receive: receiveCheck },
    {
      receive(value) {
        dispatched++
        return value
      }
    }
  )
  await vm.ensureModuleContexts()
  assert.equal(await vm.receive('first'), false)
  ready = true
  assert.equal(await vm.receive('saved'), 'saved')
  assert.equal(dispatched, 1)
  assert.equal(messages.length, 1)
  vm.$destroy()
})

test('a failing unrelated module does not block an already resolved action', async () => {
  let dispatched = 0
  let lookups = 0
  const { vm, messages } = environment(
    async () => {
      lookups++
      throw new Error('unrelated lookup fails')
    },
    ['module:7301:submit'],
    context(contract, 7301),
    null,
    { contract: { component: contract, label: '合同列表' }, ...feeBinding },
    { submit: { module: 'contract', action: 'submit', label: '提交审批' } },
    {
      submit() {
        dispatched++
        return true
      }
    }
  )
  await vm.ensureModuleContexts().catch(() => {})
  assert.equal(await vm.submit(), true)
  assert.equal(dispatched, 1)
  assert.equal(lookups, 1)
  assert.deepEqual(messages, [])
  vm.$destroy()
})

test('rapid duplicate clicks share validation and expose a loading state until completion', async () => {
  let release
  let dispatched = 0
  const { vm } = environment(
    async () =>
      await new Promise(resolve => {
        release = resolve
      }),
    ['module:7401:receive'],
    {},
    null,
    feeBinding,
    { receive: receiveCheck },
    {
      receive(value) {
        dispatched++
        return value
      }
    }
  )
  const first = vm.receive('accepted')
  const duplicate = vm.receive('duplicate')
  assert.equal(vm.moduleActionBusy.receive, true)
  await Promise.resolve()
  assert.equal(await duplicate, false)
  release({ [fee]: context(fee, 7401) })
  assert.equal(await first, 'accepted')
  assert.equal(dispatched, 1)
  assert.equal(vm.moduleActionBusy.receive, false)
  vm.$destroy()
})

test('action rejection clears the loading state and the button can retry', async () => {
  let dispatched = 0
  const { vm } = environment(
    async () => ({ [fee]: context(fee, 7402) }),
    ['module:7402:receive'],
    {},
    null,
    feeBinding,
    { receive: receiveCheck },
    {
      receive() {
        if (++dispatched === 1) throw new Error('business failed')
        return 'ok'
      }
    }
  )
  await assert.rejects(vm.receive(), /business failed/)
  assert.equal(vm.moduleActionBusy.receive, false)
  assert.equal(await vm.receive(), 'ok')
  vm.$destroy()
})

test('guard wrappers do not leak or stack across component instances', async () => {
  let checks = 0
  let calls = 0
  const options = {
    mixins: [withModuleActionGuards({ save: receiveCheck })],
    methods: {
      async checkModuleAction() {
        checks++
        return true
      },
      save(value) {
        calls++
        return value
      }
    }
  }
  const first = new Vue(options)
  const second = new Vue(options)
  assert.equal(await first.save(1), 1)
  assert.equal(await second.save(2), 2)
  assert.equal(checks, 2)
  assert.equal(calls, 2)
  first.$destroy()
  second.$destroy()
})

test('cancel and other explicitly unguarded branches do not look up modules', async () => {
  const vm = new Vue({
    mixins: [withModuleActionGuards({ close: value => (value ? receiveCheck : null) })],
    methods: {
      checkModuleAction() {
        assert.fail('cancel must not resolve module')
      },
      close(value) {
        return value
      }
    }
  })
  assert.equal(await vm.close(false), false)
  vm.$destroy()
})

test('unmounted component does not open a form after a delayed lookup', async () => {
  let release
  let dispatched = 0
  const { vm } = environment(
    async () =>
      await new Promise(resolve => {
        release = resolve
      }),
    ['*:*:*'],
    {},
    null,
    feeBinding,
    { receive: receiveCheck },
    {
      receive() {
        dispatched++
      }
    }
  )
  const result = vm.receive()
  await Promise.resolve()
  vm.$destroy()
  release({ [fee]: context(fee, 7501) })
  assert.equal(await result, false)
  assert.equal(dispatched, 0)
})

test('all declared business action checks map to existing methods and module dependencies', () => {
  const files = [
    'src/views/eos/crm/contract/modules/ContractWorkspace.vue',
    'src/views/eos/crm/contract/modules/ContractDetail.vue',
    'src/views/eos/crm/customer/modules/CustomerDetail.vue',
    'src/views/eos/crm/customer/index.vue',
    'src/views/eos/business/index.vue',
    'src/views/eos/business/modules/BusinessDetail.vue',
    'src/views/eos/crm/risk/index.vue',
    'src/views/eos/crm/contract/modules/CrmTodoDetail.vue',
    'src/views/enterprise/components/memberElement/index.vue'
  ]
  for (const file of files) {
    const script = compiler.parseComponent(read(file)).script.content
    const definition = parse(script, { sourceType: 'module', plugins: ['jsx'] }).program.body.find(node => node.type === 'ExportDefaultDeclaration').declaration
    const mixin = definition.properties.find(node => node.key.name === 'mixins').value.elements[0]
    const methods = definition.properties.find(node => node.key.name === 'methods').value.properties.map(node => node.key.name)
    const config = mixin.arguments[mixin.callee.name === 'withModuleContexts' ? 1 : 0]
    const actions = new Function('return (' + script.slice(config.start, config.end) + ')')()
    const keys = mixin.callee.name === 'withModuleContexts' ? mixin.arguments[0].properties.map(node => node.key.name) : ['members']
    for (const [name, action] of Object.entries(actions)) {
      assert.ok(methods.includes(name), file + ': ' + name)
      const args =
        name === 'startAction'
          ? ['submit']
          : name === 'confirmAction'
          ? ['revision', '创建新版本']
          : name === 'handleTabChange'
          ? ['contracts']
          : name === 'openForm' || name === 'openCustomerForm'
          ? [{}]
          : [1]
      const check = typeof action === 'function' ? action.apply({ operation: 'receipts', operationTitle: '登记回款' }, args) : action
      assert.ok(check && keys.includes(check.module), file + ': missing dependency for ' + name)
      assert.ok(check.label, file + ': missing label for ' + name)
    }
  }
})

test('async member guard waits for parent metadata propagation before dispatch', async () => {
  const check = componentMethod('src/views/enterprise/components/memberElement/index.vue', 'methods', 'checkModuleAction', [], [])
  const order = []
  const allowed = await check.call(
    {
      moduleActionGuard: async value => {
        order.push(value.label)
        return true
      },
      $nextTick: async () => {
        order.push('updated')
      }
    },
    receiveCheck
  )
  assert.equal(allowed, true)
  assert.deepEqual(order, ['登记回款', 'updated'])
})

test('permission directive exposes unresolved controls only when on-click checking is explicit', () => {
  const source = read('src/directive/permission/hasModuleAction.js')
    .replace(/^import .*$/gm, '')
    .replace('export default', 'return')
  const directive = new Function('store', 'hasModuleAction', 'getModuleActionConfiguration', source)({ getters: { permissions: [] } }, hasModuleAction, () => null)
  const el = { style: { display: '' }, childNodes: [] }
  const vnode = { context: { $route: { meta: {} } } }
  directive.inserted(el, { value: { actionCode: 'add', allowUnresolved: true } }, vnode)
  assert.equal(el.style.display, '')
  directive.componentUpdated(el, { value: { actionCode: 'add' } }, vnode)
  assert.equal(el.style.display, 'none')
  directive.componentUpdated(el, { value: { moduleId: 12, actionCode: 'add', allowUnresolved: true } }, vnode)
  assert.equal(el.style.display, 'none')
})

test('metadata request opts out of generic notifications while normal route requests do not', async () => {
  const requests = []
  const source = read('src/api/user/module.js')
    .replace(/^import .*$/gm, '')
    .replace(/export /g, '')
  const api = new Function('request', source + '\nreturn {resolveModuleContexts, getRouters}')(input => {
    requests.push(input)
    return Promise.resolve({})
  })
  await api.resolveModuleContexts([contract])
  await api.getRouters()
  assert.equal(requests[0].silentError, true)
  assert.equal(requests[1].silentError, undefined)
})

test('request interceptors suppress only opted-in errors and preserve session expiration handling', async () => {
  let responseHandler, rejectionHandler
  const notices = []
  let logouts = 0
  let reloads = 0
  let source = read('src/utils/axios/request.js').replace(/^import .*$/gm, '')
  const ast = parse(source, { sourceType: 'module' })
  const notify = ast.program.body.find(node => node.type === 'VariableDeclaration' && node.declarations[0].id.name === 'notifyError')
  source = source.slice(0, notify.start) + source.slice(notify.end)
  source = source.replace('import.meta.env.VITE_APP_BASE_API', "'/api'").replace(/^export .*$/gm, '')
  const instance = {
    interceptors: {
      request: { use() {} },
      response: {
        use(success, failure) {
          responseHandler = success
          rejectionHandler = failure
        }
      }
    }
  }
  new Function('Vue', 'axios', 'storage', 'VueAxios', 'errorCode', 'ACCESS_TOKEN', 'notifyError', 'location', source)(
    {
      prototype: {
        store: {
          dispatch: async () => {
            logouts++
          }
        }
      }
    },
    { create: () => instance },
    {},
    {},
    {},
    'token',
    value => notices.push(value),
    {
      reload() {
        reloads++
      }
    }
  )
  await assert.rejects(responseHandler({ data: { code: 404, msg: 'missing' }, config: { url: '/system/module-context', silentError: true } }), error => error.code === 404)
  await assert.rejects(rejectionHandler({ message: 'Network Error', config: { silentError: true } }))
  assert.equal(notices.length, 0)
  await assert.rejects(Promise.resolve().then(() => responseHandler({ data: { code: 404, msg: 'normal error' }, config: { url: '/normal' } })), error => error instanceof Error && error.message === 'normal error' && error.notified === true)
  assert.equal(notices.length, 1)
  await assert.rejects(responseHandler({ data: { code: 401 }, config: { url: '/system/module-context', silentError: true } }))
  await Promise.resolve()
  assert.equal(logouts, 1)
  assert.equal(reloads, 1)
})

test('customer primary data renders while related module queries are still pending', async () => {
  const load = componentMethod(
    'src/views/eos/crm/customer/modules/CustomerDetail.vue',
    'methods',
    'loadCustomer',
    ['getCustomer', 'listFollowups'],
    [async () => ({ data: { name: '主档正常', sealMerchantUsers: [{ id: 1 }] } }), async () => ({ data: [{ id: 2 }] })]
  )
  const releases = []
  const vm = { formId: 9, loading: false, loadRelatedData: () => new Promise(resolve => releases.push(resolve)) }
  const pending = load.call(vm)
  for (let i = 0; i < 8; i++) await Promise.resolve()
  assert.equal(vm.customer.name, '主档正常')
  assert.equal(vm.loading, false)
  assert.deepEqual(vm.contacts, [{ id: 1 }])
  assert.equal(releases.length, 5)
  releases.forEach(resolve => resolve())
  await pending
})

test('contract list loading does not await unrelated metadata prefetch', async () => {
  const readRoute = componentMethod('src/views/eos/crm/contract/modules/ContractWorkspace.vue', 'methods', 'readRoute', ['normalizeContractId'], [() => null])
  let loaded = 0
  const vm = {
    query: {},
    $route: { query: {} },
    $delete: (target,key)=>{delete target[key]},
    $set: (target,key,value)=>{target[key]=value},
    detailTab: 'overview',
    load() {
      loaded++
    },
    ensureModuleContexts() {
      assert.fail('list must not await metadata')
    }
  }
  await readRoute.call(vm)
  assert.equal(loaded, 1)
})

test('action table exposes unresolved actions only for explicitly guarded callers', () => {
  const visible = componentMethod(
    'src/components/Table/ActionColumns.vue',
    'computed',
    'visibleActions',
    ['store', 'hasModuleAction', 'ACTION_BY_LABEL', 'moduleActionName'],
    [{ getters: { permissions: [] } }, hasModuleAction, {}, () => assert.fail('unknown module has no configured label')]
  )
  const action = { label: '推进阶段', actionCode: 'track' }
  assert.deepEqual(visible.call({ actions: [action], actionModuleMeta: null, allowUnresolved: true }), [action])
  assert.deepEqual(visible.call({ actions: [action], actionModuleMeta: null, allowUnresolved: false }), [])
})

test('member department popover only opens after its operation check succeeds', async () => {
  let lookups = 0
  const open = componentMethod(
    'src/views/enterprise/components/memberElement/index.vue',
    'methods',
    'initAdjusDepTreeData',
    ['getTreeMenu'],
    [
      async () => {
        lookups++
        return { data: [{ id: 1 }] }
      }
    ]
  )
  let allowed = false
  const vm = new Vue({
    mixins: [withModuleActionGuards({ open: { module: 'members', action: 'transfer', label: '调整部门' } })],
    data: () => ({ adjusDepVisible: false,selectedRowKeys:[1] }),
    methods: { open, checkModuleAction: async () => allowed }
  })
  assert.equal(await vm.open(), false)
  assert.equal(vm.adjusDepVisible, false)
  assert.equal(lookups, 0)
  allowed = true
  await vm.open()
  assert.equal(vm.adjusDepVisible, true)
  assert.equal(lookups, 1)
  vm.$destroy()
})

test('action table prevents duplicate dispatch while a guarded callback is pending', async () => {
  const dispatch = componentMethod('src/components/Table/ActionColumns.vue', 'methods', 'handleCustomAction', [], [])
  let release
  let calls = 0
  const callback = () => {
    calls++
    return new Promise(resolve => {
      release = resolve
    })
  }
  const vm = { actionPending: false, record: { id: 1 } }
  const first = dispatch.call(vm, callback)
  assert.equal(vm.actionPending, true)
  await dispatch.call(vm, callback)
  assert.equal(calls, 1)
  release('ok')
  assert.equal(await first, 'ok')
  assert.equal(vm.actionPending, false)
})

const recruitmentFile = 'src/views/eos/recruitment/components/RecruitmentWorkspace.vue'
const recruitmentFields = await importSource(read('src/views/eos/recruitment/shared.js'))
const recruitmentMethod = (name, dependencies = {}) => { const scope = { ...recruitmentFields, ...dependencies }; return componentMethod(recruitmentFile, 'methods', name, Object.keys(scope), Object.values(scope)) }
const recruitmentPath = (kind, id) => '/' + kind + '/' + id

function recruitmentActionsVm(kind, showModuleAction = () => true) {
  const vm = { kind, showModuleAction }
  for (const name of ['guidance', 'canRecommendRecord', 'actionsForRecord', 'visibleActions', 'actionGroups']) vm[name] = recruitmentMethod(name).bind(vm)
  return vm
}

test('job guidance moves from demand approval to recommendation, followup and completion', () => {
  const vm = recruitmentActionsVm('jobs')
  const row = { id: 3, status: 'draft', demandStatus: 'draft', headcount: 10, hired: 0 }
  for (const [changes, next] of [
    [{}, 'demand'], [{ demandStatus: 'pending' }, 'approvalProgress'],
    [{ status: 'recruiting', demandStatus: 'approved' }, 'recommendTalent'],
    [{ status: 'recruiting', demandStatus: 'approved', recommendations: 2 }, 'pipeline'],
    [{ status: 'paused', demandStatus: 'approved' }, 'resume'],
    [{ status: 'recruiting', demandStatus: 'approved', hired: 10 }, 'completeJob']
  ]) {
    const record = { ...row, ...changes }
    assert.equal(vm.guidance(record).action, next)
    assert.equal(vm.visibleActions(record).find(action => action.primary).key, next)
  }
  for (const status of ['paused', 'closed', 'completed', 'deleted']) assert.equal(vm.canRecommendRecord({ ...row, status, demandStatus: 'approved' }), false)
})

test('cross-module recommendation needs page and add permissions and preserves the clicked job', async () => {
  const row = { id: 3, status: 'recruiting', demandStatus: 'approved', headcount: 10, hired: 0 }
  for (const permission of ['view', 'add']) {
    const vm = recruitmentActionsVm('jobs', (module, action = 'view') => module !== 'applications' || action !== permission)
    assert.ok(!vm.visibleActions(row).some(action => action.key === 'recommendTalent'))
  }
  const create = recruitmentMethod('createRecommendation')
  const routes = []
  const vm = { kind: 'jobs', detail: { id: 99 }, allowedAction: async () => true, $router: { push: route => routes.push(route) }, $message: { warning: () => {} } }
  await create.call(vm, row)
  assert.deepEqual(routes, [{ name: 'RecruitmentPipeline', query: { jobId: 3, create: '1' } }])
  await create.call(vm, { ...row, hired: 10 })
  assert.equal(routes.length, 1)
})

test('talent guidance respects recruitment locks, pending approvals and recommendable intent', () => {
  const vm = recruitmentActionsVm('talents')
  const locked = { status: 'available', canRecommend: false, recruitmentLocked: true, recommendationBlockReason: '已入职锁定' }
  assert.equal(vm.guidance(locked).action, 'pipeline')
  assert.ok(!vm.visibleActions(locked).some(action => action.key === 'recommendTalent'))
  assert.equal(vm.guidance({ status: 'available', pendingApprovalCount: 1 }).action, 'approvalProgress')
  assert.equal(vm.guidance({ status: 'uncontacted' }).action, 'contact')
  assert.equal(vm.visibleActions({ status: 'available', canRecommend: true })[0].key, 'recommendTalent')
})

test('talent contact, intent confirmation and recommendation each have a visible next entry', () => {
  const vm = recruitmentActionsVm('talents')
  const row = { id: 9, status: 'draft', canRecommend: false, recruitmentLocked: false }
  const direct = record => vm.actionGroups(record).find(group => group.key === 'main').actions
  assert.equal(vm.guidance(row).action, 'contact')
  assert(direct(row).some(action => action.key === 'status' && action.label === '设置求职意向'))
  const contacted = { ...row, lastContactTime: '2026-12-01 14:00:00' }
  assert.equal(vm.guidance(contacted).action, 'status')
  assert(direct(contacted).some(action => action.key === 'status' && action.primary))
  const available = { ...contacted, status: 'contacting', canRecommend: true }
  assert.equal(vm.guidance(available).action, 'recommendTalent')
  assert(direct(available).some(action => action.key === 'recommendTalent' && action.primary))
  const locked = { ...available, canRecommend: false, recruitmentLocked: true }
  assert.equal(vm.guidance(locked).action, 'pipeline')
  assert(!vm.visibleActions(locked).some(action => action.key === 'recommendTalent'))
  const restricted = recruitmentActionsVm('talents', (module, action) => !(module === 'talents' && action === 'status'))
  assert(!restricted.visibleActions(contacted).some(action => action.key === 'status'))
})

test('talent intent entry sends its own status permission and selected record revision', async () => {
  let form, request
  const run = recruitmentMethod('runAction', { api: async (...args) => { request = args }, recordPath: recruitmentPath })
  const vm = { kind: 'talents', detail: { id: 99, revision: 1 }, allowedAction: async permission => { assert.equal(permission, 'status'); return true }, options: {}, recordStatusOptions: () => [{ value: 'contacting', label: '沟通中' }], form: (...args) => { form = args } }
  await run.call(vm, { key: 'status', label: '设置求职意向', permission: 'status' }, { id: 9, revision: 3, status: 'draft' })
  assert.equal(form[0], '设置求职意向')
  assert.equal(form[1][0].label, '求职意向')
  assert.match(form[4], /保存联系记录不会自动调整意向/)
  await form[3]({ status: 'contacting', reason: '已联系确认本人意向' })
  assert.deepEqual(request, ['/talents/9/actions/status', 'post', { revision: 3, status: 'contacting', reason: '已联系确认本人意向' }])
})

test('feedback, Offer and entry guidance follows actual substates and missing prerequisites', () => {
  const vm = recruitmentActionsVm('applications')
  const cases = [
    [{ stage: 'recommended', feedbackStatus: 'pending', availableOperations: ['feedback'] }, 'feedback'],
    [{ stage: 'feedback', feedbackStatus: 'interested', availableOperations: ['interview'] }, 'interview'],
    [{ stage: 'feedback', feedbackStatus: 'rejected', availableOperations: ['finishRecommendation'] }, 'finishRecommendation'],
    [{ stage: 'offer', offerStatus: 'draft', availableOperations: ['offer', 'issueOffer'] }, 'issueOffer'],
    [{ stage: 'offer', offerStatus: 'issued', availableOperations: ['acceptOffer', 'rejectOffer'] }, 'acceptOffer'],
    [{ stage: 'entry', jobId: 3, availableOperations: ['entry'] }, 'linkContract'],
    [{ stage: 'entry', contractId: 4, attachments: [], availableOperations: ['entry'] }, 'evidence'],
    [{ stage: 'entry', contractId: 4, attachments: [{ id: 1 }], availableOperations: ['entry'] }, 'entry'],
    [{ stage: 'entry', contractId: 4, availableOperations: ['entryDelay'] }, 'job']
  ]
  for (const [row, expected] of cases) {
    assert.equal(vm.guidance(row).action, expected)
    assert.equal(vm.visibleActions(row).find(action => action.primary)?.key, expected)
  }
  assert.match(vm.visibleActions(cases[5][0]).find(action => action.key === 'entry').disabledReason, /合同/)
  assert.match(vm.visibleActions(cases[6][0]).find(action => action.key === 'entry').disabledReason, /凭证/)
})

test('guarantee guidance uses the server completion gate and shows remaining days in China dates', () => {
  const guide = recruitmentFields.recruitmentGuidance
  const vm = recruitmentActionsVm('applications')
  const row = { stage: 'guarantee', guaranteeStatus: 'active', guaranteeEnd: '2026-11-20', availableOperations: ['guarantee'] }
  assert.match(guide('applications', row, '2026-11-17').description, /剩余 3 天/)
  assert.ok(!vm.visibleActions(row).some(action => action.key === 'completeGuarantee'))
  const due = { ...row, availableOperations: ['guarantee', 'completeGuarantee'] }
  assert.equal(vm.visibleActions(due)[0].key, 'completeGuarantee')
  vm.showModuleAction = (_, permission) => permission !== 'guarantee'
  assert.ok(!vm.visibleActions(due).some(action => action.key === 'completeGuarantee'))
})

test('contract prerequisite opens the selected job change workflow and keeps pipeline context', async () => {
  const row = { id: 7, jobId: 3, stage: 'entry', availableOperations: ['entry'] }
  const job = { id: 3, demandStatus: 'approved', revision: 8, approvals: [] }
  const paths = [], changes = [], modules = []
  const run = recruitmentMethod('runRecordAction', { recordPath: recruitmentPath, api: async path => { paths.push(path); return { data: path === '/jobs/3' ? job : row } } })
  const vm = Object.assign(recruitmentActionsVm('applications'), { actionLoadingId: null, detail: { id: 99 }, allowedAction: async (action, module) => { modules.push([action, module]); return true }, loadOptions: async () => {}, runAction: async (...args) => changes.push(args), $message: { warning: () => {} } })
  await run.call(vm, 'linkContract', row)
  assert.deepEqual(paths, ['/applications/7', '/jobs/3'])
  assert.deepEqual(modules, [['view', 'jobs'], ['change', 'jobs']])
  assert.equal(changes[0][1], job)
  assert.equal(changes[0][2], 'jobs')
  assert.equal(vm.detail.id, 99)
  job.approvals = [{ status: 'pending' }]
  await run.call(vm, 'linkContract', row)
  assert.equal(changes.length, 1)
})

test('cached recruitment pages do not consume another pages recommendation shortcut', async () => {
  const readRoute = recruitmentMethod('readRoute')
  let loads = 0, forms = 0
  const vm = { kind: 'jobs', query: {}, $route: { meta: { component: recruitmentFields.recruitmentModules.applications.component }, query: { create: '1', jobId: '3' } }, load: async () => { loads++ }, create: async () => { forms++ } }
  await readRoute.call(vm)
  assert.equal(loads, 0)
  assert.equal(forms, 0)
  let release
  vm.$route.meta.component = recruitmentFields.recruitmentModules.jobs.component
  vm.load = () => new Promise(resolve => { release = resolve })
  const loading = readRoute.call(vm)
  vm.$route.meta.component = recruitmentFields.recruitmentModules.applications.component
  release()
  await loading
  assert.equal(forms, 0)
})

test('contract linking submits the job change configuration from a pipeline form', async () => {
  const run = recruitmentMethod('runAction', { recordPath: recruitmentPath })
  const checks = [], sent = []
  let save
  const vm = { kind: 'applications', options: {}, allowedAction: async (...args) => { checks.push(args); return true }, form: (title, fields, initial, callback) => { save = callback }, submitConfiguredAction: async (...args) => sent.push(args) }
  await run.call(vm, { key: 'change', permission: 'change', label: '关联服务合同' }, { id: 3, revision: 8 }, 'jobs')
  await save({ contractId: 4, reason: '关联已签署合同' })
  assert.deepEqual(checks, [['change', 'jobs']])
  assert.deepEqual(sent[0], ['change', { revision: 8, reason: '关联已签署合同', fields: { contractId: 4, reason: '关联已签署合同' }, entityId: 3, title: '招聘申请：change #3' }, '关联服务合同', 'jobs'])
})

test('direct lifecycle shortcuts preserve revision and require confirmation without automatic submission', async () => {
  const posts = []
  const run = recruitmentMethod('runAction', { recordPath: recruitmentPath, api: async (...args) => posts.push(args) })
  let save
  const vm = { kind: 'jobs', allowedAction: async () => true, form: (title, fields, initial, callback) => { assert.ok(fields.some(field => field.key === 'reason' && !field.required)); save = callback } }
  for (const [key, status] of [['resume', 'recruiting'], ['completeJob', 'completed']]) {
    await run.call(vm, { key, permission: 'status' }, { id: 3, revision: 8 })
    assert.equal(posts.length, key === 'resume' ? 0 : 1)
    await save({ reason: '核实后办理' })
    assert.deepEqual(posts.at(-1), ['/jobs/3/actions/status', 'post', { revision: 8, status, reason: '核实后办理' }])
  }
  vm.kind = 'applications'
  await run.call(vm, { key: 'completeGuarantee', permission: 'guarantee' }, { id: 7, revision: 9 })
  assert.equal(posts.length, 2)
  await save({ reason: '保证期履约已核实' })
  assert.deepEqual(posts.at(-1), ['/applications/7/actions/guarantee', 'post', { revision: 9, operation: 'complete', reason: '保证期履约已核实' }])
})

test('recommendation candidate selection only allows contacting and available with an inline label hint', async () => {
  const create = recruitmentMethod('create', recruitmentFields)
  let fields
  const vm = {
    kind: 'applications', query: {}, allowedAction: async () => true, loadOptions: async () => {},
    options: { users: [], jobs: [], talents: ['draft', 'uncontacted', 'contacting', 'available', 'archived'].map((status, index) => ({ id: index + 1, name: status, status })) },
    form: (_, items) => { fields = items }
  }
  await create.call(vm)
  const candidate = fields.find(item => item.key === 'talentId')
  assert.equal(candidate.type, 'select')
  assert.deepEqual(candidate.options.map(option => option.value), [3, 4])
  assert.equal(candidate.labelHint, '只允许「沟通中、可推荐」两种状态可选')
})

test('talent recommendation options enforce server availability and explain recruitment locks', () => {
  const options = recruitmentFields.talentRecommendationOptions([
    { id: 1, name: '可用', status: 'available', canRecommend: true },
    { id: 2, name: '占用', status: 'contacting', canRecommend: false, recruitmentLocked: true, recruitmentAvailabilityLabel: '招聘中锁定', recommendationBlockReason: '已有进行中流程' },
    { id: 3, name: '待刷新', status: 'available' },
    { id: 4, name: '归档', status: 'archived', canRecommend: false }
  ])
  assert.deepEqual(options.map(row => row.value), [1, 2, 3])
  assert.equal(options[0].disabled, false)
  assert.equal(options[1].disabled, true)
  assert.equal(options[1].disabledReason, '已有进行中流程')
  assert.ok(options[1].label.includes('招聘中锁定'))
  assert.equal(options[2].disabled, true)
  assert.equal(recruitmentFields.talentRecommendationOptions([{ id: 2, status: 'available' }], 2).length, 0)
})

test('talent intent cannot manually clear a recruitment lock', () => {
  const options = recruitmentMethod('recordStatusOptions').call({ kind: 'talents' }, { recruitmentLocked: true })
  for (const state of ['available', 'contacting']) {
    assert.equal(options.find(row => row.value === state).disabled, true)
    assert.ok(options.find(row => row.value === state).disabledReason.includes('不能手工'))
  }
  assert.equal(options.find(row => row.value === 'not_now').disabled, false)
})

test('completed placements expose a departure form and preserve completion context', async () => {
  const actions = recruitmentFields.applicationActions({ availableOperations: ['postGuaranteeExit'] })
  assert.equal(actions[0].permission, 'guarantee')
  assert.equal(recruitmentFields.applicationSubstate({ stage: 'exited', guaranteeStatus: 'completed' }), '保证期已结案，后续离职')
  const requests = []
  const run = recruitmentMethod('runAction', { recordPath: recruitmentPath, api: async (...args) => requests.push(args) })
  let fields; let save; let hint
  await run.call({ kind: 'applications', allowedAction: async () => true, form: (_, items, initial, callback, message) => { fields = items; save = callback; hint = message } }, actions[0], { id: 7, revision: 3 })
  assert.deepEqual(fields.map(item => item.key), ['exitDate', 'reason'])
  assert.ok(hint.includes('保留已完成'))
  await save({ exitDate: '2026-11-04', reason: '实际离职' })
  assert.deepEqual(requests, [['/applications/7/actions/guarantee', 'post', { revision: 3, operation: 'exit', exitDate: '2026-11-04', reason: '实际离职' }]])
})

test('locked talent detail explains rejection before opening a recommendation', async () => {
  const warnings = []; const routes = []
  const create = recruitmentMethod('createRecommendation')
  const vm = { kind: 'talents', detail: { id: 9, canRecommend: false, recommendationBlockReason: '候选人已入职' },$route:{query:{}}, allowedAction: async () => true, $message: { warning: value => warnings.push(value) }, $router: { push: value => routes.push(value) } }
  await create.call(vm)
  assert.deepEqual(warnings, ['候选人已入职'])
  assert.equal(routes.length, 0)
  vm.detail.canRecommend = true
  await create.call(vm)
  assert.deepEqual(routes, [{ name: 'RecruitmentPipeline', query: { talentId: 9, create: '1' } }])
})

test('job status choices retain the Chinese draft label and enforce demand and vacancy rules', () => {
  const options = recruitmentMethod('recordStatusOptions', recruitmentFields)
  const vm = { kind: 'jobs' }
  let rows = options.call(vm, { demandStatus: 'draft', headcount: 1, hired: 0 })
  assert.equal(rows.find(row => row.value === 'draft').label, '待启动')
  assert.equal(rows.find(row => row.value === 'draft').disabled, false)
  assert.equal(rows.find(row => row.value === 'recruiting').disabled, true)
  rows = options.call(vm, { demandStatus: 'approved', headcount: 1, hired: 0 })
  assert.equal(rows.find(row => row.value === 'draft').disabled, true)
  assert.equal(rows.find(row => row.value === 'recruiting').disabled, false)
  assert.equal(rows.find(row => row.value === 'completed').disabled, true)
  rows = options.call(vm, { demandStatus: 'approved', headcount: 1, hired: 1 })
  assert.equal(rows.find(row => row.value === 'recruiting').disabled, true)
  assert.equal(rows.find(row => row.value === 'completed').disabled, false)
  assert.ok(!options.call({ kind: 'talents' }, {}).some(row => ['draft', 'merged'].includes(row.value)))
})

test('job status form displays the current draft value using its Chinese option', async () => {
  const run = recruitmentMethod('runAction', { ...recruitmentFields, recordPath: recruitmentPath })
  const options = recruitmentMethod('recordStatusOptions', recruitmentFields)
  let fields; let initial
  const vm = { kind: 'jobs', allowedAction: async () => true, recordStatusOptions: d => options.call(vm, d), form: (_, f, data) => { fields = f; initial = data } }
  await run.call(vm, { key: 'status', permission: 'status', label: '变更职位状态' }, { id: 2, status: 'draft', demandStatus: 'draft', headcount: 1, hired: 0 })
  assert.equal(initial.status, 'draft')
  assert.equal(fields[0].options.find(row => row.value === initial.status).label, '待启动')
})

test('creating a recommendation saves once and immediately exposes feedback instead of draft submission', async () => {
  const requests = []
  const create = recruitmentMethod('create', { ...recruitmentFields, api: async (...args) => { requests.push(args); return { data: { stage: 'recommended' } } } })
  let save; let hint; let submit
  const vm = { kind: 'applications', query: {}, options: { users: [], jobs: [], talents: [] }, allowedAction: async () => true, loadOptions: async () => {}, form: (_, fields, initial, callback, message, button) => { save = callback; hint = message; submit = button } }
  await create.call(vm)
  assert.equal(submit, '创建推荐')
  assert.ok(hint.includes('直接进入“已推荐”'))
  const body = { jobId: 2, talentId: 3, consultantId: 1, recommendation: '匹配' }
  assert.equal((await save(body)).data.stage, 'recommended')
  assert.deepEqual(requests, [['/applications', 'post', body]])
  assert.ok(!Object.hasOwn(recruitmentFields.stages, 'draft'))
  const actions = recruitmentMethod('actionsForRecord')
  const keys = actions.call({ kind: 'applications', showModuleAction: () => true }, { stage: 'recommended', availableOperations: ['feedback', 'withdrawRecommendation'] }).map(action => action.key)
  assert.ok(keys.includes('feedback') && keys.includes('withdrawRecommendation'))
  assert.ok(!keys.includes('recommend'))
})

test('recruitment menus follow record state and permissions in all three modules', () => {
  const actions = recruitmentMethod('actionsForRecord')
  const vm = { kind: 'jobs', showModuleAction: (_, permission) => permission !== 'assign' }
  let keys = actions.call(vm, { status: 'draft', demandStatus: 'draft' }).map(action => action.key)
  assert.ok(keys.includes('demand') && keys.includes('remove') && keys.includes('copy'))
  assert.ok(!keys.includes('change') && !keys.includes('assign'))
  keys = actions.call(vm, { demandStatus: 'approved' }).map(action => action.key)
  assert.ok(keys.includes('change') && !keys.includes('demand') && !keys.includes('remove'))
  vm.kind = 'talents'
  keys = actions.call(vm, { status: 'available', approvals: [{ status: 'pending' }] }).map(action => action.key)
  assert.ok(keys.includes('withdraw') && !keys.includes('copy') && !keys.includes('edit'))
  vm.kind = 'applications'
  keys = actions.call(vm, { stage: 'offer', offerStatus: 'issued', availableOperations: ['acceptOffer', 'rejectOffer', 'withdrawOffer'] }).map(action => action.key)
  assert.ok(keys.includes('acceptOffer') && keys.includes('rejectOffer'))
  assert.ok(!keys.includes('issueOffer') && !keys.includes('remove') && !keys.includes('copy'))
})

test('interview menus only appear for interested feedback in an eligible stage', () => {
  const actions = recruitmentMethod('actionsForRecord')
  const vm = { kind: 'applications', showModuleAction: () => true }
  for (const stage of ['recommended', 'feedback', 'interview', 'offer']) {
    for (const feedbackStatus of [undefined, 'pending', 'need_info', 'rejected', 'interested']) {
      const eligible = ['feedback', 'interview'].includes(stage) && feedbackStatus === 'interested'
      const keys = actions.call(vm, { stage, feedbackStatus, availableOperations: eligible ? ['interview'] : [] }).map(action => action.key)
      assert.equal(keys.includes('interview'), ['feedback', 'interview'].includes(stage) && feedbackStatus === 'interested')
    }
  }
  assert.ok(!actions.call({ ...vm, showModuleAction: (_, permission) => permission !== 'interview' }, { stage: 'feedback', feedbackStatus: 'interested', availableOperations: ['interview'] }).some(action => action.key === 'interview'))
})

test('pipeline substates use the current stage and context specific Chinese labels', () => {
  const substate = recruitmentFields.applicationSubstate
  for (const [feedbackStatus, expected] of Object.entries(recruitmentFields.feedbackStates)) assert.equal(substate({ stage: 'feedback', feedbackStatus }), expected)
  assert.equal(substate({ stage: 'recommended', feedbackStatus: 'pending' }), '待反馈')
  assert.equal(substate({ stage: 'offer', offerStatus: 'draft', feedbackStatus: 'interested' }), 'Offer草稿')
  assert.equal(substate({ stage: 'entry', offerStatus: 'accepted' }), '已接受')
  assert.equal(substate({ stage: 'guarantee', guaranteeStatus: 'active' }), '保证期中')
  assert.equal(substate({ stage: 'completed', guaranteeStatus: 'completed' }), '期满结案')
  assert.equal(substate({ stage: 'exited', guaranteeStatus: 'replacement' }), '替换处理中')
  assert.equal(substate({ stage: 'interview', interviewStatus: 'scheduled', feedbackStatus: 'interested' }), '待面试')
  assert.equal(substate({ stage: 'interview', interviewStatus: 'completed', interviewResult: 'pass' }), '面试通过')
  assert.equal(substate({ stage: 'interview', interviewStatus: 'completed', interviewResult: 'pending' }), '结果待定')
  assert.equal(substate({ stage: 'rejected', interviewResult: 'fail' }), '面试未通过')
  assert.equal(substate({ stage: 'withdrawn', feedbackStatus: 'interested' }), '')
  assert.equal(substate({ stage: 'feedback' }), '')
  const display = recruitmentMethod('displayValue', recruitmentFields)
  assert.equal(display.call({}, 'feedbackStatus', 'pending'), '待反馈')
  assert.equal(display.call({}, 'feedbackStatus', 'rejected'), '不合适')
  assert.equal(display.call({}, 'offerStatus', 'draft'), 'Offer草稿')
})

test('interview dispatch rechecks feedback after the row menu was opened', async () => {
  const actions = recruitmentMethod('actionsForRecord')
  const latest = { id: 2, stage: 'feedback', feedbackStatus: 'pending', revision: 5 }
  const run = recruitmentMethod('runRecordAction', { recordPath: recruitmentPath, api: async () => ({ data: latest }) })
  const warnings = []; let dispatched = false
  const vm = { kind: 'applications', actionLoadingId: null, showModuleAction: () => true, visibleActions: d => actions.call(vm, d), loadOptions: async () => {}, runAction: async () => { dispatched = true }, $message: { warning: message => warnings.push(message) } }
  await run.call(vm, 'interview', { id: 2, stage: 'feedback', feedbackStatus: 'interested' })
  assert.equal(dispatched, false)
  assert.equal(warnings.length, 1)
})


test('recruitment direct actions ignore duplicate clicks while rechecking the current record', async () => {
  let release; let requests = 0
  const run = recruitmentMethod('runRecordAction', { api: () => { requests++; return new Promise(resolve => { release = resolve }) }, recordPath: recruitmentPath })
  const calls = []
  const vm = { kind: 'jobs', actionLoadingId: null, visibleActions: () => [{ key: 'demand' }], loadOptions: async () => {}, runAction: async (action, row) => calls.push(row.id) }
  const first = run.call(vm, 'demand', { id: 1 })
  await run.call(vm, 'demand', { id: 1 })
  assert.equal(requests, 1)
  release({ data: { id: 1, revision: 4 } })
  await first
  assert.deepEqual(calls, [1])
  assert.equal(vm.actionLoadingId, null)
})

test('recruitment row actions recheck current state and never use an unrelated open detail', async () => {
  let latest = { id: 2, demandStatus: 'draft', revision: 4 }
  const execute = recruitmentMethod('runRecordAction', { api: async path => { assert.equal(path, '/jobs/2'); return { data: latest } }, recordPath: recruitmentPath })
  const actions = recruitmentMethod('actionsForRecord')
  const calls = []; const warnings = []
  const vm = { kind: 'jobs', detail: { id: 1 }, actionLoadingId: null, showModuleAction: () => true, visibleActions: d => actions.call(vm, d), loadOptions: async () => {}, runAction: async (action, d) => calls.push([action.key, d]), $message: { warning: message => warnings.push(message) } }
  await execute.call(vm, 'demand', { id: 2 })
  assert.equal(calls[0][1], latest)
  assert.equal(vm.detail.id, 1)
  assert.equal(vm.actionLoadingId, null)
  latest = { id: 2, demandStatus: 'approved', revision: 5 }
  await execute.call(vm, 'demand', { id: 2 })
  assert.equal(calls.length, 1)
  assert.equal(warnings.length, 1)
})

test('approval rejection accepts empty comments only when the server marks them optional', async () => {
  const reject = componentMethod('src/components/Activiti/ViewVerify/index.vue', 'methods', 'handleRejectTask', ['rejectTask'], [() => {}])
  const requests = [], errors = []
  const vm = {
    todoItem: { taskId: 'task', instanceId: 'instance', rejectionCommentRequired: false }, comment: '',
    isEmpty: value => !value || !value.trim(),
    $message: { error: message => errors.push(message), success: () => {} }, $emit: () => {},
    submitDecision: async (data, pass) => requests.push({ data, pass })
  }
  await reject.call(vm)
  assert.equal(requests.length, 1)
  assert.equal(requests[0].pass, false)
  assert.equal(requests[0].data.comment, '')
  for (const setting of [true, undefined]) {
    vm.todoItem.rejectionCommentRequired = setting
    await reject.call(vm)
  }
  assert.equal(requests.length, 1)
  assert.equal(errors.length, 2)
})

test('recruitment narrative fields are optional while identities and business results remain required', async () => {
  const fields = recruitmentFields.jobFields({ users: [], customers: [] })
  assert.ok(!fields.find(f => f.key === 'requirements').required)
  assert.ok(!recruitmentFields.reasonField.required)
  for (const key of ['title', 'customerId', 'ownerUserId', 'headcount']) assert.equal(fields.find(f => f.key === key).required, true)
  const run = recruitmentMethod('runAction', { ...recruitmentFields, recordPath: recruitmentPath })
  let shown
  const vm = { kind: 'talents', options: { users: [] }, allowedAction: async () => true, form: (_, fields) => { shown = fields } }
  await run.call(vm, { key: 'task', permission: 'assign', label: '分配跟进任务' }, { id: 2, revision: 0 })
  assert.ok(!shown.find(f => f.key === 'title').required)
  assert.equal(shown.find(f => f.key === 'ownerUserId').required, true)
  assert.equal(shown.find(f => f.key === 'dueDate').required, true)
})

test('recruitment offer entry and guarantee use attachments and revisions from the selected row', async () => {
  const requests = []
  const run = recruitmentMethod('runAction', { ...recruitmentFields, recordPath: recruitmentPath, api: async (...args) => requests.push(args) })
  const attachment = recruitmentMethod('attachmentField', recruitmentFields)
  const selected = { id: 2, revision: 7, attachments: [{ id: 21, originalName: 'current.pdf' }], guaranteeTerms: [{ key: 'term', title: '合同', guaranteeDays: 30 }] }
  let fields; let save
  const vm = { kind: 'applications', detail: { id: 1, attachments: [{ id: 11 }] }, allowedAction: async () => true, followupFields: () => [], guaranteeOptions: () => [], attachmentField: (required, d) => attachment.call(vm, required, d), form: (_, f, initial, callback) => { fields = f; save = callback } }
  for (const key of ['offer', 'entry', 'guarantee']) {
    await run.call(vm, { key, permission: key, label: key }, selected)
    assert.deepEqual(fields.find(f => f.key === 'attachmentId').options, [{ value: 21, label: 'current.pdf' }])
    await save({ reason: 'test' })
    assert.equal(requests.at(-1)[0], '/applications/2/actions/' + key)
    assert.equal(requests.at(-1)[2].revision, 7)
  }
})

test('recruitment interview replacement and deletion keep the selected row context', async () => {
  const run = recruitmentMethod('runAction', { ...recruitmentFields, recordPath: recruitmentPath })
  const selected = { id: 2 }; const calls = []
  const vm = { kind: 'applications', detail: { id: 1 }, allowedAction: async () => true, editInterview: (_, d) => calls.push(d), createReplacement: d => calls.push(d), remove: id => calls.push(id) }
  for (const key of ['interview', 'replacement', 'remove']) await run.call(vm, { key, permission: key }, selected)
  assert.deepEqual(calls, [selected, selected, 2])
})

test('unsuitable feedback only exposes correction and explicit finish without a generic exception action', () => {
  const actions = recruitmentMethod('actionsForRecord')
  const vm = { kind: 'applications', showModuleAction: () => true }
  const row = { stage: 'feedback', feedbackStatus: 'rejected', availableOperations: ['feedback', 'finishRecommendation'] }
  assert.deepEqual(actions.call(vm, row).map(action => [action.key, action.label]), [['feedback', '更新反馈'], ['finishRecommendation', '结束本次推荐']])
  assert.equal(recruitmentFields.applicationSubstate({ stage: 'ended' }), '已确认不再推进')
})


test('stage corrections and exceptions stay in more while the current next step remains direct', () => {
  const vm = recruitmentActionsVm('applications')
  const row = { id: 7, stage: 'interview', availableOperations: ['interviewResult', 'feedback', 'candidateWithdraw', 'customerCancel'] }
  const keys = vm.actionGroups(row).flatMap(group => group.actions.map(action => action.key))
  for (const key of ['interviewResult', 'feedback', 'candidateWithdraw', 'customerCancel']) assert.ok(keys.includes(key))
  const groups = vm.actionGroups(row)
  assert.ok(groups.find(group => group.key === 'main').actions.some(action => action.key === 'interviewResult'))
  for (const key of ['feedback', 'candidateWithdraw', 'customerCancel']) assert.ok(groups.find(group => group.key === 'more').actions.some(action => action.key === key))
  assert.equal(vm.visibleActions(row).find(action => action.key === 'interviewResult').primary, true)
  for (const stage of ['ended', 'rejected', 'completed']) assert.deepEqual(vm.visibleActions({ stage, availableOperations: [] }).map(action => action.key), ['detail'])
  assert.ok(vm.visibleActions({ stage: 'ended', availableOperations: ['followupManage'] }).some(action => action.key === 'followupManage'))
})

test('recruitment rows show at most next step, one common action and detail with settings in more', () => {
  const jobs = recruitmentActionsVm('jobs')
  const row = { status: 'recruiting', demandStatus: 'approved', headcount: 10, hired: 0, recommendations: 0 }
  const groups = jobs.actionGroups(row)
  assert.deepEqual(groups[0].actions.map(action => action.key), ['recommendTalent', 'pipeline', 'detail'])
  for (const key of ['change', 'assign', 'status', 'warning', 'copy']) assert.ok(groups[1].actions.some(action => action.key === key))
  const applications = recruitmentActionsVm('applications')
  const interview = { stage: 'interview', interviewStatus: 'completed', interviewResult: 'pass', availableOperations: ['feedback', 'interview', 'offer', 'candidateWithdraw', 'customerCancel'] }
  const appGroups = applications.actionGroups(interview)
  assert.equal(appGroups[0].actions[0].key, 'offer')
  assert.ok(appGroups[0].actions.length <= 3)
  for (const key of ['interview', 'candidateWithdraw', 'customerCancel']) assert.ok(appGroups[1].actions.some(action => action.key === key))
  jobs.showModuleAction = (_, permission) => permission !== 'assign'
  assert.ok(!jobs.actionGroups(row).flatMap(group => group.actions).some(action => action.key === 'assign'))
})

test('replacement creation checks both guarantee and add permissions', () => {
  const actions = recruitmentMethod('actionsForRecord')
  const row = { stage: 'exited', availableOperations: ['replacement', 'replacementManage'] }
  for (const denied of ['add', 'guarantee']) {
    const result = actions.call({ kind: 'applications', showModuleAction: (_, permission) => permission !== denied }, row)
    assert.ok(!result.some(action => action.key === 'replacement'))
  }
  assert.ok(actions.call({ kind: 'applications', showModuleAction: () => true }, row).some(action => action.key === 'replacement'))
})

test('guarantee completion is selectable only after the backend permits it', () => {
  const options = recruitmentMethod('guaranteeOptions')
  const active = ['guaranteeExit', 'guaranteeReplacement', 'guaranteeRefund']
  assert.deepEqual(options.call({}, { availableOperations: active }).map(option => option.value), ['exit', 'replacement', 'refund'])
  assert.equal(options.call({}, { availableOperations: [...active, 'completeGuarantee'] })[0].value, 'complete')
  assert.deepEqual(options.call({}, { availableOperations: [] }), [])
})

test('finish recommendation accepts an optional reason and posts the selected revision without creating a followup', async () => {
  const requests = []; let fields; let initial; let save; let text
  const run = recruitmentMethod('runAction', { recordPath: recruitmentPath, api: async (...args) => requests.push(args) })
  const vm = { kind: 'applications', allowedAction: async () => true, form: (_, f, data, callback, hint, submit) => { fields = f; initial = data; save = callback; text = submit } }
  await run.call(vm, { key: 'finishRecommendation', permission: 'exception' }, { id: 8, revision: 6 })
  assert.deepEqual(fields.map(field => field.key), ['reason'])
  assert.ok(!fields[0].required)
  assert.equal(initial.reason, '')
  assert.equal(text, '确认结束')
  await save({ reason: '客户确认不再推进' })
  assert.deepEqual(requests, [['/applications/8/actions/exception', 'post', { revision: 6, operation: 'finish', reason: '客户确认不再推进' }]])
})

test('specific business entries send the correct type and preserve boolean followup defaults', async () => {
  const requests = []; let initial; let save; let fields
  const run = recruitmentMethod('runAction', { recordPath: recruitmentPath, api: async (...args) => requests.push(args) })
  const followups = recruitmentMethod('followupFields')
  const vm = { kind: 'applications', options: { users: [{ id: 1, name: '负责人' }] }, allowedAction: async () => true, form: (_, f, data, callback) => { fields = f; initial = data; save = callback } }
  vm.followupFields = () => followups.call(vm)
  for (const [key, type, required] of [['candidateWithdraw', 'candidate_withdraw', false], ['customerCancel', 'customer_cancel', false], ['entryDelay', 'entry_delay', true]]) {
    await run.call(vm, { key, permission: 'exception', label: key }, { id: 9, revision: 4, consultantId: 1 })
    assert.equal(initial.followupRequired, required)
    assert.equal(fields.find(field => field.key === 'followupRequired').type, 'boolean')
    await save({ reason: '具体业务原因', followupRequired: initial.followupRequired })
    assert.deepEqual(requests.at(-1), ['/applications/9/actions/exception', 'post', { revision: 4, operation: 'create', type, reason: '具体业务原因', followupRequired: required }])
  }
})

test('management entries open the selected record on the correct detail tab', async () => {
  const run = recruitmentMethod('runAction', { recordPath: recruitmentPath })
  const opened = []
  const vm = { kind: 'applications', allowedAction: async () => true, openDetail: async id => opened.push(id) }
  for (const [key, tab] of [['replacementManage', 'guarantee'], ['followupManage', 'exceptions']]) {
    await run.call(vm, { key, permission: 'interview' }, { id: 12 })
    assert.equal(opened.at(-1), 12)
    assert.equal(vm.detailTab, tab)
  }
})

test('draft offer cancellation does not request a followup but issued offer withdrawal does', async () => {
  const run = recruitmentMethod('runAction', { recordPath: recruitmentPath })
  let fields
  const vm = { kind: 'applications', allowedAction: async () => true, followupFields: () => [{ key: 'followupRequired' }], form: (_, f) => { fields = f } }
  await run.call(vm, { key: 'withdrawOffer', permission: 'offer' }, { id: 1, offerStatus: 'draft' })
  assert.ok(!fields.some(field => field.key === 'followupRequired'))
  await run.call(vm, { key: 'withdrawOffer', permission: 'offer' }, { id: 1, offerStatus: 'issued' })
  assert.ok(fields.some(field => field.key === 'followupRequired'))
})


test('interview next actions distinguish scheduled, pending result, passed and cancelled rounds', () => {
  const vm = recruitmentActionsVm('applications')
  let row = { stage: 'interview', interviewStatus: 'scheduled', availableOperations: ['interviewResult'] }
  assert.equal(vm.visibleActions(row)[0].label, '登记面试结果')
  row = { ...row, interviewStatus: 'completed', interviewResult: 'pending' }
  assert.equal(vm.visibleActions(row)[0].label, '补充面试结果')
  row = { ...row, interviewResult: 'pass', availableOperations: ['interview', 'offer'] }
  assert.equal(vm.visibleActions(row)[0].key, 'offer')
  assert.ok(vm.visibleActions(row).some(action => action.key === 'interview'))
  row = { ...row, interviewStatus: 'cancelled', availableOperations: ['interview'] }
  assert.equal(vm.visibleActions(row)[0].label, '安排面试')
  assert.ok(!recruitmentFields.applicationActions({ availableOperations: ['interviewManage'] }).length)
})


test('direct result entry respects interview permissions and server operation availability', () => {
  const vm = recruitmentActionsVm('applications')
  const row = { stage: 'interview', availableOperations: ['interviewResult'] }
  assert.ok(vm.visibleActions(row).some(action => action.key === 'interviewResult'))
  vm.showModuleAction = (_, permission) => permission !== 'interview'
  assert.ok(!vm.visibleActions(row).some(action => action.key === 'interviewResult'))
  vm.showModuleAction = () => true
  assert.ok(!vm.visibleActions({ stage: 'interview', availableOperations: ['offer'] }).some(action => action.key === 'interviewResult'))
})

test('direct interview result selects an actionable round from the selected row without opening detail', async () => {
  const run = recruitmentMethod('runAction', { recordPath: recruitmentPath })
  const pending = { id: 11, status: 'completed', result: 'pending', availableOperations: ['result'] }
  const row = { id: 2, revision: 8, interviews: [{ id: 10, status: 'cancelled', availableOperations: [] }, pending, { id: 12, status: 'completed', result: 'pass', availableOperations: [] }] }
  const calls = []
  const vm = { kind: 'applications', detail: { id: 99 }, allowedAction: async () => true, interviewOperation: (...args) => calls.push(args) }
  await run.call(vm, { key: 'interviewResult', permission: 'interview' }, row)
  assert.deepEqual(calls, [[pending, 'result', row]])
  assert.equal(vm.detail.id, 99)
  const warnings = []
  vm.$message = { warning: message => warnings.push(message) }
  await run.call(vm, { key: 'interviewResult', permission: 'interview' }, { id: 3, interviews: [] })
  assert.equal(calls.length, 1)
  assert.equal(warnings.length, 1)
})

test('direct interview result posts the selected application revision and keeps result choices', async () => {
  const requests = []; let save; let fields; let title; let hint
  const operate = recruitmentMethod('interviewOperation', { recordPath: recruitmentPath, api: async (...args) => requests.push(args) })
  const vm = { detail: { id: 99, revision: 1 }, allowedAction: async () => true, form: (name, f, initial, callback, message) => { title = name; fields = f; save = callback; hint = message } }
  await operate.call(vm, { id: 17 }, 'result', { id: 4, revision: 9 })
  assert.equal(title, '登记面试结果')
  assert.deepEqual(fields[0].options.map(option => option.value), ['pass', 'fail', 'pending'])
  assert.equal(fields[0].required, true)
  assert.ok(!fields[1].required)
  assert.ok(hint.includes('通过后可继续创建Offer'))
  await save({ result: 'pass', reason: '符合要求' })
  assert.deepEqual(requests, [['/applications/4/interviews/17', 'put', { result: 'pass', reason: '符合要求', revision: 9, operation: 'result' }]])
})
