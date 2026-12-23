import { serviceFeeRuleDefinition, managementFeeUnit } from '../../crm/contract/serviceFeeRules.js'

const ZERO = BigInt(0), HUNDRED = BigInt(100), MAX = BigInt('99999999999999')
const cents = (value, label = '金额') => {
  const raw = value == null || value === '' ? '0' : String(value)
  if (!/^\d+(?:\.\d{1,2})?$/.test(raw)) throw new Error(label + '须为非负数，最多两位小数')
  const [whole, fraction = ''] = raw.split('.')
  const result = BigInt(whole) * HUNDRED + BigInt(fraction.padEnd(2, '0'))
  if (result > MAX) throw new Error('测算合计超出金额上限')
  return result
}
const money = value => {
  if (value > MAX || value < -MAX) throw new Error('测算合计超出金额上限')
  return Number(value) / 100
}
const rounded = (value, divisor) => value < ZERO ? -rounded(-value, divisor) : (value + divisor / BigInt(2)) / divisor
export const newEstimateLine = (name = '') => ({ name, quantity: null, unitPrice: null, baseAmount: null, fixedFeeAmount: null, remark: '' })
export const canBundleEstimate = rule => { const definition=serviceFeeRuleDefinition(rule);return !!definition?.management && !definition.percentage }
export const newEstimateCosts = () => ({ grossWages: 0, incomeTaxAmount: 0, companyBearsIncomeTax: false, socialCost: 0, fundCost: 0, insuranceCost: 0, recruitmentCost: 0, otherCost: 0, projectTax: 0, confirmed: false })
export function newEstimateInput(project = {}) {
  return { invoiceMode: 'manual', invoiceAmount: undefined, serviceFeeRule: project.serviceFeeRule || '', managementFeeUnit: project.managementFeeUnit || '', serviceFeePercent: project.config?.serviceFeePercent || 0, pricingMode: canBundleEstimate(project.serviceFeeRule) && project.config?.pricingMode === 'bundled' ? 'bundled' : 'separate', lines: project.positions?.length ? project.positions.map(p=>({...newEstimateLine(p.name), referenceHeadcount:p.referenceHeadcount, location:p.location||'', remark:p.remark||''})) : [newEstimateLine()], customerPayrollAmount: 0, customerSocialAmount: 0, customerFundAmount: 0, customerInsuranceAmount: 0, additionalChargeAmount: 0, costs: newEstimateCosts(), remark: '' }
}
export function estimatePeriod(snapshot = {}, month = '') {
  const start=String(snapshot.projectStartDate||'').slice(0,7),end=String(snapshot.projectEndDate||'').slice(0,7)
  const outside=!!month && (!!start && month<start || !!end && month>end)
  return {outside,label:outside?'超出服务期测算':'服务期内测算'}
}
const entered = (row,key) => { if(row[key]==null||row[key]==='')throw new Error('请补充收费明细的数量、单价、计费基数或费用金额');return cents(row[key]) }
export function estimateLineAmount(row, input) {
  const rule = serviceFeeRuleDefinition(input.serviceFeeRule)
  let fee = ZERO
  if (rule?.management) fee += rounded(entered(row,'quantity') * entered(row,'unitPrice'), HUNDRED)
  if (rule?.percentage) fee += rounded(entered(row,'baseAmount') * cents(input.serviceFeePercent, '比例'), BigInt(10000))
  if (!rule || rule.fixed) fee += entered(row,'fixedFeeAmount')
  return money(fee)
}
export function calculateProjectEstimate(input = {}, config = {}) {
  try {
    const mode = input.invoiceMode || 'manual', rule = serviceFeeRuleDefinition(input.serviceFeeRule)
    if (!['manual', 'detail'].includes(mode)) throw new Error('请选择开票金额录入方式')
    if (cents(input.serviceFeePercent) > BigInt(10000)) throw new Error('服务费比例不能超过100%')
    if (mode === 'detail' && rule?.management && !managementFeeUnit(input.serviceFeeRule, input)) throw new Error('请选择管理费计量单位')
    const lines = input.lines || []
    if (!Array.isArray(lines) || lines.length > 200) throw new Error('测算明细最多200行')
    if(mode==='detail' && (!['separate','bundled'].includes(input.pricingMode||'separate') || input.pricingMode==='bundled' && !canBundleEstimate(input.serviceFeeRule)))throw new Error('综合含税报价仅适用于管理费单价乘工作量规则')
    if(mode==='detail' && !lines.length)throw new Error('请添加至少一条收费明细')
    const service = mode==='manual'?ZERO:lines.reduce((sum, row) => sum + cents(estimateLineAmount(row, input)), ZERO)
    const charges = [['customerPayrollAmount', 'payrollService'], ['customerSocialAmount', 'socialInsuranceService'], ['customerFundAmount', 'housingFundService'], ['customerInsuranceAmount', 'commercialInsuranceService']]
    const pass = charges.reduce((sum, [field, flag]) => sum + (config[flag] === true ? cents(input[field]) : ZERO), ZERO)
    const other = cents(input.additionalChargeAmount)
    const invoice = mode === 'manual' ? (input.invoiceAmount == null || input.invoiceAmount === '' ? null : cents(input.invoiceAmount, '预计开票金额')) : service + (input.pricingMode === 'bundled' ? ZERO : pass) + other
    const costs = input.costs || {}, payroll = config.payrollService === true
    const gross = payroll ? cents(costs.grossWages) : ZERO, tax = payroll ? cents(costs.incomeTaxAmount) : ZERO
    if (!costs.companyBearsIncomeTax && tax > gross) throw new Error('员工承担个税不能超过应发工资')
    const companyTax = costs.companyBearsIncomeTax ? tax : ZERO
    let direct = gross + companyTax + cents(costs.otherCost)
    for (const [field, flag] of [['socialCost', 'socialInsuranceService'], ['fundCost', 'housingFundService'], ['insuranceCost', 'commercialInsuranceService'], ['recruitmentCost', 'recruitmentRequired']]) if (config[flag] === true) direct += cents(costs[field])
    const projectTax = cents(costs.projectTax), total = direct + projectTax
    const confirmed = costs.confirmed === true, profit = invoice === null ? null : invoice - total
    return { invoiceAmount: invoice === null ? null : money(invoice), serviceFeeAmount: money(service), passThroughAmount: money(pass), additionalChargeAmount: money(other), enteredCostAmount: money(total), companyIncomeTaxAmount: money(companyTax), costConfirmed: confirmed, directCostAmount: confirmed ? money(direct) : null, projectTaxAmount: confirmed ? money(projectTax) : null, totalCostAmount: confirmed ? money(total) : null, grossMargin: confirmed && profit !== null ? money(profit) : null, grossMarginRate: confirmed && invoice > ZERO ? Number(rounded(profit * BigInt(10000), invoice)) / 100 : null }
  } catch (e) { return { error: e.message } }
}
