const invoiceLabels = {
  invoiceTitle: ['开票公司名称', '发票抬头', '开票抬头', '单位名称', '公司名称', '企业名称', '购方名称', '名称'],
  invoiceTaxNumber: ['纳税人识别号', '统一社会信用代码', '纳税识别号', '税务登记号', '税号'],
  invoiceBankAccount: ['开户银行账号', '开户行账号', '银行账号', '银行帐号', '开户账号', '开户帐号', '账号', '帐号'],
  invoiceBankName: ['开户银行', '开户行名称', '开户行', '银行名称', '银行'],
  invoiceBankBranch: ['开户网点', '开户支行', '银行支行', '支行'],
  invoiceBankRoutingNumber: ['开户行行号', '银行联行号', '开户行号', '联行号', '行号'],
  invoiceAddress: ['注册地址', '开票地址', '公司地址', '单位地址', '地址'],
  invoicePhone: ['开票电话', '联系电话', '注册电话', '电话'],
  invoiceCategory: ['发票类目', '开票类目', '开票项目', '发票项目'],
  invoiceType: ['开票类型', '发票类型', '发票种类'],
  taxMethod: ['计税方式', '计税方法']
}
const labelFields = Object.fromEntries(Object.entries(invoiceLabels).flatMap(([field, labels]) => labels.map(label => [label, field])))
const clean = value => value.replace(/^[\s，,；;|]+|[\s，,；;|]+$/g, '')

/** Parse pasted business text locally. Account/tax identifiers always remain strings. */
export function parseInvoiceInfo(input) {
  const text = String(input || '')
    .replace(/[\u200B-\u200D\uFEFF]/g, '')
    .replace(/\r\n?/g, '\n')
  const labels = Object.keys(labelFields).sort((a, b) => b.length - a.length)
  const tokens = [...text.matchAll(new RegExp('(' + labels.join('|') + ')\\s*[：:=]\\s*', 'g'))]
  const fields = {},
    warnings = [],
    parts = {}
  for (let i = 0; i < tokens.length; i++) {
    const token = tokens[i],
      field = labelFields[token[1]]
    const value = clean(text.slice(token.index + token[0].length, tokens[i + 1]?.index ?? text.length))
    if (!value) continue
    if (!parts[field]) parts[field] = []
    parts[field].push(value)
  }
  const prefix = clean(text.slice(0, tokens[0]?.index ?? text.length))
  const typeText = [...(parts.invoiceType || []), ...(parts.taxMethod || []), prefix].join('\n')
  const ordinary = /普票|普通发票/.test(typeText),
    special = /专票|专用发票/.test(typeText)
  if (ordinary && special) warnings.push('同时出现普票和专票，请手动核对发票类型')
  else if (ordinary || special) fields.invoiceType = ordinary ? 'ordinary' : 'special'
  const difference = /差额/.test(typeText),
    general = /一般计税|全额/.test(typeText),
    exempt = /免税/.test(typeText)
  if (Number(difference) + Number(general) + Number(exempt) > 1) warnings.push('计税方式存在多种描述，请手动核对')
  else if (difference || general || exempt) fields.taxMethod = difference ? 'difference' : general ? 'general' : 'exempt'
  for (const [field, values] of Object.entries(parts)) {
    if (field === 'invoiceType' || field === 'taxMethod') continue
    const unique = [...new Set(values)]
    if (unique.length > 1) {
      warnings.push('“' + invoiceLabels[field][0] + '”有多个不同值，未自动填入')
      continue
    }
    let value = unique[0]
    if (['invoiceTaxNumber', 'invoiceBankAccount', 'invoiceBankRoutingNumber'].includes(field)) {
      value = value.replace(/\s+/g, '')
      if (field === 'invoiceTaxNumber') value = value.toUpperCase()
      const pattern = field === 'invoiceTaxNumber' ? /^(?:[0-9A-Z]{15}|[0-9A-Z]{18}|[0-9A-Z]{20})$/ : field === 'invoiceBankRoutingNumber' ? /^\d{12}$/ : /^\d{8,32}$/
      if (!pattern.test(value)) {
        warnings.push('“' + invoiceLabels[field][0] + '”格式不明确，未自动填入')
        continue
      }
    }
    fields[field] = value
  }
  if (!fields.invoiceTitle && !parts.invoiceTitle) {
    for (const segment of [prefix, ...(parts.invoiceType || [])]) {
      const withoutType = segment.replace(/(?:(?:(?:增值税|全额|差额|电子|数电|全电|纸质)\s*)*(?:普通发票|专用发票|专票|普票)|差额计税|一般计税)/g, ' ')
      const names = [...withoutType.matchAll(/[\u3400-\u9FFF\uF900-\uFAFFA-Za-z0-9（）()·&]+(?:有限责任公司|股份有限公司|有限公司|合作社|事务所|个体工商户)/g)].map(m => m[0])
      const unique = [...new Set(names)]
      if (unique.length === 1) {
        fields.invoiceTitle = unique[0]
        break
      }
      if (unique.length > 1) {
        warnings.push('发现多个公司名称，请手动核对开票公司')
        break
      }
    }
  }
  return { fields, warnings }
}
