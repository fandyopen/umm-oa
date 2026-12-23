// A project space has one top-level tab; its query selects the inner page.
// Other pages retain their full URL identity (for example separate form designers).
export function routeTabKey(route) {
  if (route.meta?.reuseTab || ['DeliveryProjectSpace', 'ProjectCostEstimates'].includes(route.name) || /^\/delivery\/projects\/[^/]+\/space\/?$/.test(route.path || '') || route.path === '/delivery/cost-estimates' || ['/crm/my-dashboard','/delivery/my-dashboard','/recruitment/my-dashboard','/delivery/projects'].includes(route.path)) return route.path
  return route.fullPath || route.path
}

export function rememberRouteTab(pages, route) {
  const result = []
  for (const page of [...pages, route]) {
    const key = routeTabKey(page)
    const index = result.findIndex(item => routeTabKey(item) === key)
    const previous = index < 0 ? null : result[index]
    const snapshot = { ...page, meta: { ...page.meta } }
    if (previous?.meta.customTitle && !snapshot.meta.customTitle) snapshot.meta.customTitle = previous.meta.customTitle
    if (index < 0) result.push(snapshot)
    else result.splice(index, 1, snapshot)
  }
  return result
}
