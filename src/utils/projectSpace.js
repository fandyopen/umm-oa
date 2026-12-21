const tabs = new Set(['overview', 'handover', 'people', 'finance', 'changes', 'files', 'members', 'jobs', 'progress'])
export function projectSpaceTab(value, financeVisible = true, recruitment = true) {
  const aliases = { forms: 'handover', serviceForms: 'handover', workforce: 'people', employees: 'people', pipeline: 'progress', recruitment: 'progress', applications: 'progress' }
  const tab = aliases[value] || value
  return tabs.has(tab) && (tab !== 'finance' || financeVisible) && (recruitment || !['jobs', 'progress'].includes(tab)) ? tab : 'overview'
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
  if (info.writable === false) return { title: '当前项目仅供查阅', description: info.readOnlyReason, tab: 'overview' }
  if (!p.managerUserId) return { title: '先指定项目负责人', description: '项目负责人接收交接并统筹履约，请先在“修改项目”中指定。', tab: 'overview', action: 'settings', button: '指定项目负责人' }
  if (p.recruitmentRequired === true && info.personalView)
    return {
      title: p.canAccept ? '确认接单后推进招聘' : '按岗位推进招聘交付',
      description: '在项目岗位查看 JD；推荐、面试、Offer 和实际入职均在招聘进度办理。',
      tab: p.canAccept ? 'jobs' : 'progress',
      button: p.canAccept ? '查看接单岗位' : '进入招聘进度'
    }
  if (!latest) return { title: '填写首次交接表', description: '补充服务岗位、人数和履约约定，提交后由配置的审批流办理，或由项目负责人确认接收。', tab: 'handover', button: '填写交接表' }
  if (latest.status === 'approving') return { title: '交接正在审批', description: '当前版本已锁定，等待审批节点办理；尚未审批的提交可由提交人撤回。', tab: 'handover', action: 'approval', button: '查看交接审批' }
  if (latest.status === 'submitted') return { title: '等待项目负责人确认接收', description: '请项目负责人核对交接内容并确认，确认后的版本永久保留。', tab: 'handover', button: '查看待确认交接' }
  if (latest.status !== 'confirmed') return { title: '完善并提交当前交接版本', description: '草稿、已退回和已撤回的版本均可继续修改，确认前不会覆盖当前执行版本。', tab: 'handover', button: '继续办理交接' }
  if (p.recruitmentRequired === true) {
    if (!p.jobCount) return { title: '交接完成，建立项目岗位', description: '直接在项目录入 JD，完成需求确认后分配招聘交付人员。', tab: 'jobs', button: '进入项目岗位' }
    if (!p.readyForAssignment || !p.ownerUserId || p.canAccept)
      return { title: p.canAccept ? '等待交付负责人接单' : '完成岗位需求确认与人员分配', description: '岗位和需求人数以已确认 JD 为准，候选人通过招聘流程实际入职后进入台账。', tab: 'jobs', button: '办理项目岗位' }
    return { title: '推进招聘并确认实际入职', description: '在招聘进度办理候选人；正式入职后区分客户聘用与本公司外包人员。', tab: 'progress', button: '进入招聘进度' }
  }
  return { title: '交接完成，开始项目履约', description: '在人员台账维护项目外包人员；月度工资提交人事核对，客户账单由财务独立登记。', tab: 'people', button: '进入人员台账' }
}
