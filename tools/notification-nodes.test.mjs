import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import { createRequire } from 'node:module'
import compiler from 'vue-template-compiler'
import { parse } from '@babel/parser'
const require=createRequire(import.meta.url),Vue=require('vue')
const read=file=>fs.readFileSync(new URL('../'+file,import.meta.url),'utf8')
function options(file,deps={}){const component=compiler.parseComponent(read(file));assert.deepEqual(compiler.compile(component.template.content).errors,[]);return new Function(...Object.keys(deps),component.script.content.replace(/^import .*$/gm,'').replace('export default','return'))(...Object.values(deps))}
const designer=()=>options('src/views/lowCode/components/Process/index.vue',{getWorkflowRoles:async()=>({data:[]}),ReminderRecipients:{}})

test('reminder nodes can be inserted, reordered, saved and reopened with multi-select recipients',async()=>{
 const config=designer();const vm=new Vue({...config,propsData:{conf:{nodes:[{id:'start',type:'start'},{id:'review',type:'approval',approver:'hr'},{id:'end',type:'end'}]}},mounted:[]})
 vm.addNode('notify');const selected=vm.selectedNode;assert.equal(selected.name,'业务提醒');assert.equal(selected.approver,undefined)
 selected.notice={enabled:true,recipientFields:['salesUserId','managerUserId'],userIds:[12,13]};vm.moveNode(-1)
 const saved=(await vm.getData()).formData;assert.deepEqual(saved.nodes.map(n=>n.type),['start','notify','approval','end']);assert.equal(saved.edges.length,3)
 const reopened=new Vue({...config,propsData:{conf:JSON.parse(JSON.stringify(saved))},mounted:[]});assert.deepEqual(JSON.parse(JSON.stringify(reopened.nodes[1].notice)),selected.notice)
 vm.$destroy();reopened.$destroy()
})
test('a direct space operation starts with a notification-only template and no human role',async()=>{
 const vm=new Vue({...designer(),propsData:{notificationOnly:true,conf:{}},mounted:[]});assert.deepEqual(vm.nodes.map(n=>n.type),['start','notify','end']);assert.equal(vm.nodes[1].notice.enabled,true);assert.equal(vm.nodes[1].approver,undefined);vm.$destroy()
})
test('legacy reminders remain visible and normalize without mutating their original configuration',()=>{
 const legacy={id:'legacy',type:'notify',name:'旧提醒',recipientFields:['salesUserId','handlerUserId']};const original=JSON.stringify(legacy)
 const vm=new Vue({...designer(),propsData:{conf:{nodes:[{id:'s',type:'start'},legacy,{id:'e',type:'end'}]}},mounted:[]});assert.deepEqual(vm.nodes[1].notice.recipientFields,['salesUserId','handlerUserId']);assert.equal(JSON.stringify(legacy),original);vm.$destroy()
})
test('notification recipients reuse the existing picker while keeping the notification node enabled',()=>{
 const picker=options('src/views/system/workflow/ReminderRecipients.vue',{getReminderOptions:async()=>({data:{fields:[],users:[]}})})
 const vm=new Vue({...picker,propsData:{alwaysEnabled:true,value:{enabled:false,recipientFields:['salesUserId'],userIds:[7]}},created:[]});const events=[];vm.$on('input',v=>events.push(v));vm.change('userIds',[7,8]);assert.equal(events[0].enabled,true);assert.deepEqual(events[0].recipientFields,['salesUserId']);assert.deepEqual(events[0].userIds,[7,8]);vm.$destroy()
})
test('the unified reminder catalog locates the original button or catalog node for editing',async()=>{
 const page=options('src/views/system/workflow/index.vue',{moment:{},WorkflowPreview:{},ReminderRecipients:{}})
 const routes=[];const vm={canDesign:true,$router:{push:async route=>routes.push(route)}}
 const base={moduleEnabled:true,moduleId:341802,moduleName:'项目空间',tenantAppId:1,actionCode:'recruit_staff',nodeId:'sales-notice'}
 await page.methods.designReminder.call(vm,{...base,source:'button'});assert.equal(routes[0].path,'/processDesign');assert.equal(routes[0].query.nodeId,'sales-notice');assert.equal(routes[0].query.actionCode,'recruit_staff')
 await page.methods.designReminder.call(vm,{...base,source:'catalog',workflowId:'flow-1'});assert.equal(routes[1].query.workflowId,'flow-1')
 vm.canDesign=false;await page.methods.designReminder.call(vm,base);assert.equal(routes.length,2)
})
test('the designer and preview compile and use the existing shared recipient component',()=>{
 for(const file of ['src/views/lowCode/processDesign/index.vue','src/views/system/workflow/WorkflowPreview.vue']){const c=compiler.parseComponent(read(file));assert.deepEqual(compiler.compile(c.template.content).errors,[]);parse(c.script.content,{sourceType:'module'})}
})
test('returning from the designer refreshes the published reminder catalog',()=>{
 const page=options('src/views/system/workflow/index.vue',{moment:{},WorkflowPreview:{},ReminderRecipients:{}});let configurations=0,reminders=0
 const vm={rows:[{}],todoLoaded:true,load:()=>{configurations++},loadTodoMessages:()=>{reminders++}}
 page.activated.call(vm);assert.equal(configurations,1);assert.equal(reminders,1)
})
