export const employeeCostFields = [['grossPay','应发工资'],['wageAdjustment','本期调整'],['employeeSocial','个人社保（含医保）'],['employeeFund','个人公积金'],['incomeTax','个人所得税'],['otherDeduction','其他个人扣款'],['employerSocial','公司社保'],['employerFund','公司公积金'],['commercialInsurance','公司商保'],['socialBase','社保缴费基数'],['fundBase','公积金缴费基数']]
export const detailedEmployeeCosts = details => Number(details?.employeeCostVersion) === 2
export const employeeServiceFlags = ['payrollService','socialInsuranceService','housingFundService','commercialInsuranceService']
export const employeeFieldService = {grossPay:'payrollService',wageAdjustment:'payrollService',incomeTax:'payrollService',otherDeduction:'payrollService',employeeSocial:'socialInsuranceService',employerSocial:'socialInsuranceService',socialBase:'socialInsuranceService',employeeFund:'housingFundService',employerFund:'housingFundService',fundBase:'housingFundService',commercialInsurance:'commercialInsuranceService'}
export const hasEmployeeServices = config => employeeServiceFlags.some(flag=>config?.[flag]===true)
export const employeeCostFieldsFor = (config={}) => employeeCostFields.filter(([field])=>!employeeServiceFlags.some(flag=>Object.prototype.hasOwnProperty.call(config,flag))||config[employeeFieldService[field]]===true)
export const projectEmployeeCostFieldsFor = config => employeeCostFieldsFor(config).filter(([field])=>['grossPay','wageAdjustment','otherDeduction','incomeTax'].includes(field)).map(([field,label])=>[field,field==='incomeTax'?'税费（个人所得税）':label])
export function projectEmployeeInput(row={}) {return {...row,incomeTax:row.incomeTax||0,...Object.fromEntries(employeeCostFields.filter(([field])=>!['grossPay','wageAdjustment','otherDeduction','incomeTax'].includes(field)).map(([field])=>[field,0])),allocationConfirmed:false}}
export function coveredEmployee(row,config={}) {const allowed=new Set(employeeCostFieldsFor(config).map(([field])=>field));return {...row,...Object.fromEntries(employeeCostFields.filter(([field])=>!allowed.has(field)).map(([field])=>[field,0]))}}
const n = value => Number(value || 0)
const round = value => Math.round((value + Number.EPSILON) * 100) / 100
export function employeeCost(row={},config) {
  if(config)row=coveredEmployee(row,config)
  const payroll=!config || config.payrollService===true
  const result={...row,...Object.fromEntries(employeeCostFields.map(([field])=>[field,n(row[field])]))}
  result.grossAmount=round(result.grossPay+result.wageAdjustment)
  result.companyBearsIncomeTax=payroll&&row.companyBearsIncomeTax===true
  result.employeeIncomeTax=payroll&&!result.companyBearsIncomeTax?result.incomeTax:0
  result.companyIncomeTax=result.companyBearsIncomeTax?result.incomeTax:0
  result.payrollAmount=payroll?round(result.grossAmount-result.employeeSocial-result.employeeFund-result.employeeIncomeTax-result.otherDeduction):0
  result.laborCost=round(result.grossAmount+result.companyIncomeTax+result.employerSocial+result.employerFund+result.commercialInsurance+(payroll?0:result.employeeSocial+result.employeeFund))
  return result
}
export function aggregateEmployeeCosts(details={},config={}) {
  if(!detailedEmployeeCosts(details))return details
  const fields=['payrollAmount','socialInsuranceAmount','housingFundAmount','commercialInsuranceAmount','employeeNetAmount','employeeTaxAmount','employeePersonalContribution','laborCost']
  const lines=(details.lines||[]).map(row=>({...row,...Object.fromEntries(fields.map(field=>[field,0]))}))
  const index=new Map(lines.map(row=>[row.lineId,row])),phones=new Set()
  let employeeCostError=''
  const configured=employeeServiceFlags.some(flag=>Object.prototype.hasOwnProperty.call(config,flag))
  const payrollRows=((configured&&!hasEmployeeServices(config)?[]:details.payrollRows)||[]).map(input=>{
    const person={...input,companyBearsIncomeTax:details.companyBearsIncomeTax===true&&config.payrollService===true}
    const row=Number(details.financePayrollVersion)===1&&config.payrollService===true?employeeCost(person):employeeCost(person,config),line=index.get(row.billingLineId)
    if(!line&&(Number(details.billQuoteVersion)!==2||row.billingLineId))employeeCostError='请为每名员工选择有效的计费岗位／服务地点，或直接填写服务岗位'
    if(!/^1\d{10}$/.test(String(row.phone||''))||phones.has(String(row.phone)))employeeCostError='员工手机号须为11位且不能重复'
    phones.add(String(row.phone))
    for(const [field,label] of employeeCostFields)if(!Number.isFinite(row[field])||(field!=='wageAdjustment'&&row[field]<0))employeeCostError=label+'金额无效'
    if(row.grossAmount<0||row.payrollAmount<0)employeeCostError='员工应发和实发不能为负数，请核对个人扣款'
    if(line){
      const values={payrollAmount:config.payrollService?row.grossAmount:0,socialInsuranceAmount:config.socialInsuranceService?row.employerSocial+(config.payrollService?0:row.employeeSocial):0,housingFundAmount:config.housingFundService?row.employerFund+(config.payrollService?0:row.employeeFund):0,commercialInsuranceAmount:config.commercialInsuranceService?row.commercialInsurance:0,employeeNetAmount:row.payrollAmount,employeeTaxAmount:row.incomeTax,employeePersonalContribution:row.employeeSocial+row.employeeFund,laborCost:row.laborCost}
      for(const [field,value] of Object.entries(values))line[field]=round(line[field]+value)
    }
    return row
  })
  if(new Set(lines.map(row=>row.lineId)).size!==lines.length||lines.some(row=>!row.lineId))employeeCostError='计费岗位标识缺失或重复'
  return {...details,lines,payrollRows,employeeCostError}
}
