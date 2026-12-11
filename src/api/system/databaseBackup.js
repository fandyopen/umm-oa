import request from '/src/utils/axios/request.js'

const base = '/system/database-backup'
export const listDatabaseBackups = () => request({ url: base + '/backups', method: 'get' })
export const createDatabaseBackup = () => request({ url: base + '/backups', method: 'post' })
export const restoreDatabaseBackup = data => request({ url: base + '/restore', method: 'post', data })
export const switchDatabase = data => request({ url: base + '/databases/switch', method: 'post', data })
