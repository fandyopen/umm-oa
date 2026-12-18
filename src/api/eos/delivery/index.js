import request from '/src/utils/axios/request.js'

export const deliveryRequest = (path, params) => request({ url: '/project/delivery' + path, method: 'get', params })
export const saveServiceJob = (projectId, jobId, data) => request({ url: `/project/delivery/projects/${projectId}/service-jobs${jobId ? '/' + jobId : ''}`, method: jobId ? 'put' : 'post', data })
export const completeServiceJob = (projectId, jobId, data) => request({ url: `/project/delivery/projects/${projectId}/service-jobs/${jobId}/complete`, method: 'post', data })
