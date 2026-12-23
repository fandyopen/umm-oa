import assert from 'node:assert/strict'
import test from 'node:test'
import fs from 'node:fs'
import compiler from 'vue-template-compiler'
import { pendingWorkflowLines } from '../src/utils/pendingWorkflow.js'

test('current approval and shared handling pair each person with their own department',()=>{
  const record={pendingWorkflows:[{taskId:'a',nodeType:'approval',taskName:'财务审批',people:[{department:'财务部',name:'张三'}]},{taskId:'b',nodeType:'handling',taskName:'中后台办理',people:[{department:'中后台',name:'李四'},{department:'项目部',name:'王五'}]}]}
  const before=JSON.stringify(record),lines=pendingWorkflowLines(record)
  assert.equal(lines[0].label,'待审批人：');assert.equal(lines[0].text,'财务部/张三');assert.equal(lines[0].node,'财务审批')
  assert.equal(lines[1].label,'待办理人：');assert.equal(lines[1].text,'中后台/李四、项目部/王五');assert.equal(JSON.stringify(record),before)
})
test('finished records and absent summaries do not invent a pending approver',()=>{
  for(const record of [undefined,{}, {status:'approved',pendingWorkflows:[]},{status:'draft'}])assert.deepEqual(pendingWorkflowLines(record),[])
})
test('missing tasks and unavailable accounts have an explicit actionable message',()=>{
  const [missing]=pendingWorkflowLines({pendingWorkflows:[{issue:'未找到有效审批任务，请联系管理员检查流程'}]});assert.equal(missing.issue,true);assert.match(missing.text,/管理员/)
  const [direct]=pendingWorkflowLines({pendingWorkflows:[{nodeType:'approval',people:[{name:'张三',department:'公司直属',unavailable:true}]}]});assert.equal(direct.text,'公司直属/张三（账号异常）');assert.equal(direct.issue,true)
})
test('web and mobile summary components compile and mobile render functions pass the production template compiler',async()=>{
  const {createRequire}=await import('node:module');const require=createRequire(new URL('../mobile/package.json',import.meta.url));const transpile=require('vue-template-es2015-compiler')
  for(const file of ['src/components/PendingWorkflow.vue','mobile/src/components/pending-workflow/pending-workflow.vue']){
    const page=compiler.parseComponent(fs.readFileSync(new URL('../'+file,import.meta.url),'utf8')),result=compiler.compile(page.template.content)
    assert.deepEqual(result.errors,[],file);for(const render of [result.render,...result.staticRenderFns])assert.doesNotThrow(()=>transpile('function render(){'+render+'}'),file)
  }
})
