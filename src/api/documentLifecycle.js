import request from '/src/utils/axios/request.js'
const endpoint = (type, id) => `/project/document-lifecycle/${type}/${id}`
export const previewDocumentVoid = (type, id) => request({ url: endpoint(type, id) + '/void-preview', method: 'get' })
export const executeDocumentVoid = (type, id, data) => request({ url: endpoint(type, id) + '/void', method: 'post', data })
export const withdrawDocument = (type, id, data) => request({ url: endpoint(type, id) + '/withdraw', method: 'post', data })
