import request from '/src/utils/axios/request.js'
export const hr = (path, method = 'get', data, inlineErrors = false) => request({
  silentError: inlineErrors,
  preserveErrorData: inlineErrors,
  // A full payroll includes attendance, commission links and the audit snapshot.
  ...(method === 'post' && /^\/payroll(?:\/\d+\/recalculate)?$/.test(path) ? { timeout: 120000 } : {}),
  url: '/project/hr' + path,
  method,
  ...(method === 'get' ? { params: data } : { data })
})
