import request from '/src/utils/axios/request.js'

export const deliveryRequest = (path, params) => request({ url: '/project/delivery' + path, method: 'get', params })
