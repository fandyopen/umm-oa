export const departmentRoles = [
  ['development', '销售提成'], ['pm', 'PM提成'], ['commercial', '商务提成'], ['backoffice', '中后台提成']
]
export const departmentRoleName = side => [...departmentRoles, ['supervisor', '主管团提'], ['tax_bonus', '税源地奖励'], ['quarter_bonus', '季度奖励'], ['manual', '财务调整'], ['delivery', '招聘交付']].find(r => r[0] === side)?.[1] || side
export const simpleDepartmentRule = config => config?.engine === 'department_flat_v2'
export const netProfitTypes = [{value:'transfer',label:'转移外包',formula:'项目毛利润－应发业务提成－商务部提成－中后台提成',excluded:['pmRate']},{value:'position',label:'岗位外包',formula:'项目毛利润－应发业务提成－PM提成－中后台提成',excluded:['commercialRate']},{value:'recruitment',label:'代理招聘',formula:'项目毛利润－应发业务提成－PM提成',excluded:['commercialRate','backofficeRate']}]
export const netProfitDefinition = config => netProfitTypes.find(type=>type.value===config?.netProfitType)
export function defaultDepartmentRule() {
  return { engine:'department_flat_v2', salesRate:0, pmRate:0, commercialRate:0, backofficeRate:0 }
}
export function fourDepartmentRates(config = {}) {
  return { engine:'department_flat_v2', salesRate:config.salesRate ?? 0, pmRate:config.pmRate ?? 0,
    commercialRate:config.commercialRate ?? config.commercialHigh ?? config.commercialLow ?? 0, backofficeRate:config.backofficeRate ?? 0,...(config.netProfitType?{netProfitType:config.netProfitType}:{}) }
}
