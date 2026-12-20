const effectiveStates = new Set(['active', 'completed'])
const payrollLabels = { draft:'待人事核对', rejected:'已退回，待调整', approving:'工资审批中', approved:'已批准，待发放及发布', void:'工资已作废', superseded:'工资已合并' }
const billLabels = { draft:'草稿，待财务核对确认', rejected:'账单已退回，待财务修改', approving:'账单审批中', active:'账单已确认', void:'账单已作废' }

export function serviceFormGuidance(row, options = {}) {
  const effective = effectiveStates.has(row.status)
  const monthly = options.billingMode === 'monthly'
  const payroll = row.details?.serviceConfig?.payrollService === true
  const billReady = Boolean(row.statementId)
  const payrollReady = Boolean(row.payrollId)
  const billLabel = billReady ? billLabels[row.statementStatus] || '已生成' : '待财务登记'
  const payrollLabel = !payroll ? '无需代发工资' : !payrollReady ? '待生成工资草稿' : row.published ? '工资条已发布' : payrollLabels[row.payrollStatus] || '已生成工资批次'
  const steps = [
    { key:'entry', title:'录入服务资料', done:true, caption:'已保存' },
    { key:'approval', title:'提交审批生效', done:effective, caption:effective?'已生效':row.status==='approving'?'审批中':'待提交' },
    ...(monthly ? [{ key:'bill', title:'生成客户账单', done:billReady, caption:billLabel }] : []),
    ...(payroll ? [{ key:'payroll', title:'生成工资草稿', done:payrollReady, caption:payrollReady?'已生成':'待人事核对' }] : []),
    { key:'complete', title:'确认服务办结', done:row.status==='completed', caption:row.status==='completed'?'已办结':'服务事项办好后确认' }
  ]
  const result = (key, title, description, action = '', button = '') => ({ key, title, description, action, button, steps, payrollLabel, billLabel })
  if (row.status === 'void') return result('history', '已作废，保留历史记录', '本单不再继续办理，请使用同月份的新版本。')
  if (['draft', 'rejected'].includes(row.status)) {
    return result('approval', row.status==='rejected'?'先修改退回资料，再提交生效':'下一步：提交生效', '先核对客户计费和员工资料；提交后按配置进入审批，通过后继续生成账单和工资。', options.canSubmit?'submit':'', options.canSubmit?'提交生效':'')
  }
  if (row.status === 'approving') return result('approval', '等待审批通过', '当前资料正在审批，暂不生成账单和工资；需要修改时可撤回尚未办理的审批，或联系审批人退回。')
  if (!effective) return result('history', '查看服务资料', '请查看当前单据状态和操作记录。')
  if (options.needsSupplement) return result('entry', '先补齐员工资料并关联', '这份历史资料尚未完成员工关联，先补齐已有资料，再生成项目工资。', options.canSupplement?'supplement':'', options.canSupplement?'补齐员工资料':'')
  if (monthly && !billReady && options.canBill) return result('bill', '下一步：生成客户账单', '把本期已生效的计费资料带到财务，保存账单草稿；财务核对数量、单价、费用及附件后确认，按已发布流程审批通过才可开票回款。账单和项目工资可以分别办理。', 'bill', '生成客户账单')
  if (payroll && !payrollReady && options.canGenerate) return result('payroll', monthly&&!billReady?'你可以先生成项目工资草稿':'下一步：生成项目工资草稿', (monthly&&!billReady?'客户账单等待财务登记；':'')+'工资草稿生成后由人事核对工资、社保和个税，再交财务审批、发放及发布工资条。', 'generate', '生成项目工资')
  if ((monthly && !billReady) || (payroll && !payrollReady)) {
    const owner = monthly&&!billReady?'财务登记客户账单':'人事生成项目工资草稿'
    return result(monthly&&!billReady?'bill':'payroll', '等待'+owner, '当前账号没有对应办理权限，请联系'+owner+'。'+(options.canComplete?'服务事项已实际办好时，可在“更多”中先确认服务办结。':''))
  }
  if (row.status === 'active') return result('complete', '下一步：确认服务办理完成', '确认本期约定的社保、公积金、商保等服务事项已经办妥后，再确认办结。'+(options.canComplete?'':'请由办事负责人确认。')+'该操作不代表工资已经发放。', options.canComplete?'complete':'', options.canComplete?'确认办理完成':'')
  if (payroll && payrollReady && row.payrollStatus === 'approving') return result('handoff', '工资审批中，等待审批人处理', '本期服务已经办结。工资仍需通过审批，再由财务登记发放，并发布员工工资条。', options.canViewPayroll?'payroll':'', options.canViewPayroll?'查看工资审批进度':'')
  if (payroll && payrollReady && !row.published) return result('handoff', row.payrollStatus==='approved'?'下一步：发放并发布工资条':'下一步：到人事核对项目工资', row.payrollStatus==='approved'?'工资已批准，由财务登记实际发放，再发布员工工资条。':'本期服务已办结；在人事工资管理核对工资、社保和个税，再提交工资审批。', options.canViewPayroll?'payroll':'', options.canViewPayroll?'approved'===row.payrollStatus?'去办理工资发放':'去核对项目工资':'')
  if(monthly&&billReady&&['draft','rejected','approving'].includes(row.statementStatus))return result('handoff',row.statementStatus==='approving'?'客户账单审批中':'下一步：财务核对并确认客户账单','本期服务已办结；'+billLabel+'。确认生效后才可继续开票和回款，项目原始资料与员工工资保留。',options.canViewBill?'statement':'',options.canViewBill?'查看客户账单':'')
  return result('done', '本期服务已办结', payroll?'工资条已发布；客户开票和回款继续在财务模块跟进。':'客户开票和回款继续在财务模块跟进。', billReady&&options.canViewBill?'statement':'', billReady&&options.canViewBill?'查看客户账单':'')
}
