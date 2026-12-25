import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import { createRequire } from 'node:module'
import compiler from 'vue-template-compiler'
const require=createRequire(import.meta.url),Vue=require('vue')
const source=file=>compiler.parseComponent(fs.readFileSync(new URL('../'+file,import.meta.url),'utf8'))
function options(file,deps){const parsed=source(file);assert.deepEqual(compiler.compile(parsed.template.content).errors,[]);return new Function(...Object.keys(deps),parsed.script.content.replace(/^import .*$/gm,'').replace('export default','return'))(...Object.values(deps))}

test('node recipients survive saving and reopening independently of approval role and executor settings',async()=>{
 const designer=options('src/views/lowCode/components/Process/index.vue',{getWorkflowRoles:async()=>({data:[]}),ReminderRecipients:{}})
 const conf={nodes:[{id:'s',type:'start'},{id:'a',type:'approval',approver:'manager',completionNotice:{enabled:true,recipientFields:['managerUserId','salesUserId'],userIds:[12]}},{id:'e',type:'end'}]}
 const first=new Vue({...designer,propsData:{conf},mounted:[]});const saved=(await first.getData()).formData
 const second=new Vue({...designer,propsData:{conf:JSON.parse(JSON.stringify(saved))},mounted:[]})
 assert.deepEqual(JSON.parse(JSON.stringify(second.nodes[1].completionNotice)),conf.nodes[1].completionNotice);assert.equal(second.nodes[1].approver,'manager');assert.equal(saved.edges.length,2);first.$destroy();second.$destroy()
})

test('recipient picker keeps existing selections during loading and only offers relationships available to the event',async()=>{
 let fail=true;const config={enabled:true,recipientFields:['employeeUserId'],userIds:[19]}
 const picker=options('src/views/system/workflow/ReminderRecipients.vue',{getReminderOptions:async()=>{if(fail)throw new Error('网络错误');return {data:{fields:[{value:'employeeUserId'},{value:'managerUserId'}],eventFields:{hrPayslip:['employeeUserId']},users:[{id:19}]}}}})
 const vm=new Vue({...picker,propsData:{value:config,eventKey:'hrPayslip'},created:[]});const emitted=[];vm.$on('input',v=>emitted.push(v))
 await vm.load();assert.equal(vm.error,'网络错误');assert.deepEqual(vm.value.userIds,[19]);fail=false;await vm.load();assert.deepEqual(vm.fields.map(f=>f.value),['employeeUserId'])
 vm.change('userIds',[19,20]);assert.deepEqual(emitted[0].userIds,[19,20]);assert.deepEqual(config.userIds,[19]);vm.$destroy()
})

test('failed reminder saves retain the users choices and in-flight saves cannot be submitted twice',async()=>{
 let finish,calls=0,fail=true;const page=options('src/views/system/workflow/index.vue',{moment:{},WorkflowPreview:{},ReminderRecipients:{},saveBusinessReminder:async()=>{calls++;if(fail)throw new Error('版本冲突');return new Promise(resolve=>{finish=resolve})}})
 const vm=new Vue({...page,created:[],activated:[]});vm.$message={error(){},success(){}};vm.loadTodoMessages=async()=>{};vm.reminderVisible=true;vm.reminderRow={eventKey:'deliveryProjectLaunch'};vm.reminderConfig={enabled:true,recipientFields:['managerUserId','salesUserId'],revision:1}
 await vm.saveReminder();assert.equal(vm.reminderVisible,true);assert.deepEqual(vm.reminderConfig.recipientFields,['managerUserId','salesUserId']);assert.equal(vm.reminderSaving,false)
 fail=false;const pending=vm.saveReminder();await vm.saveReminder();assert.equal(calls,2);finish({});await pending;assert.equal(vm.reminderVisible,false);assert.equal(vm.reminderSaving,false);vm.$destroy()
})
