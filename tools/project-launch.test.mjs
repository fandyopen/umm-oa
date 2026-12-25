import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import compiler from 'vue-template-compiler'
import { parse } from '@babel/parser'
import { projectSpaceStep } from '../src/utils/projectSpace.js'
import { projectSpaceLocation } from '../src/utils/projectPortfolio.js'
const read=file=>fs.readFileSync(new URL('../'+file,import.meta.url),'utf8')
const file='src/views/eos/delivery/space/index.vue'
const component=compiler.parseComponent(read(file))
function method(name){
 const script=component.script.content
 const declaration=parse(script,{sourceType:'module'}).program.body.find(node=>node.type==='ExportDefaultDeclaration').declaration
 const node=declaration.properties.find(node=>node.key.name==='methods').value.properties.find(node=>node.key.name===name)
 return new Function('return ({'+script.slice(node.start,node.end)+'})')()[name]
}

test('project manager launch guidance precedes recruitment or handover and preserves read-only states',()=>{
 for(const recruitmentRequired of [true,false]){
  const info={writable:true,project:{managerUserId:61,recruitmentRequired,launchStatus:'pending'},launch:{isManager:true,canSubmit:true,configured:true},handovers:[{status:'approved'}]}
  assert.equal(projectSpaceStep(info).action,'launch');assert.match(projectSpaceStep(info).title,/负责人提交/)
  info.project.launchStatus='rejected';assert.match(projectSpaceStep(info).title,/退回/)
  info.project.launchStatus='withdrawn';assert.match(projectSpaceStep(info).title,/撤回/)
  info.launch.canSubmit=false;info.launch.isManager=false;assert.equal(projectSpaceStep(info).button,undefined)
  info.writable=false;assert.equal(projectSpaceStep(info).action,undefined)
 }
 assert.deepEqual(compiler.compile(component.template.content).errors,[])
})

test('opening or cancelling project launch does not submit or complete the business',async()=>{
 const vm={info:{launch:{canSubmit:true,configured:true}},launchVisible:false,launchSaving:false,launchNote:'旧说明',checkModuleAction:async check=>{assert.equal(check.module,'projects');assert.equal(check.action,'launch_submit');return true},submitConfiguredAction:()=>assert.fail('opening must not submit')}
 await method('openLaunch').call(vm);assert.equal(vm.launchVisible,true);assert.equal(vm.launchNote,'');method('cancelLaunch').call(vm);assert.equal(vm.launchVisible,false)
 vm.launchVisible=true;vm.launchSaving=true;method('cancelLaunch').call(vm);assert.equal(vm.launchVisible,true)
})

test('launch submits through the project action exactly once and reloads only after success',async()=>{
 let finish;const calls=[],success=[];let loaded=0
 const vm={info:{launch:{canSubmit:true,configured:true}},project:{id:24,revision:3,name:'项目A'},launchNote:'核对说明',launchVisible:true,launchSaving:false,$message:{success:text=>success.push(text),error:text=>assert.fail(text)},load:async()=>{loaded++},submitConfiguredAction:async(...args)=>{calls.push(args);return new Promise(resolve=>{finish=resolve})}}
 const pending=method('submitLaunch').call(vm);await method('submitLaunch').call(vm);assert.equal(calls.length,1);assert.equal(calls[0][0],'launch_submit');assert.deepEqual(calls[0][1],{projectId:24,revision:3,note:'核对说明',title:'项目办理：项目A'});assert.equal(calls[0][3],'projects');assert.equal(loaded,0)
 finish({data:{status:'pendingApproval'}});await pending;assert.equal(vm.launchVisible,false);assert.equal(vm.launchSaving,false);assert.equal(loaded,1);assert.equal(success.length,1)
})

test('an unconfigured workflow or a failed submission keeps the form and its data',async()=>{
 const messages=[];const vm={info:{launch:{canSubmit:true,configured:false}},launchVisible:true,launchSaving:false,launchNote:'保留内容',$message:{warning:text=>messages.push(text),error:text=>messages.push(text)},submitConfiguredAction:()=>assert.fail('no configured workflow must not execute directly')}
 await method('submitLaunch').call(vm);assert.equal(vm.launchVisible,true);assert.equal(vm.launchNote,'保留内容');assert.equal(messages.length,1)
 vm.info.launch.configured=true;vm.project={id:24,revision:3,name:'项目A'};vm.submitConfiguredAction=async()=>{throw new Error('网络异常')};await method('submitLaunch').call(vm);assert.equal(vm.launchVisible,true);assert.equal(vm.launchSaving,false);assert.equal(vm.launchNote,'保留内容')
})

test('manager reminders enter the exact project space and never use recruitment acceptance',async()=>{
 const source=read('src/views/eos/todoItem/customerReminder.js').replace(/^import .*$/gm,'').replaceAll('export const ','const ').replace('export default','return')
 const reminder=new Function('withModuleContexts','crmModules','hrModules','projectSpaceLocation',source)(()=>({}),{}, {},projectSpaceLocation)
 const routes=[],events=[];const vm={$router:{push:async target=>routes.push(target)},$emit:event=>events.push(event),$message:{warning:()=>assert.fail('unexpected warning')}}
 await reminder.methods.openProjectLaunchReminder.call(vm,{businessId:24,businessType:'deliveryProjectLaunch'})
 assert.deepEqual(routes,[{path:'/delivery/projects/24/space',query:{tab:'overview',from:'delivery'}}]);assert.deepEqual(events,['read'])
})
