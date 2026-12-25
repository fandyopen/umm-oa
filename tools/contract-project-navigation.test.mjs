import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import Vue from 'vue'
import Router from 'vue-router'
import compiler from 'vue-template-compiler'
import { parse } from '@babel/parser'
import { contractProjectsLocation } from '../src/utils/projectPortfolio.js'
import { createDrawerSlot } from '../src/components/Drawer/createCreateSlot.js'

Vue.use(Router)
const file='src/views/eos/crm/contract/modules/ContractDetail.vue'
const component=compiler.parseComponent(fs.readFileSync(new URL('../'+file,import.meta.url),'utf8'))
const script=component.script.content
const definition=parse(script,{sourceType:'module'}).program.body.find(node=>node.type==='ExportDefaultDeclaration').declaration
const method=definition.properties.find(node=>node.key.name==='methods').value.properties.find(node=>node.key.name==='openProjects')
const openProjects=new Function('contractProjectsLocation','return ({'+script.slice(method.start,method.end)+'}).openProjects')(contractProjectsLocation)
const page=(path,component)=>({path,component:{render:h=>h('div')},meta:{component}})
function navigation(routes){
 const router=new Router({mode:'abstract',routes:[...routes,{path:'/404',component:{}},{path:'*',redirect:'/404'}]})
 const events=[],messages=[]
 const vm={contractId:21,$store:{getters:{addRouters:routes}},$router:router,$emit:name=>events.push(name),$message:{warning:text=>messages.push(text),error:text=>messages.push(text)}}
 return {vm,router,events,messages}
}

test('sales contract projects link uses the authorized personal workspace instead of the missing project ledger',async()=>{
 const routes=[{path:'/crm',component:{},children:[page('my-dashboard','eos/crm/myDashboard/index')]}]
 const {vm,router,events}=navigation(routes)
 assert.equal(router.resolve('/delivery/projects').route.path,'/404')
 let closed=false;const slot=createDrawerSlot((template,options)=>({options}),{},()=>{closed=true});const child=slot({template:{}});vm.$emit=name=>{events.push(name);if(name==='close')child.options.on.close()}
 await openProjects.call(vm)
 assert.equal(router.currentRoute.path,'/crm/my-dashboard');assert.deepEqual(router.currentRoute.query,{contractId:'21',listStatus:'all'});assert.equal(router.currentRoute.hash,'#my-projects');assert.deepEqual(events,['close']);assert(closed)
})

test('project managers use their configured overview route and keep the contract and all lifecycle states',async()=>{
 const {vm,router,events}=navigation([page('/work/project-ledger','eos/delivery/projects/index'),page('/crm/my-dashboard','eos/crm/myDashboard/index')])
 await openProjects.call(vm);assert.equal(router.currentRoute.path,'/work/project-ledger');assert.deepEqual(router.currentRoute.query,{contractId:'21',status:'all'});assert.deepEqual(events,['close'])
})

test('recruitment and delivery personal workspaces provide valid fallback entries',async()=>{
 for(const area of ['recruitment','delivery']){
  const {vm,router}=navigation([page(`/${area}/my-dashboard`,`eos/${area}/myDashboard/index`)])
  await openProjects.call(vm);assert.equal(router.currentRoute.path,`/${area}/my-dashboard`);assert.equal(router.currentRoute.query.contractId,'21');assert.equal(router.currentRoute.query.listStatus,'all')
  if(area==='recruitment')assert.equal(router.currentRoute.query.recruitmentRequired,'')
 }
})

test('missing or unloaded project permissions keep the drawer open and explain the unavailable entry',async()=>{
 const missing=navigation([page('/crm/contracts/list','eos/crm/contract/index')]);await openProjects.call(missing.vm);assert.deepEqual(missing.events,[]);assert.equal(missing.messages.length,1);assert.notEqual(missing.router.currentRoute.path,'/404')
 const unloaded=navigation([]);unloaded.vm.$store.getters.addRouters=[page('/crm/my-dashboard','eos/crm/myDashboard/index')];await openProjects.call(unloaded.vm);assert.deepEqual(unloaded.events,[]);assert.equal(unloaded.messages.length,1)
 for(const invalid of [0,-1,'bad',1.5,Number.MAX_SAFE_INTEGER+1])assert.equal(contractProjectsLocation([],invalid),null)
})

test('a duplicate destination still closes the drawer while failed navigation keeps it available',async()=>{
 const {vm,router,events,messages}=navigation([page('/crm/my-dashboard','eos/crm/myDashboard/index')]);await openProjects.call(vm);await openProjects.call(vm);assert.deepEqual(events,['close','close']);assert.equal(messages.length,0)
 router.push=async()=>{throw new Error('导航未完成')};await openProjects.call(vm);assert.deepEqual(events,['close','close']);assert.deepEqual(messages,['导航未完成'])
})

test('contract detail renders the guarded project action without an unconditional project ledger link',()=>{
 assert.deepEqual(compiler.compile(component.template.content).errors,[])
 assert.match(component.template.content,/@click="openProjects"/);assert.doesNotMatch(component.template.content,/<router-link[^>]*delivery\/projects/)
})
