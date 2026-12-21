import test from 'node:test'
import assert from 'node:assert/strict'
import { routeTabKey, rememberRouteTab } from '../src/utils/multiTab.js'

const space = (id, tab) => ({name:'DeliveryProjectSpace',path:`/delivery/projects/${id}/space`,fullPath:`/delivery/projects/${id}/space?tab=${tab}`,meta:{title:'项目空间'}})

test('project inner tabs and filters reuse one top-level tab and remember the latest URL',()=>{
  let pages=[]
  for(const tab of ['overview','handover','jobs','progress','people','finance','overview'])pages=rememberRouteTab(pages,space(20,tab))
  assert.equal(pages.length,1);assert.equal(routeTabKey(pages[0]),'/delivery/projects/20/space');assert.equal(pages[0].fullPath,'/delivery/projects/20/space?tab=overview')
})
test('different projects retain separate tabs and stable custom titles',()=>{
  const one=space(14,'progress');one.meta.customTitle='项目：小象挂靠100'
  const two=space(20,'jobs');two.meta.customTitle='项目：需要招聘'
  const pages=rememberRouteTab([one,two],space(14,'people'))
  assert.equal(pages.length,2);assert.equal(pages[0].meta.customTitle,'项目：小象挂靠100');assert.equal(pages[1].meta.customTitle,'项目：需要招聘');assert.match(pages[0].fullPath,/tab=people$/)
})
test('already-open project duplicates collapse without merging independent pages',()=>{
  const designer = id => ({path:'/processDesign',fullPath:'/processDesign?id='+id,meta:{title:'流程设计'}})
  const pages=rememberRouteTab([space(20,'jobs'),designer(1),space(20,'progress'),designer(2)],space(20,'people'))
  assert.equal(pages.length,3);assert.deepEqual(pages.slice(1).map(routeTabKey),['/processDesign?id=1','/processDesign?id=2'])
})
test('tab snapshots isolate metadata and preserve query and hash when a user returns',()=>{
  const route=space(14,'progress');route.fullPath+='&jobId=14#candidate'
  const [page]=rememberRouteTab([],route);page.meta.customTitle='项目：修改标题'
  assert.equal(route.meta.customTitle,undefined);assert.equal(page.fullPath,'/delivery/projects/14/space?tab=progress&jobId=14#candidate')
})

test('project estimate filters share one page while remembering the selected project',()=>{
  const page=id=>({name:'ProjectCostEstimates',path:'/delivery/cost-estimates',fullPath:'/delivery/cost-estimates?projectId='+id,meta:{title:'项目费用测算'}})
  const pages=rememberRouteTab([page(14)],page(20))
  assert.equal(pages.length,1);assert.equal(pages[0].fullPath,'/delivery/cost-estimates?projectId=20')
})
