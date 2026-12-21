import request from '/src/utils/axios/request.js'
const base = '/project/delivery/cost-estimates'
export const estimateOptions = () => request({ url: base + '/options' })
export const estimateProject = id => request({ url: `${base}/projects/${id}` })
export const listEstimates = params => request({ url: base, params })
export const getEstimate = id => request({ url: `${base}/${id}` })
export const saveEstimate = (id, data) => request({ url: base + (id ? '/' + id : ''), method: id ? 'put' : 'post', data })
export const removeEstimate = row => request({ url: `${base}/${row.id}`, method: 'delete', params: { revision: row.revision } })
export const estimatePayrollSource = (project, serviceMonth) => request({ url: `${base}/projects/${project}/payroll-source`, params: { serviceMonth } })
