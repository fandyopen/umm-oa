const ruleDefinitions = {
  fee1: { management: true, percentage: false },
  fee2: { management: true, percentage: false, legacyUnit: 't' },
  fee3: { management: true, percentage: false, legacyUnit: 'h' },
  fee4: { management: true, percentage: false, legacyUnit: 'c' },
  fee5: { management: false, percentage: true },
  fee6: { management: true, percentage: true },
  fee7: { management: false, percentage: false, fixed: true },
  per_month: { management: true, percentage: false, legacyUnit: 'm' },
  per_day: { management: true, percentage: false, legacyUnit: 't' },
  per_hour: { management: true, percentage: false, legacyUnit: 'h' },
  per_occasion: { management: true, percentage: false, legacyUnit: 'c' },
  fixed_percent: { management: false, percentage: true }
}

export const serviceFeeRuleDefinition = code => ruleDefinitions[String(code || '').toLowerCase()] || null
export const feeUnitKey = value => ({ m: 'month', t: 'day', h: 'hour', c: 'occasion', month: 'month', day: 'day', hour: 'hour', occasion: 'occasion' })[value] || ''
export const feeUnitQuantityLabel = value => ({ month: '计费人月', day: '计费人天', hour: '汇总工时', occasion: '实际服务人次' })[feeUnitKey(value)] || '管理费计量数量'
export const managementFeeUnit = (rule, config = {}) => config.managementFeeUnit || serviceFeeRuleDefinition(rule)?.legacyUnit || ''
export function settlementTemplateForRule(rule, legacy = 'payroll_service_fee_percentage') {
  const definition = serviceFeeRuleDefinition(rule)
  if (!definition) return legacy || 'payroll_service_fee_percentage'
  return definition.fixed ? 'person_acceptance_amount' : definition.percentage ? 'payroll_service_fee_percentage' : 'unit_price_quantity'
}
