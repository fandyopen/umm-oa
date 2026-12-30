import { projectStep, isNonRecruitment } from './projectList.js'

// Every candidate here opens an existing, permission-checked view, dialog or task.
export function projectRowActions(row, { userId, personal, expanded, operations = [] } = {}) {
  const { target } = projectStep(row)
  const tabs = row.spaceTabs || ['overview']
  const candidates = []
  const add = (key, label, extra = {}) => candidates.push({ key, label, ...extra })
  const tab = (key, label) => {
    if (tabs.includes(key)) add(key, label, { tab: key })
  }
  if (target === 'task' && userId) {
    const mine = row.pendingWorkflows?.find(task => task.taskId && !task.issue &&
      task.people?.some(p => !p.unavailable && String(p.userId) === String(userId)))
    if (mine) add('task', mine.nodeType === 'handling' ? '去办理' : '去审批', { taskId: mine.taskId })
  }
  if (target === 'execute' && row.executionProgress.executionTodoId) {
    add('execute', '去执行', { todoId: row.executionProgress.executionTodoId })
  }
  const launch = target === 'launch' && row.canPrepareLaunch
  const waiting = ['execute', 'task', 'launch'].includes(target)
  tab('overview', launch ? (row.executionProgress.status === 'pending_submit' ? '提交办理' : '重新提交') :
    waiting ? '查看进度' : personal ? '项目空间' : '项目详情')
  if (personal) add('expand', expanded ? '收起资料' : '项目资料')
  if (!isNonRecruitment(row)) {
    tab('jobs', row.canAccept && target === 'accept' ? '查看接单岗位' : '项目岗位')
    tab('progress', '招聘进度')
  }
  if (row.monthlyProgress) tab('monthly', '月度履约')
  tab('people', '人员台账')
  tab('handover', '交接资料')
  candidates.push(...operations.map(action => ({ ...action })))
  const priority = {
    task: ['task'], execute: ['execute'], draft: ['draft'], status: ['status'], edit: ['edit'],
    prepare: !Number(row.jobCount) ? ['createJob', 'associateJob', 'jobs'] :
      row.readyForAssignment ? ['assign', 'jobs'] : ['jobs'],
    accept: ['accept', 'jobs'], monthly: ['monthly'], people: ['people'], progress: ['progress', 'jobs']
  }
  const primary = [...(priority[target] || []), 'overview', 'expand'].map(key => candidates.find(a => a.key === key)).find(Boolean)
  const more = candidates.filter(action => action !== primary && !(action.key === 'jobs' && primary?.key === 'createJob'))
  if (primary?.key === 'overview' && launch) primary.intent = 'launch'
  if (primary?.key === 'jobs' && target === 'prepare' && row.jobCount && !row.readyForAssignment) primary.label = '查看岗位需求'
  if (primary?.key === 'status') primary.label = '恢复项目'
  if (primary?.key === 'edit') primary.label = '指定负责人'
  return { primary, more }
}
