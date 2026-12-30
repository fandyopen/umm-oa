import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import { createRequire } from 'node:module'
import dayjs from 'dayjs'
import { crmWorkspaceLocation,crmWorkspaceCompatibilityRoutes,personalWorkspaceLocation,personalWorkspaceCompatibilityRoutes,projectSpaceReturn,myProjectRoles,projectSpaceLocation } from '../src/utils/projectPortfolio.js'
import { projectListColumns, projectStep } from '../src/views/eos/delivery/projectList.js'
import { projectStatuses,statusInfo,handoverStatusLabels,formatTime } from '../src/views/eos/delivery/shared.js'
import { displayContractStatus } from '../src/views/eos/crm/contract/shared.js'
import { deliveryCompatibilityRoutes } from '../src/utils/deliveryNavigation.js'
import { rememberRouteTab } from '../src/utils/multiTab.js'
const require=createRequire(import.meta.url),Vue=require('vue'),compiler=require('vue-template-compiler')
const source=compiler.parseComponent(fs.readFileSync(new URL('../src/views/eos/components/PersonalProjectWorkspace.vue',import.meta.url),'utf8'))
function instance(list=async()=>({data:{rows:[],summary:{}}}),perspective='customer'){
 const factory=new Function('ProjectRowActions','ProjectListCell','projectListColumns','dayjs','getPersonalWorkspace','projectStatuses','statusInfo','handoverStatusLabels','formatTime','myProjectRoles','projectSpaceLocation','displayContractStatus',source.script.content.replace(/^import .*$/gm,'').replace('export default','return'))
 const options=factory({},{},projectListColumns,dayjs,(_,q)=>list(q),projectStatuses,statusInfo,handoverStatusLabels,formatTime,myProjectRoles,projectSpaceLocation,displayContractStatus)
 const vm=new Vue({...options,propsData:{perspective},created:undefined});Object.defineProperty(vm,'$route',{value:{query:{},hash:''}});return vm
}
const deferred=()=>{let resolve;const promise=new Promise(r=>resolve=r);return {promise,resolve}}

test('legacy project route preserves filters and opens the unified project section',()=>{
 assert.deepEqual(crmWorkspaceLocation({status:'cancelled',myRole:'consultant',projectId:'71',tab:'jobs'}),{path:'/crm/my-dashboard',query:{listStatus:'cancelled',role:'consultant',projectId:'71',tab:'jobs'},hash:'#my-projects'})
 assert.equal(projectSpaceReturn('customer').path,'/crm/my-dashboard');assert.equal(projectSpaceReturn('customer').hash,'#my-projects')
 const routes=crmWorkspaceCompatibilityRoutes([{path:'/crm',children:[{moduleId:341207,path:'my-dashboard'}]}]);assert.equal(routes.length,1);assert.deepEqual(routes[0].redirect({query:{status:'draft'}}),crmWorkspaceLocation({status:'draft'}))
 assert.equal(crmWorkspaceCompatibilityRoutes([{moduleId:341208},{moduleId:341207}]).length,0);assert.equal(crmWorkspaceCompatibilityRoutes([{moduleId:341307}]).length,0)
})

test('returning to the project section does not create duplicate dashboard tabs',()=>{
 const one={path:'/crm/my-dashboard',fullPath:'/crm/my-dashboard',meta:{title:'我的看板'}}
 const two={...one,fullPath:'/crm/my-dashboard#my-projects',hash:'#my-projects'}
 assert.equal(rememberRouteTab([one],two).length,1)
})

test('merged page compiles with one project table and separate business and list sections',()=>{
 assert.deepEqual(compiler.compile(source.template.content).errors,[])
 assert.equal((source.template.content.match(/<a-table\s/g)||[]).length,1)
 assert.match(source.template.content,/经营看板/);assert.match(source.template.content,/id="my-projects"/)
 for(const path of ['src/views/eos/crm/myDashboard/index.vue','src/views/eos/crm/myProjects/index.vue'])assert.deepEqual(compiler.compile(compiler.parseComponent(fs.readFileSync(new URL('../'+path,import.meta.url),'utf8')).template.content).errors,[])
})

test('project-only viewers keep project columns and counts without financial widgets',async()=>{
 const vm=instance(async()=>({data:{rows:[{id:1}],summary:{projectCount:5},total:1,canViewBusiness:false,canViewProfit:false}}));await vm.load()
 assert.equal(vm.cards.some(c=>c.key==='settlementAmount'),false);assert.equal(vm.columns.some(c=>c.key==='cash'),false);assert.equal(vm.columns.some(c=>c.key==='commission'),false);assert.equal(vm.total,1);assert.equal(vm.summary.projectCount,5);vm.$destroy()
})

test('money and profit grants independently control the financial table fields',async()=>{
 const vm=instance(async()=>({data:{rows:[],summary:{},canViewBusiness:true,canViewProfit:false}}));await vm.load();assert(vm.columns.some(c=>c.key==='settlement'));assert(vm.columns.some(c=>c.key==='commission'));assert(!vm.columns.some(c=>c.key==='profit'));vm.canViewProfit=true;assert(vm.columns.some(c=>c.key==='profit'));vm.$destroy()
})

test('list state changes preserve period and summary data from the server',async()=>{
 let sent
 const vm=instance(async q=>{sent=q;return {data:{rows:[],summary:{projectCount:8,settlementAmount:1200},total:2,canViewBusiness:true}}})
 vm.query.startMonth='2026-10';vm.query.endMonth='2026-11';vm.query.listStatus='completed';vm.listChanged();await Vue.nextTick();assert.equal(sent.listStatus,'completed');assert.equal(sent.startMonth,'2026-10');assert.equal(vm.summary.projectCount,8);assert.equal(vm.total,2);vm.$destroy()
})

test('period changes keep the list lifecycle filter and reset restores cumulative performing defaults',async()=>{
 const calls=[];const vm=instance(async q=>{calls.push(q);return {data:{}}});vm.query.listStatus='cancelled';vm.period='month';vm.changePeriod();await Vue.nextTick();assert.equal(calls.at(-1).listStatus,'cancelled');assert.match(calls.at(-1).startMonth,/^\d{4}-\d{2}$/)
 vm.reset();await Vue.nextTick();assert.equal(calls.at(-1).listStatus,'active');assert.equal(calls.at(-1).startMonth,undefined);assert.equal(vm.period,'all');vm.$destroy()
})

test('late responses cannot restore old rows or previously revoked money grants',async()=>{
 const a=deferred(),b=deferred();let n=0;const vm=instance(()=>++n===1?a.promise:b.promise)
 const first=vm.load(),second=vm.load();b.resolve({data:{rows:[{id:2}],canViewBusiness:false}});await second;a.resolve({data:{rows:[{id:1}],canViewBusiness:true,canViewProfit:true}});await first;assert.equal(vm.rows[0].id,2);assert.equal(vm.canViewBusiness,false);assert.equal(vm.canViewProfit,false);vm.$destroy()
})

test('rejected requests clear stale financial data and do not leave misleading totals',async()=>{
 const vm=instance(async()=>{throw new Error('无权查看')});vm.rows=[{id:1}];vm.summary={grossMargin:100};vm.canViewBusiness=true;vm.canViewProfit=true;await vm.load();assert.equal(vm.rows.length,0);assert.deepEqual({...vm.summary},{});assert.equal(vm.canViewBusiness,false);assert.equal(vm.canViewProfit,false);vm.$destroy()
})

test('all three relationship cards are clickable and respect destination module permissions',async()=>{
 const contractQuery={ownerUserId:55,contractRelation:'portfolio',portfolioPerspective:'customer',portfolioRole:'owner'}
 const customerQuery={ownerUserId:55,customerRelation:'portfolio',portfolioPerspective:'customer',portfolioRole:'owner'}
 const vm=instance(async()=>({data:{summary:{customerCount:2,contractCount:4,projectCount:3},canViewContracts:true,canViewCustomers:true,contractQuery,customerQuery}}))
 const locations=[];vm.$router={push:route=>{locations.push(route);return Promise.resolve()}};await vm.load()
 await vm.openCard('customerCount');await vm.openCard('contractCount')
 assert.deepEqual(JSON.parse(JSON.stringify(locations)),[{path:'/crm/customers',query:customerQuery},{path:'/crm/contracts/list',query:contractQuery}])
 vm.query.listStatus='active';vm.query.pageNum=5;vm.query.role='owner';vm.query.startMonth='2026-10';let scrolled=false;vm.scrollProjects=()=>{scrolled=true}
 await vm.openCard('projectCount');assert.equal(vm.query.listStatus,'all');assert.equal(vm.query.pageNum,1);assert.equal(vm.query.role,'owner');assert.equal(vm.query.startMonth,'2026-10');assert(scrolled)
 vm.canViewCustomers=false;vm.canViewContracts=false;await vm.openCard('customerCount');await vm.openCard('contractCount');assert.equal(locations.length,2);assert(vm.canOpenCard('projectCount'));assert(!vm.canOpenCard('grossMargin'));vm.$destroy()
})

test('relationship cards render accessible buttons even when their counts are zero',async()=>{
 const start=source.template.content.indexOf('<div class="metric-grid"')
 const end=source.template.content.indexOf('<template v-if="canViewBusiness">',start)
 const compiled=compiler.compile(source.template.content.slice(start,end).trim());assert.deepEqual(compiled.errors,[])
 const vm=instance(async()=>({data:{canViewContracts:true,canViewCustomers:true,summary:{customerCount:0,contractCount:0,projectCount:0}}}));await vm.load()
 vm.$options.render=new Function(compiled.render);vm.$options.staticRenderFns=compiled.staticRenderFns.map(code=>new Function(code))
 const buttons=()=>vm._render().children.flatMap(card=>(card.children||[]).filter(node=>node.tag==='button'))
 assert.deepEqual(buttons().map(button=>button.data.attrs['aria-label']),['查看关联客户','查看关联合同','查看关联项目总数'])
 const clicked=[];vm.openCard=key=>clicked.push(key);buttons().forEach(button=>button.data.on.click());assert.deepEqual(clicked,['customerCount','contractCount','projectCount'])
 vm.canViewCustomers=false;vm.canViewContracts=false;assert.equal(buttons().length,1);vm.$destroy()
})

test('failed and superseded loads cannot retain relationship links from an older user scope',async()=>{
 const first=deferred(),second=deferred();let n=0;const vm=instance(()=>++n===1?first.promise:second.promise)
 const a=vm.load(),b=vm.load();second.resolve({data:{canViewContracts:false,canViewCustomers:false}});await b;first.resolve({data:{canViewContracts:true,canViewCustomers:true,contractQuery:{ownerUserId:1},customerQuery:{ownerUserId:1}}});await a
 assert(!vm.canOpenCard('contractCount'));assert(!vm.canOpenCard('customerCount'));assert.deepEqual({...vm.contractQuery},{})
 vm.$destroy()
 const failure=instance(async()=>{throw new Error('失败')});failure.canViewCustomers=true;failure.customerQuery={ownerUserId:1};failure.canViewContracts=true;failure.contractQuery={ownerUserId:1};await failure.load()
 assert(!failure.canOpenCard('customerCount'));assert(!failure.canOpenCard('contractCount'));assert.deepEqual({...failure.customerQuery},{});failure.$destroy()
})

test('recruitment defaults to recruiting and clearing it explicitly requests all projects',async()=>{
 const sent=[];const vm=instance(async q=>{sent.push({...q});return {data:{}}},'recruitment')
 assert.equal(vm.query.recruitmentRequired,'1');await vm.load();assert.equal(sent.at(-1).recruitmentRequired,'1')
 vm.recruitmentChanged(undefined);await Vue.nextTick();assert.equal(sent.at(-1).recruitmentRequired,'');vm.query.listStatus='completed';vm.reset();await Vue.nextTick();assert.equal(sent.at(-1).recruitmentRequired,'1');assert.equal(vm.query.listStatus,'active');vm.$destroy()
 const delivery=instance(undefined,'delivery');assert.equal(delivery.query.recruitmentRequired,undefined);delivery.$destroy()
})

test('both merged entry points retain legacy filters, space tabs and one dashboard tab',()=>{
 for(const area of ['delivery','recruitment']){
  const route=personalWorkspaceLocation(area,{status:'paused',myRole:'manager',projectId:'9',tab:'jobs'})
  assert.equal(route.path,`/${area}/my-dashboard`);assert.equal(route.hash,'#my-projects');assert.equal(route.query.listStatus,'paused');assert.equal(route.query.role,'manager');assert.equal(route.query.tab,'jobs')
  assert.equal(projectSpaceReturn(area).hash,'#my-projects')
  const one={path:route.path,fullPath:route.path,meta:{}};assert.equal(rememberRouteTab([one],{...one,fullPath:route.path+'#my-projects'}).length,1)
 }
 const routes=personalWorkspaceCompatibilityRoutes([{moduleId:341804},{moduleId:341306}]);assert.equal(routes.length,2)
 assert.deepEqual(routes[0].redirect({query:{status:'draft'}}),personalWorkspaceLocation('delivery',{status:'draft'}))
 assert.equal(personalWorkspaceCompatibilityRoutes([{moduleId:341804},{moduleId:341305}]).length,0);assert.equal(personalWorkspaceCompatibilityRoutes([{moduleId:341002}]).length,0)
})

test('project space opens from the correct business workspace',async()=>{
 for(const area of ['delivery','recruitment']){
  let location;const vm=instance(undefined,area);vm.$router={push:route=>{location=route;return Promise.resolve()}};await vm.openSpace({id:17},'jobs');assert.equal(location.query.from,area);assert.equal(location.query.tab,'jobs');vm.$destroy()
 }
})

test('a cached workspace applies legacy query filters without reacting to other pages',async()=>{
 const sent=[];const vm=instance(async q=>{sent.push({...q});return {data:{}}},'recruitment')
 vm.$route.path='/recruitment/my-dashboard';vm.$route.query={listStatus:'completed',role:'consultant',recruitmentRequired:''}
 vm.$options.watch['$route.query'].call(vm);await Vue.nextTick();assert.equal(sent.length,1);assert.equal(sent[0].listStatus,'completed');assert.equal(sent[0].role,'consultant');assert.equal(sent[0].recruitmentRequired,'')
 vm.$route.path='/delivery/projects/17/space';vm.$route.query={tab:'jobs'};vm.$options.watch['$route.query'].call(vm);await Vue.nextTick();assert.equal(sent.length,1);vm.$destroy()
})

test('a contract drilldown clears stale workspace filters and requests all project states for exactly one contract',async()=>{
 const sent=[];const vm=instance(async q=>{sent.push({...q});return {data:{}}})
 vm.$route.path='/crm/my-dashboard';vm.$route.query={contractId:'21',listStatus:'all'};vm.query.role='owner';vm.query.keyword='旧项目'
 vm.$options.watch['$route.query'].call(vm);await Vue.nextTick();assert.equal(sent.at(-1).contractId,'21');assert.equal(sent.at(-1).listStatus,'all');assert.equal(sent.at(-1).role,undefined);assert.equal(sent.at(-1).keyword,undefined)
 let target;vm.$router={replace:route=>{target=route;return Promise.resolve()}};await vm.clearContractFilter();assert.equal(vm.query.contractId,undefined);assert.deepEqual(target,{path:'/crm/my-dashboard',query:{listStatus:'all'},hash:'#my-projects'});vm.$destroy()
})

test('old department URL maps to the merged staff tab and project-space return preserves safe filters',()=>{
 const routes=deliveryCompatibilityRoutes([{moduleId:341802,path:'/delivery/projects'}]);const legacy=routes.find(r=>r.path==='/delivery/department-dashboard');assert(legacy);assert.deepEqual(legacy.redirect({query:{deptId:'330',startMonth:'2026-10'}}),{path:'/delivery/projects',query:{deptId:'330',startMonth:'2026-10',view:'people'}})
 assert(!deliveryCompatibilityRoutes([{moduleId:341306,path:'/recruitment/my-dashboard'}]).some(r=>r.path==='/delivery/department-dashboard'))
 assert.deepEqual(projectSpaceReturn('delivery-management',false,{returnState:JSON.stringify({userId:7,status:'all',view:'projects',startMonth:'2026-10',redirect:'https://untrusted.test'})}),{path:'/delivery/projects',label:'项目总览',query:{userId:7,status:'all',startMonth:'2026-10',view:'projects'}})
 const base={path:'/delivery/projects',fullPath:'/delivery/projects',meta:{}};assert.equal(rememberRouteTab([base],{...base,fullPath:'/delivery/projects?view=people'}).length,1)
})

test('same project status, common column order and financial boundaries for both dashboards', () => {
  const h=(name,options)=>({name,...options.props})
  const mine=projectListColumns(h,'ProjectListCell',{personal:true, business:true, profit:true, commission:true})
  const dept=projectListColumns(h,'ProjectListCell',{overview:true,business:true,profit:true,commission:true})
  const common=cols=>cols.filter(c=>!['roles','associatedJobs','commission'].includes(c.key)).map(c=>[c.key,c.title])
  assert.deepEqual(common(mine),common(dept))
  assert.equal(mine.find(c=>c.key==='commission').title,'本人提成（元）')
  assert.equal(dept.find(c=>c.key==='commission').title,'人员提成（元）')
  const row={status:'active',managerUserId:1,executionProgress:{status:'pending',assigneeName:'测试执行人',label:'项目待执行'}}
  for(const columns of [mine,dept]){
    const cell=columns.find(c=>c.key==='state').customRender(null,row)
    assert.equal(cell.name,'ProjectListCell')
    assert.equal(projectStep(cell.row).node,'执行办理')
    assert.match(projectStep(cell.row).person,/测试执行人/)
  }
  const restricted=projectListColumns(h,'ProjectListCell',{overview:true,commission:true})
  assert(restricted.some(c=>c.key==='commission'))
  assert(!restricted.some(c=>['settlement','cash','profit','projectNetProfit'].includes(c.key)))
  assert.equal(projectStep({status:'unassigned',managerUserId:1,jobCount:1,readyForAssignment:true}).action,'分配交付人员')
  assert.equal(projectStep({status:'pending',managerUserId:1,canAccept:false}).node,'交付接单')
  assert.equal(projectStep({status:'completed',monthlyProgress:{status:'missing'}}).node,'已结案')
  assert.equal(projectStep({status:'active',pendingWorkflows:[{issue:'missing'}]}).node,'流程待核查')
})
