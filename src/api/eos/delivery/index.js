import request from '/src/utils/axios/request.js'

export const deliveryRequest = (path, params) => request({ url: '/project/delivery' + path, method: 'get', params })
export const handoverRequest = (path, method = 'get', data) => request({ url: '/project/delivery' + path, method, ...(method === 'get' ? { params: data } : { data }) })
export const workforceRequest = (project, path = '', method = 'get', data) => request({ url: `/project/delivery/projects/${project}${path}`, method, ...(method === 'get' ? { params: data } : { data }) })
export const saveServiceJob = (projectId, jobId, data) => request({ url: `/project/delivery/projects/${projectId}/service-jobs${jobId ? '/' + jobId : ''}`, method: jobId ? 'put' : 'post', data })
export const completeServiceJob = (projectId, jobId, data) => request({ url: `/project/delivery/projects/${projectId}/service-jobs/${jobId}/complete`, method: 'post', data })
