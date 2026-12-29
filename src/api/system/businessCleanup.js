import http from '/src/utils/axios/request.js'
const base = '/system/business-cleanup'
const request = options => http({ silentError: true, timeout: 180000, ...options })
export const cleanupPages = () => request({ url: base + '/pages' })
export const cleanupRows = (key, params) => request({ url: `${base}/pages/${encodeURIComponent(key)}/rows`, params })
export const previewBusinessCleanup = (key, data) => request({ url: `${base}/pages/${encodeURIComponent(key)}/preview`, method: 'post', data })
export const executeBusinessCleanup = (key, data) => request({ url: `${base}/pages/${encodeURIComponent(key)}/execute`, method: 'post', data })
export const businessCleanupHistory = () => request({ url: base + '/history' })
export const restoreBusinessCleanup = id => request({ url: `${base}/history/${encodeURIComponent(id)}/restore`, method: 'post' })
export const downloadBusinessCleanup = id => request({ url: `${base}/history/${encodeURIComponent(id)}/backup`, responseType: 'blob' })
export const previewProjectDeletion = id => request({ url: `${base}/projects/${encodeURIComponent(id)}/preview` })
export const executeProjectDeletion = (id, data) => request({ url: `${base}/projects/${encodeURIComponent(id)}/execute`, method: 'post', data })
export const previewHandoverDeletion = id => request({ url: `${base}/handovers/${encodeURIComponent(id)}/preview` })
export const executeHandoverDeletion = (id, data) => request({ url: `${base}/handovers/${encodeURIComponent(id)}/execute`, method: 'post', data })
