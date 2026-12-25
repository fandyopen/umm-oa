import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import compiler from 'vue-template-compiler'
import { parse } from '@babel/parser'
import { contractProjectsLocation,contractHandoverLocation } from '../src/utils/projectPortfolio.js'

const read=file=>fs.readFileSync(new URL('../'+file,import.meta.url),'utf8')
const contractFile='src/views/eos/crm/contract/modules/ContractWorkspace.vue'
const customerFile='src/views/eos/crm/customer/index.vue'
function contracts(route){
 const script=compiler.parseComponent(read(contractFile)).script.content.replace(/^import .*$/gm,'').replace('export default','return')
 const dependencies={withModuleContexts:()=>({}),crmModules:{contract:{component:'eos/crm/contract/index'}},contractProjectsLocation,contractHandoverLocation,ContractLifecycleDialog:{},ContractApprovalButton:{},ContractNameDialog:{},contractStatuses:[],statusColors:{},money:()=>'',contractServiceSummary:()=>'',displayContractStatus:()=>'',normalizeContractId:value=>Number(value)||null}
 const options=new Function(...Object.keys(dependencies),script)(...Object.values(dependencies))
 const vm={$route:{path:'/crm/contracts/list',query:route},detailTab:'overview',$set:(o,k,v)=>{o[k]=v},$delete:(o,k)=>{delete o[k]}}
 Object.assign(vm,options.data.call(vm),options.methods);vm.$options=options;vm.loads=[];vm.load=()=>{vm.loads.push({...vm.query,pageNum:vm.pageNum})};return vm
}
function customerMethod(name){
 const script=compiler.parseComponent(read(customerFile)).script.content
 const component=parse(script,{sourceType:'module',plugins:['jsx']}).program.body.find(node=>node.type==='ExportDefaultDeclaration').declaration
 const method=component.properties.find(node=>node.key.name==='methods').value.properties.find(node=>node.key?.name===name)
 return new Function('return ({'+script.slice(method.start,method.end)+'})')()[name]
}

test('cached contract page opens the person portfolio with all statuses and the first page',async()=>{
 const vm=contracts({ownerUserId:'55',contractRelation:'portfolio',portfolioPerspective:'customer',portfolioRole:'owner',portfolioRecruitmentRequired:'0'})
 vm.query.status='active';vm.query.keyword='过期条件';vm.query.includeDeleted=true;vm.pageNum=9;await vm.readRoute()
 assert.equal(vm.query.ownerUserId,55);assert.equal(vm.query.contractRelation,'portfolio');assert.equal(vm.query.status,undefined);assert.equal(vm.query.includeDeleted,false);assert.equal(vm.query.keyword,'');assert.equal(vm.pageNum,1);assert.equal(vm.loads[0].portfolioRole,'owner');assert.equal(vm.loads[0].portfolioRecruitmentRequired,'0')
 vm.$route.query={ownerUserId:'56'};await vm.readRoute();assert.equal(vm.query.ownerUserId,56);assert.equal(vm.query.contractRelation,'owner');assert.equal(vm.query.portfolioRole,undefined)
 vm.ownerChanged();assert.equal(vm.loads.at(-1).contractRelation,'owner')
})

test('leaving a cached contract list for contract-filtered projects cannot reopen the contract drawer',()=>{
 const vm=contracts({contractId:'21'});let calls=0;vm.readRoute=()=>{calls++}
 vm.$route={path:'/crm/my-dashboard',meta:{component:'eos/crm/myDashboard/index'},query:{contractId:'21',listStatus:'all'}};vm.$options.watch['$route.query'].handler.call(vm);assert.equal(calls,0)
 vm.$route={path:'/crm/contracts/list',meta:{component:'eos/crm/contract/index'},query:{contractId:'21'}};vm.$options.watch['$route.query'].handler.call(vm);assert.equal(calls,1)
})

test('contract list project column navigates within the server scope only when projects are linked',async()=>{
 const vm=contracts({}),routes=[];vm.$store={getters:{addRouters:[{path:'/crm/my-dashboard',component:'eos/crm/myDashboard/index'},{path:'/delivery/projects',component:'eos/delivery/projects/index'}]}};vm.$message={warning:()=>assert.fail('unexpected warning'),error:()=>assert.fail('unexpected error')};vm.$router={resolve:target=>({route:{path:target.path}}),push:async target=>routes.push(target)}
 const columns=vm.$options.computed.columns.call(vm);assert.equal(columns.findIndex(column=>column.title==='关联项目'),columns.findIndex(column=>column.title==='负责人')+1)
 await vm.openProjects({id:21,canViewProjects:true,projectPerspective:'customer',projectCount:0});assert.deepEqual(routes,[])
 await vm.openProjects({id:21,canViewProjects:true,projectPerspective:'customer',projectCount:2});assert.deepEqual(routes,[{path:'/crm/my-dashboard',query:{contractId:'21',listStatus:'all'},hash:'#my-projects'}])
 assert.equal(contractProjectsLocation(vm.$store.getters.addRouters,21,'unknown'),null)
})

test('contract list handover guidance warns for blocked states and offers existing drafts before creating',async()=>{
 const vm=contracts({}),sent=[],warnings=[];vm.$store={getters:{addRouters:[{path:'/delivery/handovers',component:'eos/delivery/handovers/index'}]}};vm.$message={warning:message=>warnings.push(message),error:()=>assert.fail('unexpected error')};vm.$router={resolve:target=>({route:{path:target.path}}),push:async target=>sent.push(target)}
 vm.openHandover({id:21,canCreateHandover:false,handoverBlockedReason:'签署生效后可创建交接单'});assert.deepEqual(warnings,['签署生效后可创建交接单']);assert.equal(sent.length,0)
 const record={id:21,canCreateHandover:true,handoverDraftCount:2,handoverDraftId:8};vm.openHandover(record);assert.equal(vm.handoverChoice,record);assert.equal(sent.length,0)
 await vm.goHandover(record,8);assert.deepEqual(sent.pop(),{path:'/delivery/handovers',query:{contractId:'21',handoverId:'8',editDraft:'1'}});assert.equal(vm.handoverChoice,null)
 await vm.openHandover({...record,handoverDraftCount:0});assert.deepEqual(sent.pop(),{path:'/delivery/handovers',query:{contractId:'21',create:'1'}})
})

test('customer drilldown discards stale filters and never opens an arbitrary detail dialog',()=>{
 const query={ownerUserId:'55',customerRelation:'portfolio',portfolioPerspective:'customer',portfolioRole:'owner',portfolioRecruitmentRequired:'0'}
 let refreshed=0;const vm={$route:{path:'/crm/customers',query},queryParam:{name:'旧客户',industry:'旧行业'},activePool:'public',$refs:{table:{refresh:first=>{assert.equal(first,true);refreshed++}}},$set:(o,k,v)=>{o[k]=v},$nextTick:fn=>fn(),handleDetail:()=>assert.fail('portfolio entry must open the list')}
 customerMethod('readCustomerRoute').call(vm);assert.equal(vm.activePool,'mine');assert.deepEqual(vm.queryParam,query);assert.equal(refreshed,1)
 vm.$route.query={};customerMethod('readCustomerRoute').call(vm);assert.deepEqual(vm.queryParam,{})
 let location;vm.$route.query={...query,keep:'yes'};vm.$router={replace:route=>{location=route}};customerMethod('clearCustomerLink').call(vm);assert.deepEqual(location,{path:'/crm/customers',query:{keep:'yes'}})
})

test('customer detail links still locate a single customer independently of portfolio links',()=>{
 let detail;const vm={$route:{query:{customerId:'31',tab:'followups'}},queryParam:{},$refs:{},$nextTick:fn=>fn(),handleDetail:(...args)=>{detail=args}}
 customerMethod('readCustomerRoute').call(vm);assert.deepEqual(vm.queryParam,{customerId:31});assert.deepEqual(detail,[{id:31},'followups'])
})
