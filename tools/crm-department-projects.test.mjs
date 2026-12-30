import test from 'node:test'
import { departmentMemberTree } from '../src/utils/departmentMembers.js'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import { createRequire } from 'node:module'
import { projectStatuses, statusInfo, projectLifecycleStatus, formatTime } from '../src/views/eos/delivery/shared.js'
import { displayContractStatus } from '../src/views/eos/crm/contract/shared.js'
import { projectSpaceLocation, projectSpaceReturn } from '../src/utils/projectPortfolio.js'

const require=createRequire(import.meta.url),compiler=require('vue-template-compiler'),Vue=require('vue')
const read=file=>fs.readFileSync(new URL('../'+file,import.meta.url),'utf8')
const parsed=compiler.parseComponent(read('src/views/eos/components/DepartmentProjectList.vue'))
function list(fetcher=async()=>({data:{}}),filters={}){
  const dependencies={getCrmDepartmentProjects:fetcher,projectStatuses,statusInfo,projectLifecycleStatus,formatTime,displayContractStatus,projectSpaceLocation}
  const options=new Function(...Object.keys(dependencies),parsed.script.content.replace(/^import .*$/gm,'').replace('export default','return'))(...Object.values(dependencies))
  const vm=new Vue({...options,created:undefined,propsData:{options:{users:[{id:31,name:'销售1',deptId:326},{id:32,name:'销售2',deptId:328,deptPath:[{id:327,name:'线索业务部'},{id:328,name:'业务部'}]}]}}})
  Object.assign(vm.query,filters)
  return vm
}

test('department projects use their own department and period filters',async()=>{
  const requests=[],vm=list(async q=>{requests.push(q);return {data:{rows:[{id:24}],total:21,canViewProfit:true,canViewCommission:false}}},{deptId:326,userId:31,customerId:5,startMonth:'2026-11',endMonth:'2026-12'})
  await vm.load()
  assert.equal(requests[0].deptId,326);assert.equal(requests[0].userId,31);assert.equal(requests[0].customerId,5)
  assert.equal(requests[0].startMonth,'2026-11');assert.equal(requests[0].status,'active');assert.equal(requests[0].tenantId,undefined)
  assert.equal(vm.pagination.total,21);assert.equal(vm.rows[0].id,24);assert(vm.columns.some(c=>c.key==='profit'));assert(!vm.columns.some(c=>c.key==='commission'))
  vm.$destroy()
})

test('project search and pagination preserve their scope and reset clears only the project card',async()=>{
  const requests=[],vm=list(async q=>{requests.push(q);return {data:{}}},{deptId:326,userId:31})
  vm.query.keyword='合同333';vm.query.pageNum=4;await vm.search()
  assert.equal(requests.at(-1).pageNum,1);assert.equal(requests.at(-1).keyword,'合同333')
  await vm.changePage({current:3,pageSize:20});assert.equal(requests.at(-1).pageNum,3);assert.equal(requests.at(-1).userId,31)
  await vm.reset();assert.equal(requests.at(-1).keyword,'');assert.equal(requests.at(-1).status,'active');assert.equal(requests.at(-1).deptId,undefined)
  vm.$destroy()
})

test('changing the project department clears its previous person and resets project pagination',async()=>{
  const requests=[],vm=list(async q=>{requests.push(q);return {data:{}}},{deptId:326,startMonth:'2026-11'})
  vm.query.pageNum=8;vm.query.userId=31;vm.query.deptId=327;vm.query.startMonth='2026-12';await vm.changeDepartment()
  assert.equal(vm.query.pageNum,1);assert.equal(requests.at(-1).startMonth,'2026-12');assert.equal(requests.at(-1).userId,undefined)
  assert.match(parsed.template.content, /:members="options.users \|\| \[\]" :root-id="query.deptId"/)
  const tree=departmentMemberTree(vm.options.users,{rootId:vm.query.deptId})
  assert.equal(tree.length,1);assert.equal(tree[0].children[0].children[0].value,32);vm.$destroy()
})

test('the department project count can locate the same scope in the independent project card',async()=>{
  const requests=[],vm=list(async q=>{requests.push(q);return {data:{}}},{deptId:326,userId:31,endMonth:'2026-12'})
  vm.query.keyword='旧搜索';vm.query.recruitmentRequired='1';await vm.showAll({deptId:326,userId:31,endMonth:'2026-12',tenantId:2})
  assert.equal(requests.at(-1).status,'all');assert.equal(requests.at(-1).keyword,'');assert.equal(requests.at(-1).recruitmentRequired,undefined)
  assert.equal(requests.at(-1).userId,31);assert.equal(requests.at(-1).endMonth,'2026-12');assert.equal(requests.at(-1).tenantId,undefined);vm.$destroy()
})

test('stale department project responses cannot restore old rows or profit permissions',async()=>{
  const pending=[],vm=list(()=>new Promise(resolve=>pending.push(resolve)))
  const old=vm.load(),next=vm.load()
  pending[1]({data:{rows:[{id:2}],total:1,canViewProfit:false}});await next
  pending[0]({data:{rows:[{id:1}],total:9,canViewProfit:true}});await old
  assert.equal(vm.rows[0].id,2);assert.equal(vm.total,1);assert.equal(vm.canViewProfit,false);vm.$destroy()
})

test('failed loads clear project data and hide ungranted financial columns',async()=>{
  const vm=list(async()=>{throw new Error('没有部门看板权限')});vm.rows=[{id:1}];vm.total=8;vm.canViewProfit=true;vm.canViewCommission=true
  await vm.load();assert.equal(vm.rows.length,0);assert.equal(vm.total,0);assert.equal(vm.error,'没有部门看板权限')
  assert(!vm.columns.some(c=>['profit','netProfit','commission'].includes(c.key)));vm.$destroy()
})

test('department projects open the shared space only with permission and return to the department board',async()=>{
  const vm=list(),destinations=[];vm.$router={push:async target=>destinations.push(target)}
  await vm.openSpace({id:24,canOpenSpace:false});assert.equal(destinations.length,0)
  await vm.openSpace({id:24,canOpenSpace:true});assert.deepEqual(destinations[0],{path:'/delivery/projects/24/space',query:{tab:'overview',from:'customer-board'}})
  assert.equal(projectSpaceReturn(destinations[0].query.from).path,'/crm/sales-performance')
  assert.equal(vm.state({status:'pending'}).label,'履约中');assert.equal(vm.contractState({contractStatus:'approved'}).label,'待签署')
  vm.$destroy()
})

test('the department board and new project list compile and use a GET endpoint',()=>{
  for(const file of ['src/views/eos/components/DepartmentProjectList.vue','src/views/eos/components/DepartmentProfitBoard.vue','src/views/eos/crm/salesPerformance/index.vue']){
    const component=compiler.parseComponent(read(file));assert.deepEqual(compiler.compile(component.template.content).errors,[],file)
  }
  const api=read('src/api/personalDashboard.js').replace(/^import .*$/gm,'').replace(/export const /g,'const ')
  const request=new Function('request',api+';return getCrmDepartmentProjects') (config=>config)({status:'active'})
  assert.equal(request.url,'/project/department-dashboard/customer/projects');assert.equal(request.method,'get')
})
