import assert from 'node:assert/strict'
import fs from 'node:fs'
import { createRequire } from 'node:module'
import test from 'node:test'
import compiler from 'vue-template-compiler'
import dayjs from 'dayjs'
import { projectStatuses, statusInfo, formatTime } from '../../src/views/eos/delivery/shared.js'

const Vue=createRequire(import.meta.url)('vue')
const root=new URL('../../',import.meta.url)
const read=f=>fs.readFileSync(new URL(f,root),'utf8')
const source=compiler.parseComponent(read('src/views/eos/components/PersonalDashboard.vue'))
function vm(deps={}) {
  const factory=new Function('dayjs','getPersonalDashboard','getPersonalProject','projectStatuses','statusInfo','formatTime',source.script.content.replace(/^import .*$/gm,'').replace('export default','return'))
  const options=factory(dayjs,deps.list || (async()=>({data:{rows:[],summary:{},total:0}})),deps.detail || (async()=>({data:{id:1,charges:[]}})),projectStatuses,statusInfo,formatTime)
  return new Vue({...options,created:undefined,propsData:{perspective:deps.perspective || 'customer'},mocks:{}})
}
const deferred=()=>{let resolve,reject;const promise=new Promise((ok,no)=>{resolve=ok;reject=no});return {promise,resolve,reject}}

test('both personal entry pages and the shared board compile with Vue 2',()=>{
  for(const file of ['src/views/eos/components/PersonalDashboard.vue','src/views/eos/crm/myDashboard/index.vue','src/views/eos/delivery/myDashboard/index.vue'])assert.deepEqual(compiler.compile(compiler.parseComponent(read(file)).template.content).errors,[],file)
})
test('late responses cannot overwrite a newer query or restore an older profit grant',async()=>{
  const first=deferred(),second=deferred();let n=0
  const board=vm({list:()=>++n===1?first.promise:second.promise})
  const old=board.refresh(),next=board.refresh()
  second.resolve({data:{canViewProfit:false,summary:{projectCount:1},rows:[{id:2}],total:1}});await next
  first.resolve({data:{canViewProfit:true,summary:{grossMargin:90000},rows:[{id:1}],total:99}});await old
  assert.equal(board.canViewProfit,false);assert.equal(board.rows[0].id,2);assert.equal(board.total,1);assert.equal(board.summary.grossMargin,undefined);board.$destroy()
})
test('stale project detail cannot replace the currently selected project',async()=>{
  const one=deferred(),two=deferred();const board=vm({detail:(_,id)=>id===1?one.promise:two.promise})
  const old=board.openDetail({id:1}),next=board.openDetail({id:2})
  two.resolve({data:{id:2,charges:[]}});await next;one.resolve({data:{id:1,charges:[]}});await old
  assert.equal(board.detail.id,2);board.$destroy()
})
test('ungranted profit is excluded from columns/cards and failed loads clear displayed amounts',async()=>{
  const board=vm({list:async()=>{throw new Error('看板无权限')}})
  assert(!board.cards.some(c=>c.key==='grossMargin'));assert(!board.columns.some(c=>c.key==='profit'))
  board.canViewProfit=true;board.summary={grossMargin:12345};board.rows=[{id:1}];board.total=1
  await board.refresh();assert.equal(board.canViewProfit,false);assert.deepEqual({...board.summary},{});assert.equal(board.rows.length,0);assert.equal(board.error,'看板无权限');board.$destroy()
})
test('month controls send months rather than project creation dates and reset restores cumulative scope',async()=>{
  const calls=[];const board=vm({list:async(_,query)=>{calls.push(query);return {data:{}}}})
  board.period='month';board.changePeriod();await Vue.nextTick();assert.match(calls.at(-1).startMonth,/^\d{4}-\d{2}$/);assert.equal(calls.at(-1).startDate,undefined)
  board.query.role='manager';board.reset();await Vue.nextTick();assert.equal(board.period,'all');assert.equal(calls.at(-1).startMonth,undefined);assert.equal(calls.at(-1).role,undefined);board.$destroy()
})
