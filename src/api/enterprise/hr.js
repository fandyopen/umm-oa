import request from '/src/utils/axios/request.js'
export const hr = (path, method = 'get', data, inlineErrors = false) => request({
  silentError: inlineErrors,
  preserveErrorData: inlineErrors,
  url: '/project/hr' + path,
  method,
  ...(method === 'get' ? { params: data } : { data })
})
