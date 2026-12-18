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

export const newSettlementLine = () => ({ key: Date.now() + '-' + Math.random(), name: '', idNo: '', bankAccount: '', bankName: '', phone: '', unit: 'hour', quantity: 0, unitPrice: 0, baseAmount: 0, payableAmount: 0, actualCost: 0, passThroughAmount: 0, directCostAmount: 0, amount: 0 })
export function calculateSettlement(template, details = {}, config = {}) {
  const n = value => Number(value || 0)
  const round = value => Math.round((value + Number.EPSILON) * 100) / 100
  const lines = details.lines || []
  let revenue = 0, pass = 0, cost = 0, fee = 0
  for (const row of lines) {
    if (template === 'payroll_service_fee_percentage') {
      pass += n(row.payableAmount ?? row.baseAmount)
      cost += n(row.actualCost)
    } else {
      revenue += template === 'unit_price_quantity' ? round(n(row.quantity) * n(row.unitPrice)) : n(row.amount)
      pass += n(row.passThroughAmount)
      cost += n(row.directCostAmount)
    }
  }
  if (template === 'payroll_service_fee_percentage') {
    fee = round(lines.reduce((sum, row) => sum + n(row.baseAmount), 0) * n(config.serviceFeePercent) / 100)
    revenue = pass + fee + n(details.additionalAmount)
  } else {
    revenue += n(details.additionalAmount)
    fee = revenue - pass
  }
  cost += pass + n(details.additionalCost)
  return { amount: round(revenue), serviceFeeAmount: round(fee), directCostAmount: round(cost), grossMargin: round(revenue - cost - n(details.taxAmount)) }
}

export function readSettlementRows(rows, template) {
  const schema = settlementTemplateSchemas[template]
  if (!schema) throw new Error('请选择结算模板')
  const textFields = new Set(['name', 'idNo', 'bankAccount', 'bankName', 'phone', 'unit'])
  return rows.filter(row => schema.fields.some(([, label]) => row[label] !== undefined && row[label] !== '')).map((row, index) => {
    const result = newSettlementLine()
    schema.fields.forEach(([key, label]) => {
      const value = row[label]
      if (['idNo','bankAccount'].includes(key) && typeof value === 'number') throw new Error('第 '+(index+2)+' 行“'+label+'”请设为文本后重新填写，避免Excel丢失尾号')
      if (textFields.has(key)) result[key] = value == null ? '' : String(value).trim()
      else {
        const number = value === '' || value == null ? 0 : Number(String(value).replace(/,/g, ''))
        if (!Number.isFinite(number) || number < 0 || Math.abs(number * 100 - Math.round(number * 100)) > 0.00001) throw new Error('第 ' + (index + 2) + ' 行“' + label + '”须为非负数，最多两位小数')
        result[key] = number
      }
    })
    if (!result.name) throw new Error('第 ' + (index + 2) + ' 行请填写人员或费用项目名称')
    return result
  })
}
