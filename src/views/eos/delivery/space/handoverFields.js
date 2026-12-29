export { parseInvoiceInfo } from '../../../../utils/invoiceInfo.js'
// Shared labels keep the handover editor and version view aligned.
export const handoverTextFields = [
  ['socialInsurance', '社保情况', '例如：入职购买五险；成都、青岛分别按当地政策办理', 4],
  ['settlementNote', '回款周期／结算规则', '填写管理费、计费基数、残保金、含税口径、不足月折算及对账安排；此处记录合同约定，不自动计算账单', 6],
  ['invoiceNote', '开票补充要求', '填写客户特殊开票要求、开票时间和资料说明', 3],
  ['requirements', '项目需求摘要', '填写初始规模、后续增员计划、服务内容和双方责任边界', 5],
  ['agreements', '项目关键约定', '可分段记录居间费、主体关系、风险分工和特殊办理流程', 8],
  ['risks', '合同风险要点', '填写合同中的重点责任条款、风险及处理约定；没有约定可填写“无”', 6]
]
export const handoverInvoiceFields = [
  ['invoiceTitle', '开票公司名称', 200],
  ['invoiceTaxNumber', '税号', 128],
  ['invoiceAddress', '开票地址', 500],
  ['invoicePhone', '开票电话', 64],
  ['invoiceBankName', '开户银行', 200],
  ['invoiceBankAccount', '银行账号', 128],
  ['invoiceBankBranch', '开户网点', 200],
  ['invoiceBankRoutingNumber', '开户行行号', 64]
]
export function handoverSchedule(data, key) {
  if (!data[key + 'Day']) return '未约定'
  return `${data[key + 'MonthOffset'] ? '次月' : '每月'} ${data[key + 'Day']} 日${data[key + 'Timing'] === 'by' ? '前' : ''}`
}

export function contractCooperationType(contract = {}) {
  const defaults = contract.defaults || {}
  const value = defaults.serviceType ?? contract.serviceType
  const label = defaults.serviceTypeLabel || (value === contract.serviceType && contract.serviceTypeLabel)
  return { value: value || undefined, label: label || value || '' }
}

export function handoverDraft(value = {}, contract) {
  const draft = JSON.parse(JSON.stringify(value))
  if (!draft.serviceType && contract) {
    const type = contractCooperationType(contract)
    draft.serviceType = type.value
    draft.serviceTypeLabel = type.label
  }
  return {
    positions: [],
    collectionMonthOffset: 0,
    payrollMonthOffset: 0,
    collectionTiming: 'on',
    payrollTiming: 'on',
    invoiceType: draft.serviceConfig?.invoiceType,
    taxMethod: draft.serviceConfig?.taxMethod,
    ...draft
  }
}
