import { statusInfo, projectLifecycleStatus, finished } from './shared.js'

export const isNonRecruitment = row => row?.recruitmentRequired === false || row?.recruitmentRequired === 0

export function recruitmentNextStep(row) {
  if (!Number(row.jobCount)) return '准备职位'
  return row.readyForAssignment ? '分配交付人员' : '确认职位需求'
}

export function projectStep(row) {
  const progress = row.executionProgress || {}
  const current = row.pendingWorkflows?.[0]
  if (current?.issue) return { node: '流程待核查', action: '请联系管理员核对待办人员' }
  if (current || row.workflowStatus === 'running' || ['approving', 'handling'].includes(progress.status)) {
    const handling = current?.nodeType ? current.nodeType === 'handling' : progress.status === 'handling'
    return {
      target: 'task',
      node: current?.taskName || progress.taskName || (handling ? '项目办理' : '项目审批'),
      person: !current && progress.assigneeName ? '待处理人：' + progress.assigneeName : '',
      action: handling ? (progress.assignExecutor ? '核对交接单，指定执行人后提交办理' : '核对交接单，填写并提交办理结果') : '核对交接单及申请内容，提交审批意见'
    }
  }
  if (finished(row)) return { node: statusInfo(projectLifecycleStatus(row)).label }
  if (row.status === 'paused') return { target: 'status', node: '项目暂停', action: '恢复履约后继续办理' }
  if (row.status === 'draft') return { target: 'draft', node: '项目草稿', action: '完善项目资料并提交' }
  if (progress.status === 'pending') {
    const executor = progress.assigneeName || row.handlerName
    return { target: 'execute', node: progress.taskName || '执行办理', person: executor ? '待执行人：' + executor : '待核对执行人', action: '按交接单执行，完成后在「我的待办」确认' }
  }
  if (!row.managerUserId) return { target: 'edit', node: '待指定项目负责人', action: '修改项目并指定负责人' }
  if (['pending_submit', 'withdrawn', 'rejected'].includes(progress.status)) {
    return { target: 'launch', node: '提交项目办理', person: row.managerName ? '项目负责人：' + row.managerName : '', action: progress.status === 'pending_submit' ? '进入项目空间核对交接单并提交办理' : '核对资料并重新提交项目办理' }
  }
  if (progress.status === 'cancelled') return { node: '执行已取消', action: '请项目负责人核对执行安排' }
  if (!isNonRecruitment(row) && row.status === 'unassigned') return { target: 'prepare', node: '招聘准备', action: recruitmentNextStep(row) }
  if (row.canAccept || (!isNonRecruitment(row) && row.status === 'pending')) return { target: 'accept', node: '交付接单', action: '由交付负责人核对职位需求并确认接单' }
  if (row.monthlyProgress) {
    const monthly = row.monthlyProgress
    const steps = { missing: '登记本月履约情况', approving: '等待本月履约确认', completed: '本月已完成，按期跟进下月履约' }
    return { target: 'monthly', node: '月度履约', action: steps[monthly.status] || '完善本月履约记录并提交确认' }
  }
  return isNonRecruitment(row) ? { target: 'people', node: '项目履约', action: '维护项目人员与服务记录' } : { target: 'progress', node: '招聘交付', action: '跟进职位和候选人进度' }
}

// The caller supplies authorized rows, project navigation and the action slot for its own area.
export function projectListColumns(h, ProjectListCell, {
  personal = false, overview = false, business = false, profit = false, commission = false, open
}) {
  const cell = (key, title, width) => ({
    key, title, width,
    customRender: (_, row) => h(ProjectListCell, { props: { field: key, row }, on: { open } })
  })
  const columns = [cell('project', '项目 / 客户 / 合同', 215)]
  if (personal) columns.push(cell('roles', '我的职责', 110))
  columns.push(
    cell('state', '项目状态', 226),
    cell('owners', '负责人', 190),
    cell('progress', '岗位 / 服务进度', 177),
    cell('recruitmentService', '项目服务', 165)
  )
  if (!personal) columns.push({ title: '关联职位 / 服务内容', key: 'associatedJobs', width: 218, scopedSlots: { customRender: 'associatedJobs' } })
  columns.push(cell('projectPeriod', '项目时间', 178))
  if (business) columns.push(cell('settlement', '结算 / 服务费（元）', 157), cell('cash', '回款情况（元）', 145))
  if (business && profit) columns.push(cell('profit', '毛利 / 成本（元）', 151), cell('projectNetProfit', '项目净利润（元）', 155))
  if (commission) columns.push(cell('commission', personal ? '本人提成（元）' : '人员提成（元）', 145))
  columns.push(cell('createTime', '创建时间', 170), {
    title: '操作', key: 'actions', width: 172, className: 'project-actions-cell', align: 'center',
    scopedSlots: { customRender: 'actions' }
  })
  // The overview uses a single, auto-sized table to keep long guidance and row actions together.
  return overview ? columns.map(({ width, ...column }) => column.key === 'actions' ? { ...column, width } : column) : columns
}
