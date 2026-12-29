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
const template = file => compiler.compileToFunctions(compiler.parseComponent(read(file)).template.content)
const renderedNodes = vnode => [vnode, ...(vnode.children || []).flatMap(renderedNodes)]

test('reminder nodes can be inserted, reordered, saved and reopened with multi-select recipients',async()=>{
 const config=designer();const vm=new Vue({...config,propsData:{conf:{nodes:[{id:'start',type:'start'},{id:'review',type:'approval',approver:'hr'},{id:'end',type:'end'}]}},mounted:[]})
 vm.addNode('notify');const selected=vm.selectedNode;assert.equal(selected.name,'业务提醒');assert.equal(selected.approver,undefined)
 selected.notice={enabled:true,recipientFields:['salesUserId','managerUserId'],userIds:[12,13],roleIds:[35,36]};vm.moveNode(-1)
 const saved=(await vm.getData()).formData;assert.deepEqual(saved.nodes.map(n=>n.type),['start','notify','approval','end']);assert.equal(saved.edges.length,3)
 const reopened=new Vue({...config,propsData:{conf:JSON.parse(JSON.stringify(saved))},mounted:[]});assert.deepEqual(JSON.parse(JSON.stringify(reopened.nodes[1].notice)),selected.notice)
 vm.$destroy();reopened.$destroy()
})
test('a direct space operation starts empty and accepts an explicit reminder without a human role',async()=>{
 const vm=new Vue({...designer(),propsData:{notificationOnly:true,conf:{}},mounted:[]})
 assert.deepEqual(vm.nodes.map(n=>n.type),['start','end'])
 assert.ok(vm.nodes.every(n => n.completionNotice.enabled === false))
 vm.addNode('notify')
 assert.deepEqual(vm.nodes.map(n=>n.type),['start','notify','end'])
 assert.equal(vm.nodes[1].notice.enabled,true)
 assert.equal(vm.nodes[1].approver,undefined)
 vm.$destroy()
})
test('legacy reminders remain visible and normalize without mutating their original configuration',()=>{
 const legacy={id:'legacy',type:'notify',name:'旧提醒',recipientFields:['salesUserId','handlerUserId']};const original=JSON.stringify(legacy)
 const vm=new Vue({...designer(),propsData:{conf:{nodes:[{id:'s',type:'start'},legacy,{id:'e',type:'end'}]}},mounted:[]});assert.deepEqual(vm.nodes[1].notice.recipientFields,['salesUserId','handlerUserId']);assert.equal(JSON.stringify(legacy),original);vm.$destroy()
})
test('notification recipients reuse the existing picker while keeping the notification node enabled',()=>{
 const picker=options('src/views/system/workflow/ReminderRecipients.vue',{getReminderOptions:async()=>({data:{fields:[],users:[]}})})
 const vm=new Vue({...picker,propsData:{alwaysEnabled:true,value:{enabled:false,recipientFields:['salesUserId'],userIds:[7]}},created:[]});const events=[];vm.$on('input',v=>events.push(v));vm.change('userIds',[7,8]);assert.equal(events[0].enabled,true);assert.deepEqual(events[0].recipientFields,['salesUserId']);assert.deepEqual(events[0].userIds,[7,8]);vm.$destroy()
})
test('start, approval, handling, reminder and end panels preserve independent CC recipients and timings', async () => {
 const conf = { nodes: [{ id: 's', type: 'start' }, { id: 'a', type: 'approval', approver: 'sales' },
   { id: 'h', type: 'handling', approver: 'hr' }, { id: 'n', type: 'notify' }, { id: 'e', type: 'end' }] }
 const pickerPath = 'src/views/system/workflow/ReminderRecipients.vue'
 const picker = { ...options(pickerPath, { getReminderOptions: async () => ({ data: { fields: [], users: [] } }) }), ...template(pickerPath) }
 const vm = new Vue({ ...designer(), ...template('src/views/lowCode/components/Process/index.vue'),
   components: { ReminderRecipients: picker }, propsData: { conf }, mounted: [] })
 vm.roles = [35, 36, 38, 39].map(roleId => ({ roleId, roleName: '角色' + roleId, roleKey: 'role' + roleId }))
 function change(tag, index, value) {
   const binding = renderedNodes(vm._render()).find(n => n.componentOptions?.tag === 'reminder-recipients').componentOptions
   const panel = new Vue({ ...picker, propsData: binding.propsData, created: [] })
   panel.$on('input', binding.listeners.input)
   const field = renderedNodes(panel._render()).filter(n => n.tag === tag)[index]
   if (tag === 'a-select') assert.equal(field.data.attrs.mode, 'multiple')
   if (tag === 'department-member-select') assert.ok('multiple' in field.data.attrs)
   if (tag === 'a-select' && index === 1) assert.deepEqual(field.children.map(n => n.data.attrs.value), [35, 36, 38, 39])
   field.data.on.change(value)
   panel.$destroy()
 }
 assert.equal(vm.selectedId, 's')
 for (const [id, roleIds] of [['s', [35, 39]], ['a', [35, 36]], ['h', [38, 39]], ['n', [36, 39]], ['e', [36, 38]]]) {
   vm.selectedId = id
   if (['s','e'].includes(id)) {
     assert.equal(vm.selectedNode.completionNotice.enabled, false)
     assert.equal(renderedNodes(vm._render()).some(n => n.tag === 'a-select'), false)
   }
   if (id !== 'n') change('a-switch', 0, true)
   const rendered = renderedNodes(vm._render())
   const timing = { s: '发起成功后抄送', a: '审批通过后抄送', h: '办理完成后抄送', n: '到达节点立即通知', e: '流程成功结束后抄送' }[id]
   const pickerProps = rendered.find(n => n.componentOptions?.tag === 'reminder-recipients').componentOptions.propsData
   assert.ok(pickerProps.label.includes(timing))
   assert.ok(rendered.some(n => n.text?.includes(timing)))
   change('a-select', 0, [id === 'e' ? 'handlerUserId' : 'salesUserId'])
   change('department-member-select', 0, id === 'e' ? [13] : [12])
   change('a-select', 1, roleIds)
 }
 const saved = JSON.parse(JSON.stringify((await vm.getData()).formData))
 const reopened = new Vue({ ...designer(), propsData: { conf: saved }, mounted: [] })
 assert.deepEqual(reopened.nodes[0].completionNotice.roleIds, [35, 39])
 assert.deepEqual(reopened.nodes[0].completionNotice.userIds, [12])
 assert.deepEqual(reopened.nodes[0].completionNotice.recipientFields, ['salesUserId'])
 assert.deepEqual(reopened.nodes[4].completionNotice.roleIds, [36, 38])
 assert.deepEqual(reopened.nodes[4].completionNotice.userIds, [13])
 assert.deepEqual(reopened.nodes[4].completionNotice.recipientFields, ['handlerUserId'])
 assert.equal(reopened.nodes[4].completionNotice.enabled, true)
 assert.deepEqual(reopened.nodes[1].completionNotice.roleIds, [35, 36])
 assert.deepEqual(reopened.nodes[2].completionNotice.roleIds, [38, 39])
 assert.deepEqual(reopened.nodes[3].notice.roleIds, [36, 39])
 assert.deepEqual(reopened.nodes[1].completionNotice.userIds, [12])
 assert.equal(reopened.nodes[1].approver, 'sales')
 assert.equal(reopened.nodes[2].approver, 'hr')
 vm.$destroy()
 reopened.$destroy()
})

test('copy inbox searches and opens notification readers without an approval action', async () => {
 const calls = []
 const config = options('src/views/eos/todoItem/copy/copy.vue', {
   moment: {}, STable: {}, SSearch: {}, BusDetail: {}, customerReminder: {}, busFlowMap: {},
   findTaskCopyList: async params => { calls.push(params); return { rows: [{ id: 14 }], total: 1 } },
   listTodo: async () => ({ total: 2 })
 })
 const vm = new Vue({ ...config, ...template('src/views/eos/todoItem/copy/copy.vue') })
 const slots = renderedNodes(vm._render()).find(n => n.componentOptions?.tag === 's-table').data.scopedSlots
 assert.equal(slots.read(false)[0].data.attrs.text, '未读')
 assert.equal(slots.read(true)[0].data.attrs.text, '已读')
 vm.$refs.table = { refresh: reset => calls.push(reset) }
 vm.$store = { commit: (name, total) => calls.push([name, total]) }
 vm.openConfiguredBusinessNotice = row => calls.push(['cc', row.id])
 vm.openWorkflowNotice = row => calls.push(['legacy', row.id])
 vm.onSearch(' 合同 ')
 assert.equal((await vm.loadData({ pageNum: 1, pageSize: 10 })).totalCount, 1)
 await vm.rowClick({ id: 14, businessType: 'configuredBusinessNotice', status: 'todo' }).on.click()
 await vm.handleDetail({ id: 18, businessType: 'workflowNotice', status: 'done' })
 assert.deepEqual(calls, [true, { pageNum: 1, pageSize: 10, queryAll: '合同' }, ['cc', 14], ['SET_TODOTOTAL', 2], ['legacy', 18]])
 vm.$destroy()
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
