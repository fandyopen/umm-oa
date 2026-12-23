export const myProjectRoles = [
  ['sales','销售负责人'],['manager','项目负责人'],['owner','交付负责人'],['handler','办事负责人'],
  ['collaborator','协作人员'],['jobOwner','职位负责人'],['consultant','招聘顾问'],['creator','创建人']
].map(([code,label]) => ({code,label}))
const entries = {
  customer: {path:'/crm/my-dashboard',label:'我的看板',hash:'#my-projects'}, delivery: {path:'/delivery/my-dashboard',label:'经营看板',hash:'#my-projects'}, recruitment: {path:'/recruitment/my-dashboard',label:'我的看板',hash:'#my-projects'},
  'customer-dashboard': {path:'/crm/my-dashboard',label:'我的看板'}, 'delivery-dashboard': {path:'/delivery/my-dashboard',label:'经营看板'}, 'recruitment-dashboard': {path:'/recruitment/my-dashboard',label:'我的看板'},
  'customer-board': {path:'/crm/sales-performance',label:'部门看板'}, 'delivery-management': {path:'/delivery/projects',label:'项目总览'}, 'delivery-board': {path:'/delivery/projects',label:'项目总览',query:{view:'people'}}, 'recruitment-board': {path:'/recruitment/monitor',label:'部门看板'}
}
export function projectSpaceLocation(id, source, tab = 'overview') {
  return {path:`/delivery/projects/${encodeURIComponent(id)}/space`,query:{tab,from:entries[source]?source:'delivery'}}
}
export function projectSpaceReturn(source, personal = true, routeQuery = {}) {
  if(source==='delivery-management'){
    let state={};try{state=JSON.parse(routeQuery.returnState||'{}')}catch(_){}
    const keys=['keyword','deptId','userId','customerId','contractId','status','recruitmentStage','recruitmentRequired','serviceType','startMonth','endMonth','mine','overdue','view','pageNum','pageSize']
    const query=Object.fromEntries(keys.filter(key=>typeof state[key]==='string'||typeof state[key]==='number').map(key=>[key,state[key]]))
    return {...entries['delivery-management'],query}
  }
  return entries[source] || (personal ? entries.delivery : {path:'/delivery/projects',label:'项目总览'})
}

export function crmWorkspaceLocation(query = {}) { return personalWorkspaceLocation('customer',query) }

export function personalWorkspaceLocation(perspective, query = {}) {
  const mapped = { ...query }
  if (mapped.status && !mapped.listStatus) mapped.listStatus = mapped.status
  if (mapped.myRole && !mapped.role) mapped.role = mapped.myRole
  delete mapped.status
  delete mapped.myRole
  return { path: entries[perspective]?.path || entries.delivery.path, query: mapped, hash: '#my-projects' }
}

export function crmWorkspaceCompatibilityRoutes(routes) {
  let enabled = false, existing = false
  const visit = items => items.forEach(item => {
    if (Number(item.moduleId) === 341207) enabled = true
    if (Number(item.moduleId) === 341208) existing = true
    if (item.children) visit(item.children)
  })
  visit(routes)
  return enabled && !existing ? [{ path: '/crm/my-projects', name: 'LegacyCrmMyProjects', hidden: true, component: 'RouteView', moduleId: 341207, meta: {title:'我的看板'}, redirect: to => crmWorkspaceLocation(to.query) }] : []
}

export function personalWorkspaceCompatibilityRoutes(routes) {
  const modules = new Set()
  const visit = items => items.forEach(item => { modules.add(Number(item.moduleId)); if (item.children) visit(item.children) })
  visit(routes)
  return [{area:'delivery',dashboard:341804,legacy:341305,title:'经营看板'}, {area:'recruitment',dashboard:341306,legacy:341307,title:'我的看板'}]
    .filter(spec => modules.has(spec.dashboard) && !modules.has(spec.legacy))
    .map(spec => ({path:`/${spec.area}/my-projects`,name:`Legacy${spec.area}MyProjects`,hidden:true,component:'RouteView',moduleId:spec.dashboard,meta:{title:spec.title},redirect:to=>personalWorkspaceLocation(spec.area,to.query)}))
}
