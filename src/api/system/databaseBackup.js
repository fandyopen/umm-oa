import request from '/src/utils/axios/request.js'

const base = '/system/database-backup'
export const listDatabaseBackups = () => request({ url: base + '/backups', method: 'get' })
export const createDatabaseBackup = () => request({ url: base + '/backups', method: 'post' })
export const deleteDatabaseBackups = names => request({ url: base + '/backups', method: 'delete', data: { names } })
export const renameDatabaseBackup = data => request({ url: base + '/backups/name', method: 'patch', data })
export const listProjectCodeBackups = () => request({ url: base + '/project-code/backups', method: 'get' })
export const createProjectCodeBackup = () => request({ url: base + '/project-code/backups', method: 'post' })
export const deleteProjectCodeBackups = names => request({ url: base + '/project-code/backups', method: 'delete', data: { names } })
export const renameProjectCodeBackup = data => request({ url: base + '/project-code/backups/name', method: 'patch', data })
export const restoreProjectCodeBackup = data => request({ url: base + '/project-code/restore', method: 'post', data })
export const getProjectCodeRestoreStatus = requestId => request({ url: base + '/project-code/restore/' + encodeURIComponent(requestId), method: 'get' })
export const restoreDatabaseBackup = data => request({ url: base + '/restore', method: 'post', data })
export const switchDatabase = data => request({ url: base + '/databases/switch', method: 'post', data })
