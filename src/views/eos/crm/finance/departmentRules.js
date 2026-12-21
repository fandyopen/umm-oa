export const departmentRoles = [
  ['development', '销售提成'], ['commercial', '商务提成'], ['pm', 'PM提成'],
  ['backoffice', '中后台提成'], ['supervisor', '主管团提'], ['tax_bonus', '税源地奖励']
]
export const departmentRoleName = side => [...departmentRoles, ['quarter_bonus', '季度奖励'], ['manual', '财务调整'], ['delivery', '招聘交付']].find(r => r[0] === side)?.[1] || side
export function defaultDepartmentRule(template = 'transfer') {
  const transfer = template === 'transfer', position = template === 'position'
  return {
    engine: 'department_v1', template, salesRate: transfer ? 30 : position ? 15 : 10,
    pmRate: transfer ? 0 : position ? 15 : 10, commercialLow: transfer ? 3 : 0, commercialHigh: transfer ? 5 : 0,
    commercialThreshold: 100, backofficeRate: transfer || position ? 1 : 0, operationRate: transfer ? 20 : 25,
    riskRate: 15, renewalReduction: transfer ? 20 : 0, renewalFloor: 60, marginFloor: position ? 3 : 0,
    quarterEnabled: transfer, taxBonusEnabled: transfer, taxSiteRate: 1, taxBonusCap: 3,
    supervisorTiers: [{ from: 1000, rate: 5 }, { from: 30000, rate: 10 }, { from: 45000, rate: 15 }, { from: 60000, rate: 20 }, { from: 75000, rate: 30 }, { from: 150000, rate: 40 }],
    quarterTiers: [{ from: 10000, rate: 5 }, { from: 30000, rate: 10 }, { from: 50000, rate: 25 }]
  }
}
