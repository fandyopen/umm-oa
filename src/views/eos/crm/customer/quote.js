import { calculateProjectEstimate, estimateLineAmount, newEstimateInput } from '../../delivery/costEstimates/calculator.js'
export const quoteUnits = { m:'元/人/月', t:'元/人/天', h:'元/人/小时', c:'元/人/次', percent:'固定百分比' }
export const newPosition = () => ({ name:'', count:undefined, unit:'m', price:undefined, quantity:undefined })
export const quoteQuantity = { t:'合计人天', h:'合计工时', c:'服务人次', percent:'计提基数（元）', m:'按需求人数' }
export function quoteEstimate(positions, cost) {
  if (!positions.length) return {error:'请先添加岗位或服务人数'}
  try {
    const input = newEstimateInput()
    input.invoiceMode = 'detail'
    input.serviceFeeRule = 'fee7'
    input.lines = positions.map(row => {
      if (row.price == null || row.price === '') throw new Error('请填写每一项的报价')
      const percent = row.unit === 'percent'
      if (percent && row.price > 100) throw new Error('比例不能超过 100%')
      const line = { unitPrice:row.price, quantity:row.unit === 'm' ? row.count : row.quantity, baseAmount:row.quantity }
      return { fixedFeeAmount:estimateLineAmount(line,{ serviceFeeRule:percent ? 'fee5' : 'fee1', serviceFeePercent:row.price }) }
    })
    input.costs.otherCost = cost
    input.costs.confirmed = cost !== null && cost !== undefined && cost !== ''
    return calculateProjectEstimate(input)
  } catch (error) { return {error:error.message} }
}
export function positionText(rows = []) {
  return (rows || []).map(p => [p.name || '服务人员', p.count != null ? p.count+'人' : '', p.price != null ? p.price+(p.unit==='percent'?'%':quoteUnits[p.unit]) : '', p.unit!=='m' && p.quantity!=null ? quoteQuantity[p.unit]+p.quantity : ''].filter(Boolean).join(' · ')).join('；')
}
export function quotedRow(row) {
  const positions = row.positions || []
  const field = key => positions.map(p => p[key] ?? '').join('；')
  return { ...row, opportunityTypes:(row.opportunityTypes || []).join('、'), jobName:field('name'), jobCount:field('count'), jobPrice:field('price'),
    jobUnit:positions.map(p => quoteUnits[p.unit]).join('；'), jobQuantity:field('quantity'),
    customerFiles:(row.customerFiles || []).map(f => f.name).join('、'), contractDrafts:(row.contractDrafts || []).map(f => f.name).join('、') }
}
export function importedRow(row) {
  const keys = ['jobName','jobCount','jobUnit','jobPrice','jobQuantity']
  if (keys.some(key => String(row[key] || '').trim())) {
    const parts = keys.map(key => String(row[key] ?? '').split(/[；;\n]/).map(v => v.trim()))
    row.positions = Array.from({length:Math.max(...parts.map(v => v.length))},(_,i) => {
      const [name,count,unit,price,quantity] = parts.map(items => items[i] || '')
      return { name,count,unit:Object.keys(quoteUnits).find(k => quoteUnits[k] === unit) || unit || 'm',price,quantity }
    })
  }
  return row
}
