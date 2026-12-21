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
  const factory=new Function('dayjs','getPersonalDashboard','getPersonalProject','projectStatuses','statusInfo','formatTime','getDepartmentPerson','getDepartmentProject',source.script.content.replace(/^import .*$/gm,'').replace('export default','return'))
  const options=factory(dayjs,deps.list || (async()=>({data:{rows:[],summary:{},total:0}})),deps.detail || (async()=>({data:{id:1,charges:[]}})),projectStatuses,statusInfo,formatTime,deps.department,deps.departmentProject)
  return new Vue({...options,created:undefined,propsData:{perspective:deps.perspective || 'customer',departmentUserId:deps.user || 0,initialPeriod:deps.period || {}},mocks:{}})
}
const deferred=()=>{let resolve,reject;const promise=new Promise((ok,no)=>{resolve=ok;reject=no});return {promise,resolve,reject}}

test('department drilldowns use authorized department APIs and preserve the selected period',async()=>{
  const calls=[]
  const board=vm({user:61,period:{startMonth:'2026-10',endMonth:'2026-11'},list:()=>{throw new Error('personal endpoint must not be called')},department:async(...args)=>{calls.push(args);return {data:{rows:[],summary:{},canViewCommission:false}}},departmentProject:async(...args)=>{calls.push(args);return {data:{id:41,charges:[]}}}})
  await board.refresh();assert.equal(calls[0][1],61);assert.equal(calls[0][2].startMonth,'2026-10');assert(!board.cards.some(c=>c.key==='accountedCommission'))
  await board.openDetail({id:41});assert.equal(calls[1][1],61);assert.equal(calls[1][2],41);assert.equal(board.detail.id,41)
  for(const file of ['src/views/eos/components/DepartmentProfitBoard.vue','src/views/eos/delivery/departmentDashboard/index.vue'])assert.deepEqual(compiler.compile(compiler.parseComponent(read(file)).template.content).errors,[],file)
  board.$destroy()
})

test('personal entry pages and the shared board compile with Vue 2',()=>{
  for(const file of ['src/views/eos/components/PersonalDashboard.vue','src/views/eos/crm/myDashboard/index.vue','src/views/eos/delivery/myDashboard/index.vue','src/views/eos/recruitment/myDashboard/index.vue','src/views/eos/recruitment/monitor/index.vue'])assert.deepEqual(compiler.compile(compiler.parseComponent(read(file)).template.content).errors,[],file)
})

test('recruitment requests keep their own endpoints and consultant role filter',async()=>{
  const api=read('src/api/personalDashboard.js').replace(/^import .*$/gm,'').replace(/export const /g,'const ')
  const endpoints=new Function('request',api+';return {getPersonalDashboard,getPersonalProject,getDepartmentDashboard,getDepartmentPerson,getDepartmentProject}') (config=>config)
  assert.equal(endpoints.getPersonalDashboard('recruitment',{}).url,'/project/my-dashboard/recruitment')
  assert.equal(endpoints.getPersonalProject('recruitment',41,{}).url,'/project/my-dashboard/recruitment/projects/41')
  assert.equal(endpoints.getDepartmentDashboard('recruitment',{}).url,'/project/department-dashboard/recruitment')
  assert.equal(endpoints.getDepartmentPerson('recruitment',7,{}).url,'/project/department-dashboard/recruitment/people/7')
  assert.equal(endpoints.getDepartmentProject('recruitment',7,41,{}).url,'/project/department-dashboard/recruitment/people/7/projects/41')
  const calls=[],board=vm({perspective:'recruitment',list:async(...args)=>{calls.push(args);return {data:{rows:[],summary:{}}}}})
  assert(board.roleOptions.some(r=>r[0]==='consultant'));assert(!board.roleOptions.some(r=>r[0]==='sales'))
  await board.refresh();assert.equal(calls[0][0],'recruitment');board.$destroy()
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
