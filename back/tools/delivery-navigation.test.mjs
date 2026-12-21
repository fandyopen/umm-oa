import test from 'node:test'
import assert from 'node:assert/strict'
import { deliveryCompatibilityRoutes } from '../../src/utils/deliveryNavigation.js'

test('the retired overview URL preserves project, action, filters and hash for an authorized project viewer',()=>{
 const routes=[{path:'/delivery',children:[{moduleId:341802,path:'projects'}]}]
 const entries=deliveryCompatibilityRoutes(routes)
 const legacy=entries.find(route=>route.path==='/delivery/overview')
 assert.equal(entries.find(route=>route.name==='DeliveryProjectSpace').hidden,true)
 const query={projectId:'19',tab:'workforce',assign:'1',userId:'7',serviceType:'full_risk_transfer',recruitmentRequired:'0'}
 assert.equal(legacy.path,'/delivery/overview');assert.equal(legacy.hidden,true)
 assert.deepEqual(legacy.redirect({query,hash:'#services'}),{path:'/delivery/projects',query,hash:'#services'})
})
test('compatibility routing does not expose a project entry to a user without that module',()=>{
 assert.deepEqual(deliveryCompatibilityRoutes([{path:'/delivery',children:[{moduleId:341803,path:'people'}]}]),[])
})
test('customized canonical paths remain authoritative and an existing legacy route is not duplicated',()=>{
 assert.equal(deliveryCompatibilityRoutes([{moduleId:341802,path:'/work/projects'}]).find(route=>route.path==='/delivery/overview').redirect({query:{}}).path,'/work/projects')
 assert.equal(deliveryCompatibilityRoutes([{path:'/delivery',children:[{moduleId:341802,path:'projects'},{moduleId:341801,path:'overview'}]}]).filter(route=>route.path==='/delivery/overview').length,0)
})

test('personal project roles receive the hidden project-space route under project management',()=>{
 const routes=deliveryCompatibilityRoutes([{path:'/delivery',children:[{moduleId:341305,path:'my-projects'}]}])
 assert.equal(routes.length,1);assert.equal(routes[0].moduleId,341305);assert.equal(routes[0].hidden,true)
})
