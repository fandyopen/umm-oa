import request from '/src/utils/axios/request.js'

const base = perspective => '/project/my-dashboard/' + (perspective === 'customer' ? 'customer' : 'delivery')
export const getPersonalDashboard = (perspective, params) => request({ url: base(perspective), method: 'get', params })
export const getPersonalProject = (perspective, id, params) => request({ url: base(perspective) + '/projects/' + id, method: 'get', params })
