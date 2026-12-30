const regularSteps = ['月度考勤', '考勤确认', '生成工资', '工资核对', '工资审批', '财务发放', '确认已发薪']

// The list carries per-item counts. The open sheet has the actual items, including the latest adjustments.
function paymentState(batch) {
  if (!Array.isArray(batch.rows)) return batch
  const rows = batch.rows
  const cents = amount => Math.round(Number(amount) * 100)
  return {
    employeeCount: rows.length,
    verifiedCount: rows.filter(row => Number(row.verified) === 1).length,
    paymentRequiredCount: rows.filter(row => cents(row.netAmount) !== 0).length,
    unsettledCount: rows.filter(row => cents(row.netAmount) !== cents(row.paidAmount)).length,
    paidItemCount: rows.filter(row => cents(row.paidAmount) !== 0).length
  }
}

export function payrollProgress({ batch, attendance, period, type = 'regular', finance = false, unavailable = false }) {
  const kind = batch?.batchType || type
  const steps = kind === 'project' ? ['项目工资资料', ...regularSteps.slice(2)]
    : kind === 'supplement' ? ['补发或扣回', ...regularSteps.slice(3)]
      : kind === 'commission' ? ['提成核算', '并入内部工资'] : [...regularSteps]
  const result = (current, title, hint, action, tone = 'normal') => ({ steps, current, title, hint, action, tone })
  const overview = (title, hint) => result(-1, title, hint, '')
  if (unavailable) return overview('进度暂不可用', '请刷新后重试。')
  if (!batch) {
    if (!period) return overview('全部月份', '选择工资月份查看进度，也可打开下方任一工资表查看该批次。')
    if (finance) return overview('暂无待复核或发放的工资', '人事提交工资审批后，财务可在此复核，批准后登记实际发放。')
    if (kind === 'project') return result(0, '接收项目工资资料', '项目完成本月履约并移交工资资料后，人事可按项目生成工资。', 'project')
    if (kind === 'supplement') return result(0, '暂无差额批次', '需要更正已批准的工资时，可按员工登记补发或扣回。', 'supplement')
    if (attendance?.status === 'confirmed') return result(2, '考勤已确认', '生成内部工资时自动带入本月已批准、未入薪的提成。后续批准的提成可在草稿中同步。', 'generate')
    if (attendance?.status === 'draft') return result(1, '待确认考勤', '核对月度出勤、请假和缺卡情况后，确认本期考勤。', 'attendance')
    if (attendance?.status === 'superseded') return overview('历史考勤', '请切换到最新的已确认批次。')
    if (attendance?.status === 'unknown') return overview('待核实考勤', '请人事确认月度考勤，再生成内部工资。')
    return result(0, '待准备考勤', '请先生成或导入本月考勤，核对并确认后再生成工资。', 'attendance')
  }
  if (kind === 'commission') return batch.mergedIntoPayrollId
    ? result(steps.length, '已并入内部工资', '请在工资表 #' + batch.mergedIntoPayrollId + ' 查看发放进度。', 'merged', 'done')
    : result(1, '待并入内部工资', '并入后统一核对并提交工资审批。', 'open')
  const verify = steps.length - 4
  const state = paymentState(batch)
  const count = Number(state.employeeCount)
  const checked = Number(state.verifiedCount || 0)
  if (!count) return overview('暂无员工明细', '请检查工资来源和人员范围。')
  if (batch.status === 'approved') {
    const remaining = state.unsettledCount == null ? NaN : Number(state.unsettledCount)
    if (!Number.isFinite(remaining)) return result(verify + 2, '待核实发放结果', '请查看员工付款记录。', 'open')
    if (remaining === 0) {
      const zero = Number(state.paymentRequiredCount) === 0
      const recovery = kind === 'supplement'
      if (zero || recovery) steps[steps.length - 1] = zero ? '无需发放' : '差额已结清'
      const slip = Number(batch.published) === 1 ? '工资条已发布。' : '工资条尚未发布，可由人事在工资表中发布。'
      return result(steps.length, zero ? '无需发放' : recovery ? '差额已结清' : '已确认发薪',
        (zero ? '所有员工实发均为零。' : '已按每位员工的成功付款记录核对完毕。') + slip, 'open', 'done')
    }
    return result(verify + 2, Number(state.paidItemCount) > 0 ? '部分发放' : '待财务发放',
      '还有 ' + remaining + ' 人未结清。请按实际付款登记流水和凭证，全部结清后自动确认。', 'pay')
  }
  if (batch.status === 'approving') return result(verify + 1, '工资审批中', '等待审批结果，通过后由财务登记实际发放。', 'open')
  if (!['draft', 'rejected'].includes(batch.status)) return overview('请核对批次状态', '可打开工资表查看详情。')
  if (kind === 'regular' && (batch.attendanceChanged || batch.sourcesChanged)) {
    return result(2, '待重新核算', '原考勤、薪资或任职资料已变化，请核对最新资料后重算草稿。', 'open', 'warning')
  }
  if (batch.status === 'rejected') return result(verify, '审批已退回', '请查看退回意见，调整并核对后重新提交。', 'open', 'warning')
  if (batch.accountChanges?.length) return result(verify, '待同步收款账户', '请先同步变更的收款账户，再核对并提交。', 'open', 'warning')
  if (batch.pendingCommissions?.length) return result(verify, '有新批准的提成', '请同步已批准提成，并重新核对涉及员工的工资。', 'open', 'warning')
  if (checked < count) return result(verify, '待核对工资', '已核对 ' + checked + '/' + count + ' 人。请核对' +
    (kind === 'regular' ? '工资、提成、个税和收款账户。' : '实发、扣款和收款账户。'), 'open')
  return result(verify + 1, '待提交工资审批', '已核对 ' + checked + ' 人，请在工资表中提交审批。', 'open')
}
