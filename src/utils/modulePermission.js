import { getModuleActionConfiguration } from './moduleActionConfig.js'

export function moduleActionPermission(meta, action) {
  if (!meta || !meta.moduleId || !action) {
    return ''
  }
  const perms = meta.perms || ''
  const configuration = getModuleActionConfiguration(meta.moduleId, action)
  if (configuration && configuration.permissionCode) return configuration.permissionCode
  if (perms.endsWith(':list')) {
    return perms.slice(0, -5) + ':' + action
  }
  if (action === 'manage' && perms) {
    return perms
  }
  return `module:${meta.moduleId}:${action}`
}

export function hasModuleAction(permissions, meta, action) {
  const configuration = meta && getModuleActionConfiguration(meta.moduleId, action)
  if (configuration && String(configuration.status) !== '0') return false
  const permission = moduleActionPermission(meta, action)
  if (!permission) {
    return false
  }
  const granted = permissions || []
  const moduleManage = `module:${meta.moduleId}:manage`
  const independentRead = ['access', 'view_projects', 'view_department', 'view_business', 'view_profit', 'view_commission', 'salary_view', 'salary_export', 'contact', 'preview', 'reconcile', 'export', 'download', 'workforce_export', 'view_space', 'view_handover', 'view_workforce', 'view_payroll', 'view_jobs', 'view_pipeline', 'view_monthly', 'view_files', 'view_members', 'view_events'].includes(action)
  const explicit = Number(meta.moduleId) === 341802 && action === 'service_void'
    || [340782, 341001, 340597].includes(Number(meta.moduleId))
    || Number(meta.moduleId) === 341002 && action === 'profile_import'
    || Number(meta.moduleId) === 341400 && ['void', 'statement_void'].includes(action)
    || Number(meta.moduleId) === 341409 && action === 'void_project'
    || Number(meta.moduleId) === 341410 && action === 'publish'
  return granted.includes('*:*:*')
    || granted.includes(permission)
    || granted.includes(`module:${meta.moduleId}:${action}`)
    || (!explicit && !independentRead && granted.includes(moduleManage))
}
