import { can, submitAction } from './runtime'
export { statusInfo, formatTime, eventLabels } from '../../../src/views/eos/delivery/shared'

export const projectRoles = { owner: '我主负责', manager: '项目经理', collaborator: '我协作', jobOwner: '职位负责 / 协作' }
export function canProjectAction(row, action) {
  if (!row || !can('myProjects', action) || ['completed', 'cancelled'].includes(row.status) || row.workflowStatus === 'running') return false
  if (action === 'accept') return !!row.canAccept
  if (['jobs', 'unlink_job', 'assign_job'].includes(action)) return !!row.canManageJobs
  return false
}
export function saveProjectAction(row, action, fields = {}) {
  if (!canProjectAction(row, action)) return Promise.reject(new Error('没有此项目的操作权限，或当前状态不允许办理'))
  return submitAction('myProjects', action, { ...fields, projectId: row.id, revision: row.revision, title: '项目办理：' + row.name })
}
