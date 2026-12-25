// Add the old URL only for users who can access the surviving project module.
export function deliveryCompatibilityRoutes(routes) {
  let target = '', personal = '', reader = 0, spaceAccess = false, legacy = false
  const visit = (items, parent = '') => items.forEach(item => {
    const path = item.path?.startsWith('/') ? item.path : parent + '/' + (item.path || '')
    if (Number(item.moduleId) === 341802) target = path
    if (Number(item.moduleId) === 341305) personal = path
    if (Number(item.moduleId) === 341808) spaceAccess = true
    if ([341208,341307,341207,341804,341306,341112,341805,341304].includes(Number(item.moduleId))) reader = reader || Number(item.moduleId)
    if (path === '/delivery/overview') legacy = true
    if (item.children) visit(item.children, path)
  })
  visit(routes)
  if (!target&&!personal&&!reader&&!spaceAccess) return []
  const space={path:'/delivery/projects/:id/space',name:'DeliveryProjectSpace',component:'eos/delivery/space/index',moduleId:spaceAccess?341808:target?341802:personal?341305:reader,hidden:true,meta:{title:'项目空间'}}
  const reporting=target?[{path:'/delivery/department-dashboard',name:'LegacyDeliveryDepartmentDashboard',component:'RouteView',moduleId:341802,hidden:true,meta:{title:'项目总览'},redirect:to=>({path:target,query:{...to.query,view:'people'}})}]:[]
  if(legacy||!target)return [space,...reporting]
  return [space,...reporting,{
    path: '/delivery/overview', name: 'LegacyDeliveryOverview', component: 'RouteView', hidden: true,
    meta: { title: '项目总览' },
    redirect: to => ({ path: target, query: to.query, hash: to.hash })
  }]
}
