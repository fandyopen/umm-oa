// Add the old URL only for users who can access the surviving project module.
export function deliveryCompatibilityRoutes(routes) {
  let target = '', personal = '', legacy = false
  const visit = (items, parent = '') => items.forEach(item => {
    const path = item.path?.startsWith('/') ? item.path : parent + '/' + (item.path || '')
    if (Number(item.moduleId) === 341802) target = path
    if (Number(item.moduleId) === 341305) personal = path
    if (path === '/delivery/overview') legacy = true
    if (item.children) visit(item.children, path)
  })
  visit(routes)
  if (!target&&!personal) return []
  const space={path:'/delivery/projects/:id/space',name:'DeliveryProjectSpace',component:'eos/delivery/space/index',moduleId:target?341802:341305,hidden:true,meta:{title:'项目空间'}}
  if(legacy||!target)return [space]
  return [space,{
    path: '/delivery/overview', name: 'LegacyDeliveryOverview', component: 'RouteView', hidden: true,
    meta: { title: '项目总览' },
    redirect: to => ({ path: target, query: to.query, hash: to.hash })
  }]
}
