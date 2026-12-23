import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import { createRequire } from 'node:module'
import { createDeletionBatcher } from '../src/utils/businessDeletionBatch.js'
const require = createRequire(import.meta.url), compiler = require('vue-template-compiler'), Vue = require('vue')

test('capabilities coalesce duplicate rows and resolve every listener', async () => {
  let flush, calls = []
  const capability = createDeletionBatcher(async rows => { calls.push(rows); return { 'job:7': { allowed: true } } }, fn => { flush = fn })
  const first = capability('job', 7), duplicate = capability('job', 7), other = capability('salary', 7)
  await flush()
  assert.deepEqual(calls, [[{kind:'job',id:7},{kind:'salary',id:7}]])
  assert.deepEqual(await first, {allowed:true}); assert.deepEqual(await duplicate, {allowed:true}); assert.deepEqual(await other, {allowed:false})
})

test('capabilities split at the server limit and refresh between batches', async () => {
  let flush, sizes = [], allowed = false
  const capability = createDeletionBatcher(async rows => { sizes.push(rows.length); return Object.fromEntries(rows.map(r => [`${r.kind}:${r.id}`, {allowed}])) }, fn => { flush = fn })
  const pending = Array.from({length:205}, (_,id) => capability('job',id+1))
  await flush(); assert.equal((await Promise.all(pending)).every(r => r.allowed === false),true)
  allowed = true; const next = capability('job',1); await flush(); assert.equal((await next).allowed,true); assert.deepEqual(sizes,[200,5,1])
})

test('failed batch rejects all waiters and does not poison later checks', async () => {
  let flush, fail = true
  const capability = createDeletionBatcher(async () => { if (fail) throw new Error('network'); return {} }, fn => {flush=fn})
  const one = capability('job',1), two = capability('job',1), results = Promise.allSettled([one,two]); await flush()
  assert.deepEqual((await results).map(r => r.status),['rejected','rejected'])
  fail=false; const later=capability('job',1); await flush(); assert.deepEqual(await later,{allowed:false})
})

const source = compiler.parseComponent(fs.readFileSync(new URL('../src/components/BusinessRecordDelete.vue',import.meta.url),'utf8'))
function instance(preview, remove) {
  const options = new Function('deletionCapability','deletionPreview','deleteBusinessRecord',source.script.content.replace(/^import .*$/gm,'').replace('export default','return'))(async()=>({allowed:true}),preview,remove)
  const vm = new Vue({...options,propsData:{kind:'job',record:{id:7,status:'draft',revision:1}}})
  vm.$message={success(){},error(){}}; vm.$antdconfirm=dialog=>{vm.dialog=dialog}; return vm
}

test('delete waits for preview and explicit confirmation and emits its original identity', async () => {
  let removals=[]
  const vm=instance(async()=>({data:{mode:'logical',version:'v1',references:[{label:'招聘流程',count:2}]}}),async(...args)=>{removals.push(args)})
  let changed; vm.$on('deleted',v=>{changed=v}); await vm.preview()
  assert.equal(removals.length,0); assert.match(vm.dialog.content,/招聘流程/); await vm.dialog.onOk()
  assert.equal(removals.length,1); assert.equal(removals[0][0],'job'); assert.equal(removals[0][1],7); assert.deepEqual(changed,{id:7,kind:'job',mode:'logical'}); vm.$destroy()
})

test('confirmation cannot delete a different row after a list refresh', async () => {
  let removed=false
  const vm=instance(async()=>({data:{mode:'physical',version:'v1'}}),async()=>{removed=true})
  await vm.preview(); vm.record={id:8,status:'draft',revision:1}
  await assert.rejects(vm.dialog.onOk(),/记录已变化/); assert.equal(removed,false); vm.$destroy()
})

test('failed preview never opens a delete confirmation', async () => {
  const vm=instance(async()=>{throw new Error('业务已锁定')},async()=>assert.fail('must not delete'))
  await vm.preview(); assert.equal(vm.dialog,undefined); assert.equal(vm.busy,false); vm.$destroy()
})

test('every changed business template compiles', () => {
  const pages=['src/components/BusinessRecordDelete.vue','src/views/eos/crm/contract/modules/ContractWorkspace.vue','src/views/eos/recruitment/components/RecruitmentWorkspace.vue','src/views/enterprise/hr/changes.vue','src/views/enterprise/hr/employees.vue','src/views/enterprise/hr/AttendanceWorkspace.vue','src/views/enterprise/hr/PayrollWorkspace.vue','src/views/eos/crm/finance/modules/FinanceRecords.vue','src/views/eos/crm/finance/modules/FinanceLedger.vue','src/views/eos/crm/finance/modules/FinanceCollections.vue','src/views/eos/crm/finance/statements.vue','src/views/eos/crm/finance/commission.vue','src/views/eos/delivery/components/ProjectMonthlyPayroll.vue','src/views/eos/delivery/space/modules/LegacyProjectForms.vue','src/views/eos/delivery/components/ProjectWorkforce.vue']
  for(const page of pages) {const parsed=compiler.parseComponent(fs.readFileSync(new URL('../'+page,import.meta.url),'utf8'));assert.deepEqual(compiler.compile(parsed.template.content).errors,[],page)}
})
