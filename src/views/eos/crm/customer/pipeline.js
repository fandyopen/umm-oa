export const stages = ['初步接洽', '需求确认', '方案报价', '商务谈判']
export const pipelineGroups = [
  ['all', '全部商机'], ['new', '待跟进'], ['priority', '重点跟进'], ['overdue', '跟进超期'],
  ['month', '预计本月签约'], ['signed', '已签约'], ['lost', '已输单']
]
export const stageColors = {
  待跟进: 'orange', 待完善: 'orange', 初步接洽: 'blue', 需求确认: 'cyan', 方案报价: 'purple', 商务谈判: 'gold',
  赢单: 'green', 已签约: 'green', 输单: 'red', 合同跟进: 'blue'
}
export const salesFields = ['potentialCooperation', 'requirement', 'cooperationIntent', 'expectedAmount', 'expectedCloseDate',
  'opportunityTypes','frequency','monthlyProfit','positions','socialInsurance','invoiceTypes','businessRisk','estimatedCost','customerFiles','contractDrafts']
export function salesDraft(record = {}) {
  const draft = Object.fromEntries(salesFields.map(key => [key, record[key] === '' || record[key] == null ? undefined : record[key]]))
  for (const key of ['positions','opportunityTypes','invoiceTypes','customerFiles','contractDrafts']) {
    draft[key] = Array.isArray(draft[key]) ? JSON.parse(JSON.stringify(draft[key])) : []
  }
  draft.frequency = draft.frequency || 'normal'
  return draft
}

export function followupTarget(row) {
  if (!row.opportunityId || row.salesPending || row.pipelineContract || row.pendingWorkflows?.length || row.publicPool === '1') return ''
  const index = stages.indexOf(row.opportunityStage)
  return index >= 0 ? stages[index + 1] || '' : ''
}

export function nextAction(row, can) {
  const action = (key, label, hint) => ({ key, label, hint })
  const detail = hint => action('detail', '查看详情', hint)
  const follow = hint => can('customer','track') ? action('followup', row.lastFollowupTime ? '继续跟进' : '去跟进', hint) : detail(hint)
  if (row.publicPool === '1') return action('claim', '领取客户', '领取后可查看商机并继续跟进')
  if (row.salesPending || row.pendingWorkflows?.length) return detail(row.salesPending || '跟进审批中，通过后自动更新')
  const c = row.pipelineContract
  if (c && can('contract')) {
    const contract = (label, hint) => action('contract', label, hint)
    if (c.status === 'draft' || c.status === 'rejected') return contract('完善合同', c.status === 'draft' ? '核对草稿后提交审批' : '合同已退回，请修改后重新提交')
    if (c.status === 'pending') return contract('查看审批', '合同正在审批，请等待审批结果')
    if (c.status === 'approved') return contract('查看签署', '请确认签署进度，生效后再创建交接单')
    if (c.status === 'active') {
      if (c.handoverDraftId && can('handovers','edit')) return action('handover', '继续交接', '继续填写已有交接草稿')
      if (c.projectCount > 0 && c.canViewProjects) return action('projects', '查看项目', '已关联项目，可查看执行进度')
      if (c.handoverCount > 0 && can('handovers')) return action('handovers', '查看交接', '已有交接单，请查看交接进度')
      if (c.canCreateHandover && can('handovers','add')) return action('handover', '创建交接单', '合同已生效，请提交项目交接资料')
    }
    return contract('查看合同', '查看合同履约和回款情况')
  }
  if (row.pipelineStage === '已签约') return detail('已有关联生效合同')
  if (row.salesRestricted) return follow('请联系商机负责人确认进展')
  if (row.pipelineStage === '待跟进') return follow('记录首次沟通内容和下次跟进计划')
  if (!row.opportunityId) return can('opportunity','add')
    ? action('start', '完善商机', '补充客户需求后开始推进') : follow('记录沟通内容和下次计划')
  if (row.opportunityStage === '赢单') return can('contract','add')
    ? action('create', '创建合同', '带入客户、商机和预计金额') : detail('已赢单，请联系合同负责人')
  if (row.opportunityStage === '输单') return can('opportunity','add')
    ? action('reactivate', '重新激活', '有新需求时开启下一轮，保留原记录') : detail('本轮商机已结束')
  if (can('opportunity','track') && stages.includes(row.opportunityStage)) {
    const next = followupTarget(row)
    return action('advance', next ? '推进至' + next : '确认结果', next
      ? '确认已具备条件后推进，也可在更多中仅记录跟进' : '确认赢单或输单并记录原因')
  }
  return follow('记录沟通进展，不改变当前阶段')
}
