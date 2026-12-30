import assert from 'node:assert/strict'
import fs from 'node:fs'
import test from 'node:test'
import compiler from 'vue-template-compiler'
import { projectListColumns } from '../src/views/eos/delivery/projectList.js'
import { projectRowActions } from '../src/views/eos/delivery/projectRowActions.js'

const read = path => compiler.parseComponent(fs.readFileSync(new URL('../src/views/eos/' + path + '.vue', import.meta.url), 'utf8'))
const component = read('delivery/components/ProjectRowActions')
const space = ['overview','people','jobs','progress','handover','monthly']
const active = {id:9,status:'active',managerUserId:7,spaceTabs:space,recruitmentRequired:true}
const menu = (changes, opts = {}) => projectRowActions({...active, ...changes}, {userId:7, ...opts})

test('both project tables use one sticky action cell without fixing expanded descriptions', () => {
  for (const [name, config] of [['components/PersonalProjectWorkspace',{personal:true}],['delivery/components/DeliveryWorkspace',{overview:true}]]) {
    const page = read(name)
    assert.match(page.template.content,/project-action-table/)
    assert.match(page.template.content,/<project-row-actions/)
    const cols = projectListColumns(null, null, config)
    assert.equal(cols.at(-1).className,'project-actions-cell')
    assert.equal(cols.at(-1).key,'actions')
    assert.equal(cols.filter(c=>c.className==='project-actions-cell').length,1)
  }
  assert.match(component.styles[0].content,/th[.]project-actions-cell/)
  assert.match(component.styles[0].content,/td[.]project-actions-cell/)
  assert.match(component.styles[0].content,/position: sticky/)
  assert.deepEqual(compiler.compile(component.template.content).errors,[])
})

test('task identity outranks routine work, and users cannot open another person’s approval or execution', () => {
  for (const personal of [true,false]) {
    const row = {monthlyProgress:{status:'missing'},pendingWorkflows:[{taskId:'task-1',nodeType:'approval',people:[{userId:'7'}]}]}
    assert.equal(menu(row,{personal}).primary.label,'去审批')
    row.pendingWorkflows[0].nodeType='handling'
    assert.equal(menu(row,{personal}).primary.label,'去办理')
    assert.equal(menu(row,{personal,userId:8}).primary.label,'查看进度')
    row.pendingWorkflows[0].people[0].unavailable=true
    assert(!menu(row,{personal}).more.some(a=>a.taskId))
    row.pendingWorkflows=[]
    row.executionProgress={status:'pending',assigneeName:'同名人员'}
    assert.equal(menu(row,{personal}).primary.label,'查看进度')
    row.executionProgress.executionTodoId=31
    assert.equal(menu(row,{personal}).primary.todoId,31)
    row.executionProgress={status:'done'}
    assert.equal(menu(row,{personal}).primary.tab,'monthly')
  }
})

test('workflow launch, monthly work, service employees and recruitment use permitted tabs only', () => {
  const row={executionProgress:{status:'rejected'},canPrepareLaunch:true}
  assert.equal(menu(row).primary.intent,'launch')
  assert.equal(menu({...row,canPrepareLaunch:false}).primary.intent,undefined)
  assert.equal(menu({}).primary.tab,'progress')
  assert.equal(menu({recruitmentRequired:false}).primary.tab,'people')
  assert.equal(menu({status:'pending',canAccept:true}).primary.tab,'jobs')
  assert.equal(menu({status:'unassigned',jobCount:2,readyForAssignment:false}).primary.label,'查看岗位需求')
  const limited=menu({spaceTabs:['overview'],monthlyProgress:{status:'missing'}},{personal:true,expanded:true})
  assert.equal(limited.primary.tab,'overview')
  assert.deepEqual(limited.more.map(a=>a.label),['收起资料'])
  assert.equal(menu({spaceTabs:[]},{personal:true}).primary.key,'expand')
})

test('only one important operation is exposed, never delete or cancel', () => {
  const operations = ['edit','createJob','assign','status','draft','accept','deleteProjectTree'].map(key=>({key,label:key}))
  for(const [changes, expected] of [
    [{status:'draft'},'draft'], [{status:'paused'},'status'], [{status:'unassigned',jobCount:0},'createJob'],
    [{status:'unassigned',jobCount:1,readyForAssignment:true},'assign'], [{status:'pending',canAccept:true},'accept'],
    [{managerUserId:0},'edit'], [{status:'completed'},'overview'], [{status:'cancelled'},'overview']
  ]){
    const {primary, more} = menu(changes,{operations})
    assert.equal(primary.key,expected)
    assert(!more.some(a=>a.key===primary.key))
    assert(more.some(a=>a.key==='deleteProjectTree'))
  }
  assert.equal(operations[0].label,'edit')
})

test('opening a stale task asks the server to recheck it and refreshes the table without submitting anything',async()=>{
  const calls=[],events=[]
  const options = new Function('request','projectRowActions',component.script.content.replace(/^import .*$/gm,'').replace('export default','return'))(
    async args=>{calls.push(args);return {data:{canApprove:false,canHandle:false}}},projectRowActions)
  const vm={row:active,opening:false,$message:{error:()=>{}},$emit:e=>events.push(e)}
  await options.methods.run.call(vm,{taskId:'task:3'})
  assert.deepEqual(calls,[{url:'/workflow/projects/9/pending-task',method:'get',params:{taskId:'task:3'}}])
  assert.deepEqual(events,['changed'])
  assert.equal(vm.opening,false)
})
