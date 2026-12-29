import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import { createRequire } from 'node:module'
import { projectSpaceLocation, projectSpaceReturn, myProjectRoles } from '../src/utils/projectPortfolio.js'
import { deliveryCompatibilityRoutes } from '../src/utils/deliveryNavigation.js'
const require=createRequire(import.meta.url),compiler=require('vue-template-compiler'),Vue=require('vue')

test('three personal entry points and department-board readers resolve one shared project space',()=>{
  for(const id of [341305,341208,341307,341112,341805,341304,341207,341804,341306]){
    const routes=deliveryCompatibilityRoutes([{moduleId:id,path:'/allowed'}])
    assert.equal(routes.filter(r=>r.name==='DeliveryProjectSpace').length,1)
    assert.equal(routes[0].component,'eos/delivery/space/index')
    assert.equal(routes[0].moduleId,id)
  }
  assert.deepEqual(deliveryCompatibilityRoutes([{moduleId:341001,path:'/hr'}]),[])
})

test('space uses project identity and returns to the originating authorized menu',()=>{
  for(const area of ['customer','delivery','recruitment']){
    const route=projectSpaceLocation(42,area,'jobs');assert.equal(route.path,'/delivery/projects/42/space');assert.equal(route.query.from,area)
    assert.match(projectSpaceReturn(area).path,/my-dashboard$/)
  }
  assert.equal(projectSpaceReturn('https://untrusted.test').path,'/delivery/my-dashboard')
  assert.equal(projectSpaceReturn(undefined,false).path,'/delivery/projects')
  assert.equal(projectSpaceReturn('recruitment-board').path,'/recruitment/monitor')
  assert.equal(myProjectRoles.some(r=>r.code==='consultant'),true)
})

import { projectListColumns } from '../src/views/eos/delivery/projectList.js'
const parsed=compiler.parseComponent(fs.readFileSync(new URL('../src/views/eos/components/MyProjectList.vue',import.meta.url),'utf8'))
function list(fetcher){
  const options=new Function('ProjectListCell','projectListColumns','deliveryRequest','projectStatuses','statusInfo','projectLifecycleStatus','handoverStatusLabels','formatTime','myProjectRoles','projectSpaceLocation',parsed.script.content.replace(/^import .*$/gm,'').replace('export default','return'))({},projectListColumns,fetcher,[],()=>({}),()=>'',{},()=>'',myProjectRoles,projectSpaceLocation)
  return new Vue({...options,propsData:{area:'customer'}})
}

test('personal list defaults to performing projects and preserves backend pagination',async()=>{
  let sent
  const vm=list(async(path,params)=>{sent={path,params:{...params}};return {rows:[{id:3}],total:25}})
  assert.equal(vm.query.status,'active');await vm.load();assert.equal(sent.path,'/my-projects');assert.equal(vm.total,25);assert.deepEqual(vm.rows.map(r=>r.id),[3]);assert.equal(vm.pagination.total,25);vm.$destroy()
})

test('stale list responses cannot replace the latest filtered result',async()=>{
  const pending=[];const vm=list(()=>new Promise(resolve=>pending.push(resolve)))
  const first=vm.load();vm.query.status='completed';const second=vm.load();pending[1]({rows:[{id:2}],total:1});await second;pending[0]({rows:[{id:1}],total:1});await first
  assert.deepEqual(vm.rows.map(r=>r.id),[2]);assert.equal(vm.loading,false);vm.$destroy()
})

test('failed personal list loads clear stale project results',async()=>{
  const vm=list(async()=>{throw new Error('权限已撤回')});vm.rows=[{id:1}];vm.total=1;await vm.load();assert.equal(vm.rows.length,0);assert.equal(vm.total,0);assert.match(vm.error,/权限已撤回/);vm.$destroy()
})

test('all three menus reuse one project list component and compile with the shared space',()=>{
  for(const file of ['src/views/eos/components/MyProjectList.vue','src/views/eos/crm/myProjects/index.vue','src/views/eos/recruitment/personalProjects/index.vue','src/views/eos/recruitment/myProjects/index.vue','src/views/eos/delivery/space/index.vue','src/views/eos/components/PersonalDashboard.vue','src/views/eos/recruitment/monitor/index.vue']){
    const parsed=compiler.parseComponent(fs.readFileSync(new URL('../'+file,import.meta.url),'utf8'));assert.deepEqual(compiler.compile(parsed.template.content).errors,[],file)
    if(file.includes('Projects/index.vue'))assert.match(parsed.script.content,/WorkspaceLocation/)
  }
})
