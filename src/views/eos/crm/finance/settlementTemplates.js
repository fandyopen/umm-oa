import { serviceFeeRuleDefinition, managementFeeUnit, feeUnitKey, feeUnitQuantityLabel } from '../contract/serviceFeeRules.js'
import { aggregateEmployeeCosts, detailedEmployeeCosts } from './employeeCosts.js'

export const settlementTemplateSchemas = {
  payroll_service_fee_percentage: {
    name: '代付费用与服务费结算单',
    hint: '比例计算基数与本期代付金额分别填写；例如工资代发可都填写实发工资。身份证号和银行卡请使用文本格式，不需要系统用户编号。',
    fields: [['name', '姓名／费用项目'], ['idNo', '身份证号'], ['bankAccount', '银行账号'], ['bankName', '银行名称'], ['phone', '手机号'], ['baseAmount', '服务费计算基数'], ['payableAmount', '本期代付金额'], ['actualCost', '其他直接成本']]
  },
  unit_price_quantity: {
    name: '工作量计费结算单',
    hint: '实际工作量填本期汇总小时、人天、人月或次数。已填汇总总工时后不再乘人数；结算单价按合同约定的含税口径填写。',
    fields: [['name', '岗位／服务地点'], ['unit', '计量单位'], ['quantity', '实际工作量'], ['unitPrice', '客户结算单价'], ['passThroughAmount', '代付／工资部分'], ['directCostAmount', '其他直接成本']]
  },
  person_acceptance_amount: {
    name: '人员与验收费用结算单',
    hint: '按客户确认的人员或验收项目逐项填写金额；服务期间可跨自然月，服务月份用于账单归属。额外加收须填写原因，不能把加收比例自动视作税率。',
    fields: [['name', '姓名／验收项目'], ['idNo', '身份证号'], ['amount', '客户确认金额'], ['passThroughAmount', '代付／工资部分'], ['directCostAmount', '其他直接成本']]
  }
}

export const newSettlementLine = () => ({ key: Date.now() + '-' + Math.random(), name: '', idNo: '', bankAccount: '', bankName: '', phone: '', unit: 'hour', quantity: 0, unitPrice: 0, fixedFeeAmount: 0, baseAmount: 0, payableAmount: 0, actualCost: 0, passThroughAmount: 0, payrollAmount: 0, socialInsuranceAmount: 0, housingFundAmount: 0, commercialInsuranceAmount: 0, directCostAmount: 0, amount: 0 })
export const settlementServiceFields = [
  { key: 'payrollAmount', flag: 'payrollService', label: '代发工资' },
  { key: 'socialInsuranceAmount', flag: 'socialInsuranceService', label: '代缴社保' },
  { key: 'housingFundAmount', flag: 'housingFundService', label: '代缴公积金' },
  { key: 'commercialInsuranceAmount', flag: 'commercialInsuranceService', label: '商业保险' }
]
export function normalizeSettlementLine(row, template, config = {}) {
  const result = { ...newSettlementLine(), ...row }
  if (!serviceFeeRuleDefinition(config.serviceFeeRule) && template === 'payroll_service_fee_percentage' && !Object.prototype.hasOwnProperty.call(row, 'payableAmount') && !settlementServiceFields.some(field => Object.prototype.hasOwnProperty.call(row, field.key))) result.payableAmount = row.baseAmount || 0
  if (serviceFeeRuleDefinition(config.serviceFeeRule)?.fixed && Number(row.amount || 0) > 0 && !Number(row.fixedFeeAmount || 0)) {
    const pass = settlementServiceFields.reduce((sum,field)=>sum+Number(row[field.key]||0),0)+Number(row.passThroughAmount||row.payableAmount||0)
    if(Number(row.amount)>=pass) { result.fixedFeeAmount=Number(row.amount)-pass;result.amount=0 }
  }
  return result
}
export const hasSettlementServiceConfig = config => settlementServiceFields.some(field => Object.prototype.hasOwnProperty.call(config, field.flag))
export function settlementSchema(template, config = {}, details = {}) {
  details=aggregateEmployeeCosts(details,config)
  const schema = settlementTemplateSchemas[template] || settlementTemplateSchemas.payroll_service_fee_percentage
  const legacyKey = template === 'payroll_service_fee_percentage' ? 'payableAmount' : 'passThroughAmount'
  const configured = hasSettlementServiceConfig(config)
  const services = settlementServiceFields.filter(field => !configured || config[field.flag] === true)
  const rule = serviceFeeRuleDefinition(config.serviceFeeRule)
  const unit = managementFeeUnit(config.serviceFeeRule, config)
  const fields = rule ? [
    ['name', template === 'unit_price_quantity' ? '岗位／服务地点' : '姓名／费用项目'],
    ...(template === 'payroll_service_fee_percentage' ? [['idNo', '身份证号'], ['bankAccount', '银行账号'], ['bankName', '银行名称'], ['phone', '手机号']] : []),
    ...(rule.management ? [['quantity', feeUnitQuantityLabel(unit)], ['unitPrice', '管理费单价' + (config.managementFeeUnitLabel || '')]] : []),
    ...(rule.percentage ? [['baseAmount', '代发计费基数']] : []),
    ...(rule.fixed ? [['fixedFeeAmount','固定服务费／验收服务费']] : []),
    ...services.map(service => [service.key, service.label]),
    [template === 'payroll_service_fee_percentage' ? 'actualCost' : 'directCostAmount', '其他直接成本']
  ] : schema.fields.flatMap(field => field[0] === legacyKey ? services.map(service => [service.key, service.label]) : [field])
  if ((details.lines || []).some(row => Number(row[legacyKey] || 0) > 0)) fields.push([legacyKey, '历史代付合计'])
  const hint = rule
    ? (rule.management ? '管理费＝管理费单价×' + feeUnitQuantityLabel(unit) + '，数量填写本期汇总值，不再乘人数。' : '') + (rule.percentage ? '代发比例服务费＝代发计费基数×合同约定比例，基数按双方确认的代发总额度填写。' : '') + (rule.fixed?'逐人或逐项填写双方确认的固定服务费，代付费用单独填写。':'') + ' 客户应付金额＝服务费＋代付合计＋其他加收；代付资金不计提成。'
    : template === 'payroll_service_fee_percentage'
    ? '服务费计算基数与各项代付金额分别填写。客户应付金额＝代付合计＋按合同比例计算的服务费＋其他加收。'
    : schema.hint + ' 客户结算金额已包含本行代付费用，代付金额不会再次加到账单上；公司自担的人工等成本填入其他直接成本。'
  const bundled=config.pricingMode==='bundled'
  const labels={payrollAmount:'员工应发合计（含个人扣款）',socialInsuranceAmount:'公司社保合计',housingFundAmount:'公司公积金合计',commercialInsuranceAmount:'公司商保合计',unitPrice:bundled?'综合含税单价':'管理费单价'}
  if(Number(details.billQuoteVersion)===2)return {...schema,fields:[...fields.filter(([key])=>['name','unit','quantity','unitPrice','baseAmount','fixedFeeAmount','amount'].includes(key)).map(([key,label])=>[key,key==='unitPrice'?'结算单价（元）':label]),['otherFees','其他费用（元）'],['serviceFeeTotal','服务费总额（元）'],['remark','备注']],hint:config.payrollService===true?details.companyBearsIncomeTax===true?'本行总额包含本行其他费用；代发工资按人员约定工资另计，公司承担个税只计公司成本，不扣工资、不自动加收客户。':'本行服务费总额包含本行其他费用；代发工资按人员税前工资另计，员工承担个税已含在工资中，不重复计费。':'本行服务费总额包含本行其他费用；未勾选代发工资，不另计人员工资。'}
  return { ...schema, fields:fields.map(([key,label])=>[key,(detailedEmployeeCosts(details)||bundled)&&labels[key]?labels[key]:label]), hint:bundled?'客户应付＝综合含税单价×工作量＋其他加收；工资和保险已包含在报价中，不再重复加收。个人扣款不重复计入成本。':hint }
}

export function calculateSettlement(template, details = {}, config = {}) {
  return calculateMonthly(template,details,config,false)
}
export function calculateCustomerBill(template,details={},config={}) {
  return calculateMonthly(template,details,config,true)
}
export function customerLineAmount(row={},template='unit_price_quantity',config={}) {
  const n=value=>Number(value||0),round=value=>Math.round((value+Number.EPSILON)*100)/100,rule=serviceFeeRuleDefinition(config.serviceFeeRule)
  let base=0
  if(rule){if(rule.management)base+=round(n(row.quantity)*n(row.unitPrice));if(rule.percentage)base+=round(n(row.baseAmount)*n(config.serviceFeePercent)/100);if(rule.fixed)base+=n(row.fixedFeeAmount??row.amount)}
  else base=template==='unit_price_quantity'?round(n(row.quantity)*n(row.unitPrice)):template==='payroll_service_fee_percentage'?round(n(row.baseAmount)*n(config.serviceFeePercent)/100):n(row.amount)
  return round(base+n(row.otherFees))
}
function calculateMonthly(template, details, config, billOnly) {
  details=aggregateEmployeeCosts(details,config)
  const n = value => Number(value || 0)
  const round = value => Math.round((value + Number.EPSILON) * 100) / 100
  const lines = details.lines || []
  if(Number(details.billQuoteVersion)===2){
    let amount=0,other=0,error=details.employeeCostError||''
    for(const row of lines){const automatic=customerLineAmount(row,template,config),total=row.serviceFeeTotal==null||row.serviceFeeTotal===''?automatic:n(row.serviceFeeTotal);if(!Number.isFinite(total)||total<0||!Number.isFinite(n(row.otherFees))||n(row.otherFees)<0)error='服务费总额和其他费用须为非负金额';amount+=round(total);other+=n(row.otherFees)}
    amount=round(amount)
    const fee=round(amount-other)
    const payroll=config.payrollService===true?round((details.payrollRows||[]).reduce((sum,row)=>sum+(detailedEmployeeCosts(details)?n(row.grossAmount):n(row.payrollAmount)+(details.companyBearsIncomeTax===true?0:n(row.incomeTax))),0)):0
    const companyIncomeTaxAmount=config.payrollService===true&&details.companyBearsIncomeTax===true?round((details.payrollRows||[]).reduce((sum,row)=>sum+n(row.incomeTax),0)):0
    if(config.payrollService===true&&(details.payrollRows||[]).some(row=>!Number.isFinite(n(row.incomeTax))||n(row.incomeTax)<0||!Number.isFinite(n(row.payrollAmount))||n(row.payrollAmount)<0))error='员工工资和个税须为非负金额'
    amount=round(amount+payroll)
    if(billOnly)return {amount,error,serviceScopeError:error}
    if(Number(details.financePayrollVersion)===1){
      const wages=details.payrollRows||[],wageCostAmount=round(wages.reduce((sum,row)=>sum+n(row.payrollAmount),0)),incomeTaxAmount=round(wages.reduce((sum,row)=>sum+n(row.incomeTax),0)),employeeIncomeTaxAmount=round(incomeTaxAmount-companyIncomeTaxAmount)
      const personalDeductionAmount=round(payroll-wageCostAmount-employeeIncomeTaxAmount),otherCostAmount=round(n(details.additionalCost)),directCostAmount=round(payroll+companyIncomeTaxAmount+otherCostAmount)
      return {amount,serviceFeeAmount:fee,commissionableAmount:Math.max(0,fee),directCostAmount,grossMargin:round(amount-directCostAmount),wageCostAmount,incomeTaxAmount,employeeIncomeTaxAmount,companyIncomeTaxAmount,personalDeductionAmount,otherCostAmount,error,serviceScopeError:error}
    }
    const cost=round((detailedEmployeeCosts(details)?(details.payrollRows||[]).reduce((sum,row)=>sum+n(row.laborCost),0):lines.reduce((sum,row)=>sum+settlementServiceFields.filter(field=>!config.payrollService||field.key!=='payrollAmount').reduce((total,field)=>total+n(row[field.key]),0),0)+payroll+companyIncomeTaxAmount)+lines.reduce((sum,row)=>sum+n(row.actualCost)+n(row.directCostAmount),0)+n(details.additionalCost))
    return {amount,serviceFeeAmount:fee,commissionableAmount:Math.max(0,fee),directCostAmount:cost,grossMargin:round(amount-cost-n(details.taxAmount)),error,serviceScopeError:error}
  }
  let revenue = 0, pass = 0, cost = 0, fee = 0, error = details.employeeCostError || ''
  const detailed=detailedEmployeeCosts(details),bundled=config.pricingMode==='bundled'
  const configured = hasSettlementServiceConfig(config)
  const rule = serviceFeeRuleDefinition(config.serviceFeeRule)
  let managementAmount = 0, percentageBase = 0, fixedAmount = 0
  for (const row of lines) {
    const legacyKey = template === 'payroll_service_fee_percentage' ? 'payableAmount' : 'passThroughAmount'
    const otherKey = template === 'payroll_service_fee_percentage' ? 'passThroughAmount' : 'payableAmount'
    if (n(row[otherKey]) !== 0) error = '代付字段与当前结算模板不匹配'
    if (rule && !rule.management && (n(row.quantity) !== 0 || n(row.unitPrice) !== 0)) error = '当前服务费规则不包含管理费，请清除管理费数量和单价'
    if (rule && !rule.percentage && n(row.baseAmount) !== 0) error = '当前服务费规则不包含代发比例费用，请清除代发计费基数'
    if (rule && !rule.fixed && n(row.amount) !== 0) error = '当前服务费规则按管理费及代发比例计算，请使用对应规则明细模板'
    if (rule?.fixed && n(row.amount) !== 0 && n(row.fixedFeeAmount) !== 0) error = '固定服务费与历史客户确认金额不能重复填写'
    const breakdown = settlementServiceFields.reduce((sum, field) => {
      const value = n(row[field.key])
      if (configured && config[field.flag] !== true && value !== 0) error = '合同生效版本未包含' + field.label + '，请移除对应金额'
      return sum + value
    }, 0)
    const legacy = n(row[legacyKey] ?? (!rule && template === 'payroll_service_fee_percentage' && !settlementServiceFields.some(field => Object.prototype.hasOwnProperty.call(row, field.key)) ? row.baseAmount : 0))
    if (configured && legacy !== 0) error = '历史代付合计尚未拆分，请按合同服务内容填写各项金额，再清零历史代付合计'
    if (legacy !== 0 && breakdown !== 0) error = '请清零历史代付合计，避免与已拆分的代付金额重复计算'
    pass += breakdown + legacy
    const rowServiceFee=row.serviceFeeTotal==null||row.serviceFeeTotal===''?round(n(row.quantity)*n(row.unitPrice)):n(row.serviceFeeTotal)
    if(!Number.isFinite(rowServiceFee)||rowServiceFee<0)error='服务费总额须为非负金额'
    if (rule?.management) managementAmount += rowServiceFee
    if (rule?.percentage) percentageBase += n(row.baseAmount)
    if (rule?.fixed) fixedAmount += n(row.amount) !== 0 ? n(row.amount)-breakdown-legacy : n(row.fixedFeeAmount)
    if (template === 'payroll_service_fee_percentage') {
      if(!billOnly)cost += n(row.actualCost)
    } else {
      revenue += template === 'unit_price_quantity' ? rowServiceFee : n(row.amount)
      if(!billOnly)cost += n(row.directCostAmount)
    }
  }
  if (rule) {
    if (rule.management && !feeUnitKey(managementFeeUnit(config.serviceFeeRule, config))) error = '合同尚未设置有效的管理费计量单位，请先完善合同规则'
    fee = round(managementAmount + fixedAmount + round(percentageBase * n(config.serviceFeePercent) / 100))
    revenue = pass + fee + n(details.additionalAmount)
  } else if (template === 'payroll_service_fee_percentage') {
    fee = round(lines.reduce((sum, row) => sum + n(row.baseAmount), 0) * n(config.serviceFeePercent) / 100)
    revenue = pass + fee + n(details.additionalAmount)
  } else {
    revenue += n(details.additionalAmount)
    fee = revenue - pass
  }
  if(bundled){if(!rule?.management||rule?.percentage)error='综合包干报价只支持单价乘工作量';revenue=round(managementAmount+n(details.additionalAmount));fee=round(revenue-pass)}
  if(!billOnly)cost += (detailed?(details.payrollRows||[]).reduce((sum,row)=>sum+n(row.laborCost),0):pass) + n(details.additionalCost)
  const serviceScopeError = error
  if (!error && !bundled && fee < 0) error = '代付合计不能超过客户结算金额，请核对客户单价、工作量及代付费用是否已包含在报价中'
  if(billOnly)return {amount:round(revenue),error,serviceScopeError}
  return { amount: round(revenue), serviceFeeAmount: round(fee), commissionableAmount: Math.max(0, round(fee)), directCostAmount: round(cost), grossMargin: round(revenue - cost - n(details.taxAmount)), error, serviceScopeError }
}

export function readSettlementRows(rows, template, config = {}) {
  if (!settlementTemplateSchemas[template]) throw new Error('请选择结算模板')
  const schema = settlementSchema(template, config)
  const textFields = new Set(['name', 'idNo', 'bankAccount', 'bankName', 'phone', 'unit'])
  const legacyFields = settlementTemplateSchemas[template].fields.filter(([key]) => ['payableAmount', 'passThroughAmount'].includes(key))
  const quantityUnits = { '计费人月': 'm', '计费人天': 't', '汇总工时': 'h', '实际服务人次': 'c' }
  const managementPrices = [...new Set(rows.flatMap(row => Object.keys(row).filter(label => label.startsWith('管理费单价'))))]
  const allFields = [...schema.fields, ...settlementTemplateSchemas[template].fields, ...settlementServiceFields.map(field => [field.key, field.label]), ...legacyFields, ...managementPrices.map(label=>['unitPrice',label]), ...Object.keys(quantityUnits).map(label=>['quantity',label]), ['unitPrice','结算单价（元）'],['otherFees','其他费用（元）'],['remark','备注'],['serviceFeeTotal','服务费总额（元）'],['baseAmount','代发计费基数'], ['payableAmount', '本期代付金额'], ['passThroughAmount', '代付／工资部分']]
  const imported = rows.filter(row => allFields.some(([, label]) => row[label] !== undefined && row[label] !== '')).map((row, index) => {
    const result = newSettlementLine()
    const seen = new Set()
    allFields.forEach(([key, label]) => {
      if (seen.has(key) || row[label] === undefined) return
      seen.add(key)
      const value = row[label]
      if(key==='serviceFeeTotal'&&(value===''||value==null)){result[key]=null;return}
      if (['idNo','bankAccount'].includes(key) && typeof value === 'number') throw new Error('第 '+(index+2)+' 行“'+label+'”请设为文本后重新填写，避免Excel丢失尾号')
      if (textFields.has(key)||key==='remark') result[key] = value == null ? '' : String(value).trim()
      else {
        const number = value === '' || value == null ? 0 : Number(String(value).replace(/,/g, ''))
        if (!Number.isFinite(number) || number < 0 || Math.abs(number * 100 - Math.round(number * 100)) > 0.00001) throw new Error('第 ' + (index + 2) + ' 行“' + label + '”须为非负数，最多两位小数')
        result[key] = number
      }
    })
    if (!result.name) throw new Error('第 ' + (index + 2) + ' 行请填写人员或费用项目名称')
    const rule = serviceFeeRuleDefinition(config.serviceFeeRule)
    const importedUnit = { hour: 'h', day: 't', person_month: 'm', piece: 'c', m: 'm', t: 't', h: 'h', c: 'c', '小时': 'h', '时': 'h', '人天': 't', '天': 't', '人月': 'm', '月': 'm', '次': 'c', '件': 'c' }[String(row['计量单位'] || '')]
    if (rule?.management && row['计量单位'] && importedUnit !== managementFeeUnit(config.serviceFeeRule, config)) throw new Error('第 ' + (index + 2) + ' 行计量单位与合同不一致，请使用当前合同的结算模板')
    if (rule?.management && Object.entries(quantityUnits).some(([label,unit])=>row[label] !== undefined && row[label] !== '' && unit !== managementFeeUnit(config.serviceFeeRule,config))) throw new Error('第 ' + (index + 2) + ' 行数量单位与合同不一致，请使用当前合同的结算模板')
    const calculation = calculateSettlement(template, { lines: [result] }, config)
    if (calculation.serviceScopeError) throw new Error('第 ' + (index + 2) + ' 行' + calculation.serviceScopeError)
    return result
  })
  return imported
}
