import http from '/src/utils/axios/request.js'

const request = options => http({ ...options, silentError: true })

const base = '/system/data-tables'
const url = (table, suffix) => base + '/' + encodeURIComponent(table) + '/' + suffix
export const listDataTables = () => request({ url: base, method: 'get' })
export const listDataPages = () => request({ url: base + '/pages', method: 'get' })
export const getDataTableRelated = (table, data) => request({ url: url(table, 'related'), method: 'post', data })
export const getDataTableStructure = table => request({ url: url(table, 'structure'), method: 'get' })
export const getDataTableRows = (table, params) => request({ url: url(table, 'rows'), method: 'get', params })
export const getDataTableHistory = (table, params) => request({ url: url(table, 'history'), method: 'get', params })
export const getDataTableImpact = (table, data) => request({ url: url(table, 'impact'), method: 'post', data })
export const previewDataTableClear = (table, data) => request({ url: url(table, 'clear/preview'), method: 'post', data })
export const clearDataTable = (table, data) => request({ url: url(table, 'clear'), method: 'delete', data })
export const previewDataTableClearRelated = (table, relatedTable, data) => request({ url: `${url(table, 'clear/related')}/${encodeURIComponent(relatedTable)}`, method: 'post', data })
export const deleteDataTableClearRelated = (table, relatedTable, data) => request({ url: `${url(table, 'clear/related')}/${encodeURIComponent(relatedTable)}`, method: 'delete', data })
export const previewDataTableClearCascade = (table, relatedTable, data) => request({ url: `${url(table, 'clear/cascade/preview')}/${encodeURIComponent(relatedTable)}`, method: 'post', data })
export const deleteDataTableClearCascade = (table, relatedTable, data) => request({ url: `${url(table, 'clear/cascade')}/${encodeURIComponent(relatedTable)}`, method: 'delete', data })
export const previewDataTableClearAllCascade = (table, data) => request({ url: url(table, 'clear/cascade-preview'), method: 'post', data })
export const forceDataTableClearCascade = (table, data) => request({ url: url(table, 'clear/cascade'), method: 'delete', data })
export const saveDataTableRow = (table, data, create) => request({ url: url(table, 'rows'), method: create ? 'post' : 'put', data })
export const deleteDataTableRow = (table, data) => request({ url: url(table, 'rows'), method: 'delete', data })
