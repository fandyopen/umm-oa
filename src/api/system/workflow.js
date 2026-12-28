import request from '/src/utils/axios/request.js'

export const listWorkflowConfigurations = params => request({ url: '/system/workflows', method: 'get', params })
export const listTodoMessageFlows = () => request({ url: '/system/workflows/todo-messages', method: 'get' })
export const getWorkflowConfiguration = params => request({ url: '/system/workflows/detail', method: 'get', params })
export const renameWorkflowConfiguration = data => request({ url: '/system/workflows/name', method: 'put', data })
export const saveWorkflowSettings = data => request({ url: '/system/workflows/settings', method: 'put', data })
export const getApplicationCenter = () => request({ url: '/workflow/applications', method: 'get' })
export const getSalaryApplications = () => request({ url: '/workflow/applications/salary-options', method: 'get' })
export const setApplicationFavorite = data => request({ url: '/workflow/applications/favorite', method: 'put', data })
export const listWorkflowOrders = params => request({ url: '/system/workflows/orders', method: 'get', params })
export const getWorkflowOrder = params => request({ url: '/system/workflows/orders/detail', method: 'get', params })
export const cancelWorkflowOrder = (instanceId, data = {}) => request({ url: `/system/workflows/orders/${encodeURIComponent(instanceId)}/cancel`, method: 'post', data })

export const getWorkflowCatalogOptions = params => request({ url: '/system/workflows/catalog/options', method: 'get', params })
export const createWorkflowCatalog = data => request({ url: '/system/workflows/catalog', method: 'post', data })
export const getWorkflowCatalog = id => request({ url: '/system/workflows/catalog/' + encodeURIComponent(id), method: 'get' })
export const saveWorkflowCatalog = (id, data) => request({ url: '/system/workflows/catalog/' + encodeURIComponent(id), method: 'put', data })
export const associateWorkflowCatalog = (id, data) => request({ url: '/system/workflows/catalog/' + encodeURIComponent(id) + '/associate', method: 'post', data })
