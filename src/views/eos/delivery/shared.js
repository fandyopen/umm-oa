export const deliveryModules = {
  commission: { component: 'eos/crm/finance/commission', label: '提成核算' },
  statements: { component: 'eos/crm/finance/statements', label: '客户账单' },
  projects: { component: 'eos/delivery/projects/index', label: '项目总览' },
  my: { component: 'eos/recruitment/myProjects/index', label: '我的项目' },
  people: { component: 'eos/delivery/people/index', label: '交付人员' },
  overview: { component: 'eos/delivery/overview/index', label: '项目总览' },
  jobs: { component: 'eos/recruitment/jobs/index', label: '职位管理' },
  pipeline: { component: 'eos/recruitment/pipeline/index', label: '招聘流程' },
  handovers: { component: 'eos/delivery/handovers/index', label: '项目交接' }
}
export const projectStatuses = [
  { value: 'draft', label: '草稿', color: undefined },
  { value: 'active', label: '履约中', color: 'blue' },
  { value: 'paused', label: '已暂停', color: undefined },
  { value: 'completed', label: '已结案', color: 'green' },
  { value: 'cancelled', label: '已取消', color: undefined }
]
export const recruitmentStages = [
  { value: 'unassigned', label: '待分配交付人员', color: 'orange' },
  { value: 'pending', label: '待接单', color: 'cyan' },
  { value: 'active', label: '招聘中', color: 'blue' },
  { value: 'guarantee', label: '保证期跟踪', color: 'purple' },
  { value: 'manager_unassigned', label: '待补充项目负责人', color: 'orange' }
]
export const recruitmentStageInfo = value => recruitmentStages.find(item => item.value === value) || { label: value, color: undefined }
export const statusInfo = value => projectStatuses.find(item => item.value === value) || { label: ['unassigned', 'pending', 'guarantee', 'manager_unassigned'].includes(value) ? '履约中' : value, color: 'blue' }
export const projectLifecycleStatus = row => {
  const state = row.lifecycleStatus || row.status
  return ['draft', 'completed', 'cancelled', 'paused'].includes(state) ? state : 'active'
}
export const handoverStatusLabels = { draft: '草稿', submitted: '待接收确认', approving: '审批中', approved: '已生效', confirmed: '已生效', effective: '已生效', processing: '流转中', handling: '办理中', backoffice: '办理中', rejected: '已退回', assign_rejected: '已退回', withdrawn: '已撤回', assignment_withdrawn: '已撤回', cancelled: '已取消' }
export const handoverStatuses = ['draft', 'processing', 'effective', 'rejected', 'withdrawn', 'cancelled'].map(value => ({ value, label: handoverStatusLabels[value] }))
export const formatTime = value => value ? String(value).replace('T', ' ').slice(0, 19) : '—'
export const finished = row => ['completed', 'cancelled'].includes(row.status)
export const jobAssignmentInfo = (job, project) => {
  if (Number(job.customAssignment) === 1) return { label: '单独指定', ownerName: job.ownerName || '—' }
  if (!project.ownerUserId || project.status === 'unassigned') return { label: '待分配', ownerName: '' }
  return { label: '跟随项目', ownerName: job.ownerName || project.ownerName || '—' }
}
export const eventLabels = { manager_reset: '纠正默认项目部负责人', add: '建立项目', edit: '修改项目', assign_manager: '分配项目负责人', assign: '分配 / 移交', accept: '确认接单', jobs: '关联 / 分配职位', followup: '项目跟进', service_job: '保存服务 JD', service_complete: '服务办理完成', service_followup: '外包服务审批', status: '状态变更', month_complete: '本月履约完成' }
