const cents = value => Math.round(Number(value || 0) * 100)
const amount = value => value / 100
export const editableCommission = batch => !!batch && ['draft', 'rejected'].includes(batch.status)
export const commissionStatus = value => ({ awaiting:'待核定',available:'待生成核算',preview: '待生成核算', draft: '草稿', rejected: '已退回', approving: '审批中', approved: '已通过', linked: '已通过', void: '已作废' }[value] || value || '待生成')

export function filterCommissionLines(lines, query = {}) {
  const keyword = String(query.keyword || '').trim().toLowerCase()
  return lines.filter(row => (!query.deptId || String(row.deptId) === String(query.deptId)) &&
    (!query.status || row.batchStatus === query.status) &&
    (!query.projectId || String(row.projectId) === String(query.projectId)) &&
    (!query.contractId || String(row.contractId) === String(query.contractId)) &&
    (!query.customerId || String(row.customerId) === String(query.customerId)) &&
    (!keyword || [row.name, row.deptName, row.projectName, row.contractName, row.customerName].some(v => String(v || '').toLowerCase().includes(keyword))))
}

export function commissionGroups(lines, view = 'employees', progress = []) {
  const groups = new Map()
  const ensure = line => {
    const key = view === 'employees' ? String(line.userId) : view === 'contracts' ? String(line.contractId || 0) : line.projectId ? 'project:' + line.projectId : 'contract:' + (line.contractId || 0)
    if (!groups.has(key)) groups.set(key, { key, userId: line.userId, name: line.name, deptName: line.deptName,
      projectName: line.projectName, contractName: line.contractName, customerName: line.customerName,
      automaticAmount: 0, adjustmentAmount: 0, amount: 0,savedAmount:0,savedCount:0, pendingPayrollAmount: 0, linkedAmount: 0, lines: [], progress:[],accruedAmount:0,availableAmount:0,waitingAmount:0,accruedAmountUnknown:0,availableAmountUnknown:0,waitingAmountUnknown:0,reasons:new Set(), projects: new Set(), contracts: new Set(), people: new Set(), statuses: new Set() })
    const group = groups.get(key)
    if (Number(line.projectId)) group.projects.add(String(line.projectId))
    if (Number(line.contractId)) group.contracts.add(String(line.contractId))
    group.people.add(String(line.userId))
    return group
  }
  for (const line of lines) {
    const group=ensure(line)
    group.automaticAmount += cents(line.automaticAmount)
    group.adjustmentAmount += cents(line.adjustmentAmount)
    group.amount += cents(line.amount)
    if(Number(line.batchId)>0){group.savedAmount+=cents(line.amount);group.savedCount++}
    if (line.batchStatus === 'approved') group.pendingPayrollAmount += cents(line.amount)
    if (line.batchStatus === 'linked') group.linkedAmount += cents(line.amount)
    group.statuses.add(line.batchStatus || 'preview'); group.lines.push(line)
  }
  for(const source of progress) {
    const group=ensure(source)
    group.progress.push(source)
    for(const key of ['accruedAmount','availableAmount','waitingAmount']) {
      if(source[key]==null)group[key+'Unknown']++
      else group[key]+=cents(source[key])
    }
    for(const reason of source.reasons || [])group.reasons.add(reason)
  }
  return [...groups.values()].map(group => ({ ...group,
    automaticAmount: amount(group.automaticAmount), adjustmentAmount: amount(group.adjustmentAmount), amount: amount(group.amount),savedAmount:amount(group.savedAmount),
    pendingPayrollAmount: amount(group.pendingPayrollAmount), linkedAmount: amount(group.linkedAmount),
    projectCount: group.projects.size, contractCount: group.contracts.size, employeeCount: group.people.size,
    accruedAmount:amount(group.accruedAmount),availableAmount:amount(group.availableAmount),waitingAmount:amount(group.waitingAmount),
    reasons:[...group.reasons],hasProgress:group.progress.length>0,progressCount:group.progress.length,
    statuses: group.statuses.size?[...group.statuses]:[group.reasons.size?'awaiting':'available'] }))
}

export function employeeSourceAdjustments(lines, userId) {
  const sources = new Map()
  for (const line of lines.filter(row => String(row.userId) === String(userId))) {
    const key = Number(line.attributionId || 0)
    if (!sources.has(key)) sources.set(key, { attributionId: key, projectName: line.projectName, contractName: line.contractName,
      serviceMonth: line.serviceMonth, automaticAmount: 0, deltaAmount: 0 })
    const source = sources.get(key)
    source.automaticAmount += cents(line.automaticAmount); source.deltaAmount += cents(line.adjustmentAmount)
  }
  if (!sources.has(0)) sources.set(0, { attributionId: 0, projectName: '未归属调整', contractName: '', automaticAmount: 0, deltaAmount: 0 })
  return [...sources.values()].map(row => ({ ...row, automaticAmount: amount(row.automaticAmount), deltaAmount: amount(row.deltaAmount) }))
}

export function monthlyWorkingLines(data = {}) {
  const lines = data.lines || []
  if (!Array.isArray(data.previewLines)) return lines
  if (editableCommission(data.batch)) return [...lines.filter(row => Number(row.batchId) !== Number(data.batch.id)), ...data.previewLines]
  return data.batch ? lines : data.previewLines
}

export function employeeFinalAmounts(lines, progress, userId) {
  const sources = new Map(), roles = new Map()
  const ensure = row => {
    const key = Number(row.attributionId || 0)
    if (!sources.has(key)) sources.set(key, { attributionId: key, projectName: key ? row.projectName || row.contractName : '其他提成', contractName: row.contractName || '', serviceMonth: row.serviceMonth || '', ruleCents: 0, manualCents: 0, unknown: false })
    return sources.get(key)
  }
  for (const row of lines.filter(r => String(r.userId) === String(userId))) {
    const source = ensure(row)
    if (row.side === 'manual') source.manualCents += cents(row.adjustmentAmount ?? row.amount)
    else { source.ruleCents += cents(row.automaticAmount ?? row.amount); const key = sourceKey(row); roles.set(key, (roles.get(key) || 0) + cents(row.automaticAmount ?? row.amount)) }
  }
  const seen = new Set()
  for (const row of progress.filter(r => String(r.userId) === String(userId))) {
    const key = sourceKey(row)
    if (seen.has(key)) continue
    seen.add(key)
    const source = ensure(row)
    if (row.calculationMode === 'bill_net_cash' && Number(row.netReceivedAmount) < Number(row.billAmount)) source.cashLimited = true
    if (row.availableAmount == null) source.unknown = true
    else source.ruleCents += cents(row.availableAmount) - (roles.get(key) || 0)
  }
  if (!sources.size) ensure({ attributionId: 0 })
  return [...sources.values()].map(row => ({ ...(row.cashLimited ? { cashLimited: true, cashLocked: row.ruleCents === 0 && !row.manualCents } : {}), attributionId: row.attributionId, projectName: row.projectName, contractName: row.contractName, serviceMonth: row.serviceMonth, ruleAmount: row.unknown ? null : amount(row.ruleCents), amount: row.unknown ? null : amount(row.ruleCents + row.manualCents) }))
}

export function commissionTotals(lines, progress = []) {
  const groups = commissionGroups(lines,'employees',progress)
  return { employeeCount: groups.length,hasProgress:progress.length>0,progressCount:progress.length,
    ...Object.fromEntries(['accruedAmountUnknown','availableAmountUnknown','waitingAmountUnknown'].map(key=>[key,groups.reduce((sum,r)=>sum+r[key],0)])),
    ...Object.fromEntries(['automaticAmount', 'adjustmentAmount', 'amount','savedAmount', 'pendingPayrollAmount', 'linkedAmount','accruedAmount','availableAmount','waitingAmount'].map(key => [key, amount(groups.reduce((sum, row) => sum + cents(row[key]), 0))])) }
}

const sourceKey = row => String(row.attributionId || 'bill:' + row.statementId) + ':' + row.side
const activeDraft = batch => batch && ['draft', 'rejected'].includes(batch.status)

export const reviewLabel = status => ({pending:'待核查', draft:'核查草稿', changed:'待重新核查', published:'已发布', blocked:'暂不可核查'}[status] || '原方案')
export const reviewColor = status => ({pending:'orange',draft:'blue',changed:'orange',published:'green',blocked:'red'}[status])

// One invoice or receipt belongs to a statement, even if several employees share it.
export function outstandingBills(rows) {
  const bills = new Map()
  for (const row of rows) {
    if (row.reviewStatus !== 'published' || !row.statementId || cents(row.reviewEstimated) <= 0 ||
        cents(row.netReceivedAmount) >= cents(row.billAmount)) continue
    const invoiceNeeded = row.invoicedAmount != null && cents(row.invoicedAmount) <= cents(row.netReceivedAmount)
    bills.set(String(row.statementId), {...row, kind:invoiceNeeded ? 'invoice' : 'receipt'})
  }
  return [...bills.values()]
}

// Approval always covers the whole month, regardless of the visible filters or checkboxes.
export function commissionNextStep(data, preview, canSubmit) {
  const reviews = (data.progress || []).filter(r=>r.reviewStatus)
  const toReview = reviews.filter(r=>!r.reviewLocked && r.reviewStatus!=='published')
  const bills = outstandingBills(reviews)
  const batch = data.batch?.status
  if (batch === 'approving') return {step:4, title:'提成审批中', text:'请等待审批结果。通过后，人事可将本批提成计入工资。'}
  if (preview.length) {
    const negative = preview.some(r=>Number(r.amount)<0)
    const total = amount(preview.reduce((sum,r)=>sum+cents(r.amount),0))
    const value = total.toLocaleString('zh-CN',{minimumFractionDigits:2,maximumFractionDigits:2})
    return {step:4, ready:true, title:'本月可提交审批 '+value+' 元'+(negative?'（含扣回）':''),
      text:(canSubmit?'核对本月全部可结算明细后，点击「提交提成审批」。':'请由有提交权限的财务人员提交提成审批。')+
        (toReview.length?'待核查的账单提成暂不计入本批。':'')+(bills.length?'未回款部分留到后续结算，无需等全部收齐。':'审批通过后由人事计入工资。')}
  }
  if (toReview.length) {
    const changed = toReview.some(r=>r.reviewStatus==='changed' || r.publishedReceived!=null)
    const paid = toReview.some(r=>Number(r.netReceivedAmount)>0 || Number(r.reservedAmount)>0)
    return {step:2, title:changed?'提成有变化，请重新核查并发布':'请先核查并发布提成',
      text:(toReview.some(r=>r.publishedReceived!=null)?'重新发布前保留上次发布金额。':'')+'请财务在员工行点击「核查提成」，核对后选择「确认并发布」。'+
        (paid?'发布后，有新增或扣回差额即可提交审批。':'发布后员工可查看预估，确认回款后再核查并提交审批。')}
  }
  if (batch==='approved' || batch==='linked') {
    return {step:5,title:batch==='approved'?'提成审批已通过，待人事入薪':'本批提成已入薪',
      text:(batch==='approved'?'请人事生成或同步本月工资。':'无需重复提交。')+
        (bills.length?'剩余预估提成待后续回款，确认到账后再核查发布新增差额。':'本月暂无新增可结算差额。')}
  }
  if (bills.length) {
    const partial = bills.some(r=>Number(r.netReceivedAmount)>0)
    const invoice = bills.some(r=>r.kind==='invoice')
    return {step:3,title:partial?'已回款部分暂无新增差额，等待后续回款':'预估提成已发布，等待客户回款',
      text:(invoice?'请先核对开票进度。':'')+'客户打款后，在对应账单登记并确认回款。返回本页刷新，重新核查并发布，即可提交已回款部分的审批，无需等全部收齐。'}
  }
  if (reviews.length && reviews.every(r=>r.reviewStatus==='published')) {
    return {step:4,title:'本月暂无新增可结算差额',text:'发布金额已核算或应计金额为零，无需重复提交。'}
  }
  return null
}

function reviewSummary(group) {
  const reviews = group.progress.filter(row => row.reviewStatus)
  const pending = reviews.filter(row => row.reviewStatus !== 'published')
  const total = key => reviews.length ? amount(reviews.reduce((sum, row) => sum + cents(row[key]), 0)) : null
  return {
    reviews, outstandingBills: outstandingBills(reviews), pendingCount: pending.length,
    reviewStatus: ['changed','draft','pending','blocked','published'].find(status => reviews.some(row => row.reviewStatus === status)),
    reviewEstimated: total('reviewEstimated'), reviewReceived: total('reviewReceived'),
    systemEstimated: total('systemEstimated'), systemReceived: total('systemReceived')
  }
}

// Saved monthly contributions plus unaccounted deltas; a draft's automatic amount is replaced, never added twice.
export function monthlyEmployeeRows(lines, progress = [], batch) {
  return commissionGroups(lines, 'employees', progress).map(group => {
    const saved = group.lines.filter(line => Number(line.batchId) > 0)
    let rule = saved.reduce((sum, line) => sum + cents(line.automaticAmount), 0)
    const adjustment = saved.reduce((sum, line) => sum + cents(line.adjustmentAmount), 0)
    let unknown = 0, changed = false
    for (const source of new Map(group.progress.map(row => [sourceKey(row), row])).values()) {
      if (source.availableAmount == null) { if (!source.reviewStatus) unknown++; continue }
      const draft = activeDraft(batch) ? saved.filter(line => Number(line.batchId) === Number(batch.id) && sourceKey(line) === sourceKey(source)).reduce((sum, line) => sum + cents(line.automaticAmount), 0) : 0
      const delta = cents(source.availableAmount) - draft
      rule += delta
      if (delta !== 0) changed = true
    }
    if (!group.progress.length && !saved.length) rule = cents(group.automaticAmount)
    const unknownOnly = unknown > 0 && unknown === group.progress.length && !saved.length
    const statuses = group.statuses.filter(status => !['available', 'preview', 'awaiting'].includes(status))
    if (unknown) statuses.push('awaiting')
    if (!statuses.length || changed && !activeDraft(batch)) statuses.push('preview')
    return { ...group, ...reviewSummary(group), statuses: [...new Set(statuses)], ruleAmount: unknownOnly ? null : amount(rule), financialAdjustment: amount(adjustment),
      finalAmount: unknownOnly ? null : amount(rule + adjustment), unknownCount: unknown, changed,
      projectNames: [...new Set([...group.lines, ...group.progress].map(row => row.projectName).filter(Boolean))] }
  })
}

export function employeeCommissionDetails(group, batch) {
  if (!group) return []
  const details = new Map()
  const ensure = row => {
    const key = sourceKey(row)
    if (!details.has(key)) details.set(key, { ...row, key, monthlyCents: 0, draftCents: 0, batches: new Set() })
    return details.get(key)
  }
  for (const line of group.lines) {
    const snap = line.snapshot || {}, calculation = snap.calculation || {}
    const detail = ensure({ ...line, statementId: snap.statementId, rule: snap.rule || {}, rate: (snap.rule?.config || {})[{ development: 'salesRate', pm: 'pmRate', commercial: 'commercialRate', backoffice: 'backofficeRate' }[line.side]],
      share: snap.share, grossMargin: calculation.grossMargin, commissionBase: calculation.commissionableAmount ?? calculation.grossMargin,
      accruedAmount: snap.totalCommission, reservedAmount: snap.reserved, ruleName: line.ruleName || snap.rule?.name, calculation, calculationMode: snap.calculationMode, receiptPercent: snap.receiptPercent, waitingAmount: snap.held, receivedCommission: snap.calculationMode === 'bill_net_cash' ? snap.eligible : null, reasons: [], actionKind: '', reason: snap.reason })
    if (line.side === 'manual') Object.assign(detail, { ruleName: '财务调整', rule: {}, rate: null, share: null, grossMargin: null, commissionBase: null, accruedAmount: null, reservedAmount: null, calculation: null })
    if (Number(line.batchId) > 0 || !group.progress.length) detail.monthlyCents += cents(line.amount)
    if (activeDraft(batch) && Number(line.batchId) === Number(batch.id)) detail.draftCents += cents(line.automaticAmount)
    if (line.batchId) detail.batches.add(line.batchId)
  }
  for (const row of new Map(group.progress.map(source => [sourceKey(source), source])).values()) {
    const detail = ensure(row)
    Object.assign(detail, row, { key: sourceKey(row) })
    if (row.availableAmount == null) detail.unknown = true
    else detail.monthlyCents += cents(row.availableAmount) - detail.draftCents
  }
  return [...details.values()].map(row => ({ ...row, batches: [...row.batches], monthlyAmount: row.unknown && !row.batches.size ? null : amount(row.monthlyCents) }))
}
