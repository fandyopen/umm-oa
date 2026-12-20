import { settlementSchema, calculateCustomerBill, calculateSettlement, customerLineAmount } from '../crm/finance/settlementTemplates.js'
import { serviceFeeRuleDefinition, settlementTemplateForRule, managementFeeUnit, feeUnitKey } from '../crm/contract/serviceFeeRules.js'
import { aggregateEmployeeCosts, employeeCostFields, employeeCostFieldsFor, projectEmployeeCostFieldsFor, detailedEmployeeCosts } from '../crm/finance/employeeCosts.js'

const object = value => {
  if (value && typeof value === 'object' && !Array.isArray(value)) return value
  if (typeof value === 'string') {
    try { const parsed = JSON.parse(value); return parsed && typeof parsed === 'object' && !Array.isArray(parsed) ? parsed : {} } catch (_) { /* Old requests may contain a serialized display value. */ }
  }
  return {}
}
const hasLines = value => Array.isArray(object(value).lines)
const text = value => value == null ? '' : String(value)
const unitLabels = { m: '人月', t: '人天', h: '小时', c: '次／件', month: '人月', day: '人天', hour: '小时', occasion: '次／件', person_month: '人月', piece: '次／件' }
const numberText = value => Number.isFinite(Number(value)) ? String(Number(value)) : '—'
export const serviceFormMoney = value => value == null || value === '' || !Number.isFinite(Number(value)) ? '—' : Number(value).toFixed(2).replace(/\B(?=(\d{3})+(?!\d))/g, ',')

/** Read only the submitted snapshot. In particular, never fetch the current project or contract. */
export function serviceFormSnapshot(payload = {}) {
  payload = object(payload)
  const explicit = object(payload.serviceFormSnapshot)
  if (hasLines(explicit.details)) return explicit
  if (payload.serviceMonth && hasLines(payload.details)) return payload
  const fields = Array.isArray(payload._workflowDisplay) ? payload._workflowDisplay : []
  const saved = fields.find(field => field && field.label === '服务资料' && hasLines(field.value))
  if (!saved || !(payload.formId || payload.deliveryProjectFollowup || payload.projectServiceForm)) return null
  const label = (...names) => text(fields.find(field => field && names.includes(field.label))?.value)
  return {
    projectName: label('项目', '项目名称'), customerName: label('客户', '客户名称'), contractName: label('合同', '关联合同'),
    serviceMonth: label('服务月份') || payload.serviceMonth, settlementTemplate: payload.settlementTemplate,
    details: object(saved.value)
  }
}

export function serviceFormView(snapshot = {}) {
  snapshot = object(snapshot)
  const originalDetails = object(snapshot.details)
  const savedConfig = object(originalDetails.serviceConfig)
  const config = { ...savedConfig, serviceFeeRule: originalDetails.serviceFeeRule || savedConfig.serviceFeeRule }
  const details=aggregateEmployeeCosts(originalDetails,config)
  const rule = serviceFeeRuleDefinition(config.serviceFeeRule)
  const lines = Array.isArray(details.lines) ? details.lines.filter(row => row && typeof row === 'object' && !Array.isArray(row)) : []
  const legacyTemplate = lines.some(row => Number(row.quantity) || Number(row.unitPrice)) ? 'unit_price_quantity'
    : lines.some(row => Number(row.amount)) ? 'person_acceptance_amount' : 'payroll_service_fee_percentage'
  const template = snapshot.settlementTemplate || details.settlementTemplate || settlementTemplateForRule(config.serviceFeeRule, legacyTemplate)
  const unit = managementFeeUnit(config.serviceFeeRule, config)
  const explicitQuote=Number(details.billQuoteVersion)===2
  const companyTax=config.payrollService===true&&details.companyBearsIncomeTax===true
  const ruleName = rule?.fixed ? '固定服务费／验收服务费' : rule?.management && rule?.percentage ? '管理费＋代发比例服务费'
    : rule?.management ? '管理费' : rule?.percentage ? '代发比例服务费' : '按合同原结算口径'
  const overview = [
    { key: 'project', label: '项目', value: text(snapshot.projectName) || '—' },
    { key: 'month', label: '服务月份', value: text(snapshot.serviceMonth) || '—' },
    ...(snapshot.customerName ? [{ key: 'customer', label: '客户', value: text(snapshot.customerName) }] : []),
    ...(snapshot.contractName ? [{ key: 'contract', label: '合同', value: text(snapshot.contractName) }] : []),
    ...(snapshot.handlerName !== undefined ? [{ key: 'handler', label: '办事负责人', value: text(snapshot.handlerName) || '未指定' }] : []),
    ...(details.contractVersion ? [{ key: 'version', label: '合同版本', value: '第 ' + details.contractVersion + ' 版' }] : []),
    { key: 'rule', label: '服务费规则', value: ruleName },
    ...(config.payrollService===true?[{key:'taxBearer',label:'员工个税承担方',value:companyTax?'本公司承担（不扣员工工资）':'员工承担（从工资扣除）'}]:[]),
    ...(!explicitQuote?[{ key: 'pricingMode',label:'客户计价口径',value:config.pricingMode==='bundled'?'综合含税报价（人工保险已包含）':'管理费及代付费用分别收取'}]:[]),
    ...(rule?.management ? [{ key: 'unit', label: '管理费计量单位', value: unitLabels[unit] || unitLabels[feeUnitKey(unit)] || '按合同约定' }] : []),
    ...(rule?.percentage || !rule && template === 'payroll_service_fee_percentage' ? [{ key: 'percent', label: '代发服务费比例', value: numberText(config.serviceFeePercent || 0) + '%' }] : [])
  ]
  const schema = settlementSchema(template, config, { ...details, lines })
  const identityFields = new Set(['idNo', 'bankAccount', 'bankName', 'phone'])
  const stringFields = new Set(['name', 'remark','idNo', 'bankAccount', 'bankName', 'phone', 'unit'])
  const feeFields = schema.fields.filter(([key]) => ['name','unit','quantity','unitPrice','baseAmount','fixedFeeAmount','amount',...(explicitQuote?['otherFees','serviceFeeTotal','remark']:[])].includes(key))
    .map(([key, label]) => ({ key, label: key === 'unitPrice' && rule?.management && !explicitQuote ? '管理费单价（元）' : label }))
    .flatMap(field=>field.key==='unitPrice'&&!explicitQuote?[field,{key:'serviceFeeTotal',label:'服务费总额（元）'}]:[field])
  const feeRows = lines.map((row, index) => ({ key: 'fee-' + index, ...Object.fromEntries(feeFields.map(field => [field.key,
    field.key === 'unit' ? unitLabels[row[field.key]] || '按合同约定'
      : stringFields.has(field.key) ? text(row[field.key]) || '—'
      : field.key === 'quantity' ? numberText(row[field.key] || 0) : serviceFormMoney(field.key==='serviceFeeTotal'?(row.serviceFeeTotal??(explicitQuote?customerLineAmount(row,template,config):Number(row.quantity||0)*Number(row.unitPrice||0))):row[field.key] ?? 0)])) }))
  const calculation = calculateCustomerBill(template, { ...details, lines }, config)
  const financeCalculation=calculateSettlement(template,{...details,lines},config)
  const wages=Array.isArray(details.payrollRows)&&details.payrollRows.length?details.payrollRows:!detailedEmployeeCosts(details)?lines:[]
  const payrollExpense=config.payrollService===false?0:wages.reduce((sum,row)=>sum+(detailedEmployeeCosts(details)?Number(row.grossAmount||0):Number(row.payrollAmount||0)+(companyTax?0:Number(row.incomeTax||0))),0)
  const incomeTax=config.payrollService===false?0:wages.reduce((sum,row)=>sum+Number(row.incomeTax||0),0)
  const otherFees=explicitQuote?lines.reduce((sum,row)=>sum+Number(row.otherFees||0),0):Math.max(0,Number(calculation.amount||0)-Number(financeCalculation.serviceFeeAmount||0)-payrollExpense)
  const summary = [
    ['serviceFeeAmount','服务费',financeCalculation.serviceFeeAmount||0],
    ['payrollExpense',companyTax?'约定工资费用（不含公司个税）':'工资费用（税前）',payrollExpense],
    ['otherFees','其他费用',otherFees],
    ['incomeTax',companyTax?'员工承担个税':'税费（个税，已含工资）',companyTax?0:incomeTax],
    ...(companyTax?[['companyIncomeTax','公司承担个税',incomeTax]]:[]),
    ['amount', '本期客户结算金额', calculation.error ? null : calculation.amount],
  ].map(([key, label, value]) => ({ key, label: label + '（元）', value: serviceFormMoney(value) }))
  const summaryNote=config.payrollService===true?companyTax?'客户结算金额＝服务费＋约定工资费用＋其他费用；个税由公司另行承担，计入公司成本，不扣员工工资，也不自动加收客户。':'客户结算金额＝服务费＋税前工资费用＋其他费用；个税已包含在工资内，不重复加收。':'客户结算金额＝服务费＋其他费用；未勾选代发工资，不另计人员工资。'
  const notes = [['socialInsurance', '社保购买说明'], ['housingFund', '公积金购买说明'], ['commercialInsurance', '商保购买说明'], ['remark', '备注']]
    .filter(([key]) => text(details[key]).trim() && (key==='remark'||config[{socialInsurance:'socialInsuranceService',housingFund:'housingFundService',commercialInsurance:'commercialInsuranceService'}[key]]===true || !detailedEmployeeCosts(details)&&!Object.prototype.hasOwnProperty.call(config,{socialInsurance:'socialInsuranceService',housingFund:'housingFundService',commercialInsurance:'commercialInsuranceService'}[key]))).map(([key, label]) => ({ key, label, value: text(details[key]) }))
  const savedWages = Array.isArray(details.payrollRows) ? details.payrollRows : []
  const payrollFields = [['name','员工姓名'],['phone','手机号'],['positionName','服务岗位'],['startDate','项目开始日期'],['accountName','收款户名'],['bankName','银行名称'],['bankAccount','银行账号'],['payrollAmount','核定实发工资（元）'],['incomeTax','税费（个人所得税）（元）'],['contractStart','劳动合同开始日期'],['contractEnd','劳动合同截止日期']]
    .filter(([key])=>key!=='startDate'&&(!detailedEmployeeCosts(details)||key!=='incomeTax')&&(config.payrollService!==false||!['accountName','bankName','bankAccount','payrollAmount','incomeTax'].includes(key)) && (['name','phone','bankAccount','payrollAmount','incomeTax'].includes(key) || savedWages.some(row=>text(row[key]).trim()))).map(([key,label])=>({key,label}))
  if(detailedEmployeeCosts(details))payrollFields.push(...(explicitQuote?projectEmployeeCostFieldsFor(config):employeeCostFieldsFor(config)).map(([key,label])=>({key,label:(key==='grossPay'&&companyTax?'约定工资':label)+'（元）'})))
  const payrollNumbers=new Set(['payrollAmount','laborCost',...employeeCostFields.map(([field])=>field)])
  const payrollRows = savedWages.map((row, index) => ({ key: 'wage-' + index,
    ...Object.fromEntries(payrollFields.map(field=>[field.key,payrollNumbers.has(field.key)?serviceFormMoney(row[field.key]??0):text(row[field.key])||'—']))
  }))
  return { overview, feeFields, feeRows, summary, summaryNote, notes, payrollFields, payrollRows, calculationError: calculation.error }
}

/** Mobile uses the same labels and frozen values without rendering any raw configuration objects. */
export function serviceFormApprovalGroups(snapshot) {
  const view = serviceFormView(snapshot)
  const group = (key, title, rows) => ({ key, title, depth: 0, rows: rows.map(row => ({ key: row.key, title: row.label, value: row.value })), configured: [], attachment: '' })
  return [
    group('service-overview', '服务表单', view.overview),
    ...view.feeRows.map((row, index) => group(row.key, '费用明细 · ' + (index + 1), view.feeFields.map(field => ({ ...field, value: row[field.key] })))),
    ...(view.calculationError ? [group('service-error', '金额核对提示', [{ key: 'error', label: '提示', value: view.calculationError }])] : []),
    ...view.payrollRows.map((row, index) => group(row.key, '员工实发工资 · ' + (index + 1), view.payrollFields.map(field => ({ ...field, value: row[field.key] })))),
    ...(view.notes.length ? [group('service-notes', '服务说明', view.notes)] : []),
    group('service-summary', '金额汇总', [...view.summary,{key:'summaryNote',label:'汇总口径',value:view.summaryNote}])
  ]
}
