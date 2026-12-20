import * as XLSX from 'xlsx'
import FileSaver from 'file-saver'
import { settlementSchema } from './settlementTemplates.js'

export function buildSettlementWorkbook(template, config = {}) {
  const schema = settlementSchema(template, config)
  const book = XLSX.utils.book_new()
  const sheet = XLSX.utils.aoa_to_sheet([schema.fields.map(([, label]) => label)])
  const textFields = new Set(['name', 'idNo', 'bankAccount', 'bankName', 'phone', 'unit'])
  schema.fields.forEach(([key], column) => {
    for (let row = 1; row <= 500; row++) sheet[XLSX.utils.encode_cell({ r: row, c: column })] = { t: 'z', z: textFields.has(key) ? '@' : '0.00' }
  })
  sheet['!ref'] = XLSX.utils.encode_range({ s: { r: 0, c: 0 }, e: { r: 500, c: schema.fields.length - 1 } })
  sheet['!cols'] = schema.fields.map(([, label]) => ({ wch: Math.max(16, label.length * 2 + 2) }))
  XLSX.utils.book_append_sheet(book, sheet, '数据')
  XLSX.utils.book_append_sheet(book, XLSX.utils.aoa_to_sheet([
    ['填写说明'], [schema.hint], ['仅填写合同生效版本包含的服务内容，未包含的工资、社保、公积金和商保金额不能导入。'],
    ['提成基数自动按服务费／差价生成，代付资金不参与提成。预计毛利可为负，请核对实际成本和税费。'],
    ['身份证号、银行卡和手机号使用文本格式。空模板不含示例人员，填完后删除没有姓名或项目名称的空白行。']
  ]), '填写说明')
  return book
}

export function downloadSettlementTemplate(template, config = {}) {
  const schema = settlementSchema(template, config)
  FileSaver.saveAs(new Blob([XLSX.write(buildSettlementWorkbook(template, config), { bookType: 'xlsx', type: 'array' })]), schema.name + '明细模板.xlsx')
}
