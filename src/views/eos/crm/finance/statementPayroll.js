import { employeeCost, detailedEmployeeCosts } from './employeeCosts.js'

export function normalizeStatementPayroll(original = {}, fromSource = false) {
  const details = { ...original }
  if (Number(details.billQuoteVersion) !== 2 && !Object.prototype.hasOwnProperty.call(details,'payrollRows')) return details
  details.billQuoteVersion = 2
  const config = details.serviceConfig || {}, detailed = detailedEmployeeCosts(details)
  details.companyBearsIncomeTax=config.payrollService===true&&details.companyBearsIncomeTax===true
  details.payrollRows = (details.payrollRows || []).map(source => {
    const tax = Number(source.incomeTax || 0)
    const evaluated = detailed ? employeeCost(source, config.payrollService===true?undefined:config) : null
    const gross = detailed ? evaluated.grossAmount : Number(source.payrollAmount || 0) + (details.companyBearsIncomeTax?0:tax)
    const row = detailed ? { ...source } : { ...source, employeeSocial:0, employeeFund:0, employerSocial:0, employerFund:0, commercialInsurance:0, otherDeduction:0, socialBase:0, fundBase:0 }
    return employeeCost({ ...row, companyBearsIncomeTax:details.companyBearsIncomeTax, grossPay:gross, wageAdjustment:0, incomeTax:tax, billingLineId:'' }, config.payrollService===true?undefined:config)
  })
  details.lines = (details.lines || []).map((row,index) => ({ ...row, lineId:row.lineId || String(row.key || 'financial-'+index), payrollAmount:0, socialInsuranceAmount:0, housingFundAmount:0, commercialInsuranceAmount:0, actualCost:0, directCostAmount:0, laborCost:0 }))
  details.additionalCost = fromSource ? 0 : Math.round((Number(details.additionalCost || 0) + (Number(details.financePayrollVersion) === 1 ? 0 : Number(details.taxAmount || 0))) * 100) / 100
  return { ...details, employeeCostVersion:2, financePayrollVersion:1, taxAmount:0 }
}

export function statementSourceCostHint(details = {}) {
  const lines = details.lines || [], people = details.payrollRows || []
  const sum = (rows,field) => rows.reduce((n,row) => n + Number(row[field] || 0),0)
  const charges = detailedEmployeeCosts(details)
    ? [['社保',sum(people,'employerSocial')],['公积金',sum(people,'employerFund')],['商保',sum(people,'commercialInsurance')]]
    : [['社保',sum(lines,'socialInsuranceAmount')],['公积金',sum(lines,'housingFundAmount')],['商保',sum(lines,'commercialInsuranceAmount')]]
  const entries = charges.filter(([,amount]) => amount > 0)
  return entries.length ? '来源资料保留'+entries.map(([label,value]) => label+' '+value.toFixed(2)+' 元').join('、')+'。请核对本期实际承担金额后，在“公司其他成本”明确录入；本单不自动加收客户费用。' : ''
}
