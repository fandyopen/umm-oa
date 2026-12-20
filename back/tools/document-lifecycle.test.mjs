import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import Vue from 'vue'
import compiler from 'vue-template-compiler'
import { hasModuleAction } from '../../src/utils/modulePermission.js'
const source=compiler.parseComponent(fs.readFileSync(new URL('../../src/components/DocumentVoidDialog/index.vue',import.meta.url),'utf8'))
function create(preview,execute){
 const options=new Function('previewDocumentVoid','executeDocumentVoid',source.script.content.replace(/^import .*$/gm,'').replace('export default','return'))(preview,execute)
 const vm=new Vue(options);vm.$message={success(){},error(){}};return vm
}
const tick=async()=>{await Vue.nextTick();await Promise.resolve();await Vue.nextTick()}
test('void grants are explicit for project, customer bills, finance records and project payroll',()=>{
 for(const [moduleId,action] of [[341802,'service_void'],[341400,'statement_void'],[341400,'void'],[341409,'void_project']]){
  const meta={moduleId};assert.equal(hasModuleAction([`module:${moduleId}:manage`],meta,action),false)
  assert.equal(hasModuleAction([`module:${moduleId}:${action}`],meta,action),true)
  assert.equal(hasModuleAction(['*:*:*'],meta,action),true)
 }
 assert.equal(hasModuleAction(['module:341802:manage'],{moduleId:341802},'edit'),true)
})
test('void dialog compiles and blocked documents never send an execution request',async()=>{
 assert.deepEqual(compiler.compile(source.template.content).errors,[])
 let executions=0;const vm=create(async()=>({data:{canVoid:false,blockedReasons:['工资已发放']}}),async()=>{executions++})
 vm.target={type:'service-form',id:2};await tick();await vm.submit();assert.equal(executions,0);assert.equal(vm.plan.blockedReasons[0],'工资已发放');vm.$destroy()
})
test('cascade confirmation, version token and optional explanation are sent together',async()=>{
 let submitted,done;const vm=create(async()=>({data:{revision:3,stateToken:'plan-v3',canVoid:true,requiresCascade:true}}),async(type,id,data)=>{submitted={type,id,data};return{data:{replacementId:9}}})
 vm.$on('done',data=>done=data);vm.target={type:'service-form',id:2};await tick()
 await vm.submit();assert.equal(submitted,undefined);vm.cascade=true;await vm.submit()
 assert.deepEqual(submitted,{type:'service-form',id:2,data:{revision:3,stateToken:'plan-v3',cascade:true,rebuild:true,reason:''}})
 assert.equal(done.replacementId,9);assert.equal(vm.busy,false);vm.$destroy()
})
test('a stale preview cannot replace the plan for another document',async()=>{
 let finish;const vm=create((type,id)=>id===1?new Promise(resolve=>finish=resolve):Promise.resolve({data:{id:2,canVoid:true}}),async()=>{})
 vm.target={type:'statement',id:1};await Vue.nextTick();vm.target={type:'statement',id:2};await tick();finish({data:{id:1,canVoid:true}});await tick();assert.equal(vm.plan.id,2);vm.$destroy()
})
test('a user with void permission can void without needing permission to create a replacement',async()=>{
 let submitted;const vm=create(async()=>({data:{revision:2,canVoid:true,canRebuild:false,rebuildBlockedReason:'没有重新新建权限'}}),async(type,id,data)=>{submitted=data;return{data:{replacementId:0}}})
 vm.target={type:'statement',id:4};await tick();assert.equal(vm.rebuild,false);await vm.submit();assert.equal(submitted.rebuild,false);vm.$destroy()
})
