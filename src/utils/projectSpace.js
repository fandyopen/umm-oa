const tabs = new Set(['overview', 'events', 'handover', 'people', 'finance', 'changes', 'files', 'members', 'jobs', 'progress', 'monthly'])
export function projectSpaceTab(value, financeVisible = true, recruitment = true) {
  const aliases = { forms: 'handover', serviceForms: 'handover', workforce: 'people', employees: 'people', pipeline: 'progress', recruitment: 'progress', applications: 'progress' }
  const tab = aliases[value] || value
  return tabs.has(tab) && (tab !== 'finance' || financeVisible) && (recruitment || !['jobs', 'progress'].includes(tab)) ? tab : 'overview'
}
export function authorizedProjectSpaceTab(value, info = {}) {
  const project = info.project || {}
  const tab = projectSpaceTab(value, info.financeVisible, project.recruitmentRequired === true)
  const grants = { events: info.canViewEvents, handover: info.canViewHandover, changes: info.canViewHandover, jobs: info.canViewJobs, progress: info.canViewPipeline, people: info.canViewPeople || info.canViewPayroll, monthly: project.billingMode === 'monthly' && info.canViewMonthly, files: info.canViewFiles, members: info.canViewMembers }
  return tab === 'overview' || tab === 'finance' || grants[tab] === true ? tab : 'overview'
}
export function projectPayrollMonth(project, candidate) {
  const first = String(project.projectStartDate || '').slice(0, 7)
  const last = String(project.projectEndDate || '').slice(0, 7)
  return first && candidate < first ? first : last && candidate > last ? last : candidate
}
export function projectSpaceStep(info) {
  const p = info.project || {},
    versions = info.handovers || [],
    latest = versions[0]
  if (p.status === 'draft') return { title: '项目草稿尚未提交生效', description: '请返回项目总览，编辑并提交创建审批。', tab: 'overview' }
  if (info.writable === false) return { title: '当前项目仅供查阅', description: info.readOnlyReason, tab: 'overview' }
  if (!p.managerUserId) return { title: '先指定项目负责人', description: '项目负责人接收交接并统筹履约，请先在“修改项目”中指定。', tab: 'overview', action: 'settings', button: '指定项目负责人' }
  if(info.launch&&['pending','rejected','withdrawn'].includes(p.launchStatus))return {title:{pending:'待负责人提交项目办理',rejected:'项目办理已退回，请核对后重新提交',withdrawn:'项目办理已撤回，可核对后重新提交'}[p.launchStatus],description:info.launch.isManager?(info.launch.configured?'请核对合同、交接资料及项目设置，提交后按配置的流程审批或办理。':'请先在“项目总览 · 提交项目办理”发布并启用流程，再提交。'):info.launch.reason||'等待当前项目负责人核对资料并提交。',tab:'overview',...(info.launch.canSubmit?{action:'launch',button:'核对并提交项目办理'}:{})}
  if (p.recruitmentRequired === true && info.personalView)
    return {
      title: p.canAccept ? '确认接单后推进招聘' : '按岗位推进招聘交付',
      description: '在项目岗位查看 JD；推荐、面试、Offer 和实际入职均在招聘进度办理。',
      tab: p.canAccept ? 'jobs' : 'progress',
      button: p.canAccept ? '查看接单岗位' : '进入招聘进度'
    }
  if (!latest) return { title: '在项目交接管理中办理交接', description: '完善交接资料并提交，后续审批和办理按已发布流程流转。', tab: 'handover', button: '进入项目交接管理' }
  if (['assign_rejected','assignment_withdrawn'].includes(latest.status)) return { title: { approved: '交接审批已通过', assign_rejected: '交接办理已退回', assignment_withdrawn: '交接办理已撤回' }[latest.status], description: '请在项目交接管理中查看流程结果和关联资料，后续处理以已配置流程为准。', tab: 'handover', button: '进入交接管理' }
  if (latest.status === 'approving') return { title: '交接正在审批', description: '当前版本已锁定，等待审批节点办理；尚未审批的提交可由提交人撤回。', tab: 'handover', action: 'approval', button: '查看交接审批' }
  if (latest.status === 'submitted') return { title: '交接单待发起审批', description: '请在独立项目交接管理中检查并提交审批，所有交接操作统一在该模块办理。', tab: 'handover', button: '进入项目交接管理' }
  if (latest.status === 'handling') return { title: '交接待办理', description: '由当前流程节点指定的办理人核对业务资料并提交，完成后按配置继续流转。', tab: 'handover', button: '进入交接办理' }
  if (latest.status === 'backoffice') return { title: '交接待办理', description: '请查看当前流程节点，由配置的办理角色处理；执行人仅由获授权节点指定。', tab: 'handover', button: '查看交接流程' }
  if (!['approved','confirmed'].includes(latest.status)) return { title: '完善并提交当前交接版本', description: '草稿、已退回和已撤回的版本均可继续修改，确认前不会覆盖当前执行版本。', tab: 'handover', button: '继续办理交接' }
  if (p.recruitmentRequired === true) {
    if (!p.jobCount) return { title: '交接完成，建立项目岗位', description: '直接在项目录入 JD，完成需求确认后分配招聘交付人员。', tab: 'jobs', button: '进入项目岗位' }
    if (!p.readyForAssignment || !p.ownerUserId || p.canAccept)
      return { title: p.canAccept ? '等待交付负责人接单' : '完成岗位需求确认与人员分配', description: '岗位和需求人数以已确认 JD 为准，候选人通过招聘流程实际入职后进入台账。', tab: 'jobs', button: '办理项目岗位' }
    return { title: '推进招聘并确认实际入职', description: '在招聘进度办理候选人；正式入职后区分客户聘用与本公司外包人员。', tab: 'progress', button: '进入招聘进度' }
  }
  if (p.billingMode === 'monthly') return { title: '按月办理项目履约', description: '录入当月服务和工资资料，完成本月履约后请财务登记客户月账单，人事根据已完成履约的工资资料生成工资。', tab: 'monthly', button: '办理月度履约' }
  return { title: '交接完成，开始项目履约', description: '在人员台账维护项目外包人员；月度工资提交人事核对，客户账单由财务独立登记。', tab: 'people', button: '进入人员台账' }
}
