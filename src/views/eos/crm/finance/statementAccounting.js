function cents(value, label, required = false) {
  if (value === undefined || value === null || value === '') {
    if (required) throw new Error('请填写' + label)
    return 0
  }
  const text = String(value)
  if (!/^\d+(?:\.\d{1,2})?$/.test(text)) throw new Error(label + '须为非负金额，最多两位小数')
  const [whole, fraction = ''] = text.split('.')
  const result = Number(whole) * 100 + Number(fraction.padEnd(2, '0'))
  if (!Number.isSafeInteger(result)) throw new Error(label + '超出页面可精确计算的金额范围')
  return result
}

function amount(value) {
  const sign = value < 0 ? '-' : ''
  const absolute = Math.abs(value)
  return sign + Math.floor(absolute / 100) + '.' + String(absolute % 100).padStart(2, '0')
}

export function statementAccountingPreview(statement, form) {
  try {
    const basis = cents(statement.accountingBasisAmount, '核算基数', true)
    const cost = cents(form.directCostAmount, '公司直接成本', true)
    const tax = cents(form.accountingTaxAmount, '项目税费')
    const fee = cents(form.serviceFeeAmount, '服务费／差价', form.commissionBasis === 'service_fee')
    if (fee > basis) throw new Error('服务费／差价不能超过本次核算基数')
    if (!['gross_margin', 'service_fee'].includes(form.commissionBasis)) throw new Error('请选择提成基数口径')
    const profit = basis - cost - tax
    if (!Number.isSafeInteger(profit)) throw new Error('计算结果超出页面可精确计算的金额范围')
    const commission = form.commissionBasis === 'service_fee' ? fee : profit > 0 ? profit : 0
    return { grossMargin: amount(profit), commissionableAmount: amount(commission) }
  } catch (error) {
    return { error: error.message }
  }
}

export function statementAccountingDisplay(row = {}) {
  const legacy = !row.manualEntry
  const saved = row.accountingSaved === true || row.accountingConfirmed === true || row.accountingEstimated === true || row.accountingNeedsReview === true
  const state = legacy ? 'legacy' : row.accountingNeedsReview ? 'stale' : row.accountingEstimated ? 'estimate' : row.accountingConfirmed ? 'confirmed' : 'pending'
  return {
    state,
    label: { legacy: '历史核定', stale: '待复核', estimate: '预计／未开票', confirmed: '已核定', pending: '待核定' }[state],
    color: { stale: 'orange', estimate: 'blue', confirmed: 'green' }[state],
    basisAmount: legacy ? row.accountingBasisAmount ?? row.invoicedAmount ?? row.amount : saved ? row.savedAccountingBasisAmount ?? row.accountingBasisAmount : null,
    grossMargin: legacy ? row.grossMargin : saved ? row.savedGrossMargin ?? row.grossMargin : null,
    commissionBase: legacy ? row.commissionableAmount : saved ? row.savedCommissionableAmount ?? row.estimatedCommissionableAmount ?? row.commissionableAmount : null,
    basisLabel: row.commissionBasis === 'service_fee' ? '按服务费／差价' : '按毛利',
    note: state === 'stale' ? '上次核定结果，复核前暂停计提' : state === 'estimate' ? '预计结果，正式核定后计提' : ''
  }
}
