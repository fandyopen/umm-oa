import assert from 'node:assert/strict'
import fs from 'node:fs'
import test from 'node:test'
import * as XLSX from 'xlsx'
import { buildSettlementWorkbook } from '../../src/views/eos/crm/finance/settlementWorkbook.js'
import { readSettlementRows, settlementSchema } from '../../src/views/eos/crm/finance/settlementTemplates.js'

test('a contract-specific workbook excludes disabled services and roundtrips real payroll identifiers as text', () => {
  const config = { payrollService: false, socialInsuranceService: true, housingFundService: false, commercialInsuranceService: false }
  const book = buildSettlementWorkbook('payroll_service_fee_percentage', config)
  const sheet = book.Sheets['数据']
  const headers = XLSX.utils.sheet_to_json(sheet, { header: 1 })[0]
  assert.equal(headers.includes('代发工资'), false)
  assert.equal(headers.includes('代缴社保'), true)
  assert.deepEqual(XLSX.utils.sheet_to_json(sheet), [])
  const values = { '姓名／费用项目': '员工甲', '身份证号': '03601031963010338XX', '银行账号': '06214830379228447', '手机号': '13600000000', '服务费计算基数': 1000, '代缴社保': 800 }
  XLSX.utils.sheet_add_aoa(sheet, [headers.map(header => values[header] ?? '')], { origin: 'A2' })
  const saved = XLSX.read(XLSX.write(book, { bookType: 'xlsx', type: 'buffer' }), { type: 'buffer' })
  const rows = XLSX.utils.sheet_to_json(saved.Sheets['数据'], { defval: '' })
  const [line] = readSettlementRows(rows, 'payroll_service_fee_percentage', config)
  assert.equal(line.bankAccount, '06214830379228447')
  assert.equal(line.socialInsuranceAmount, 800)
  assert.equal(line.payrollAmount, 0)
})

test('generic finance downloads and their catalog match the current service breakdown', () => {
  const root = new URL('../../public/templates/finance/', import.meta.url)
  const catalog = JSON.parse(fs.readFileSync(new URL('catalog.json', root), 'utf8'))
  for (const template of Object.keys(catalog.templates)) {
    const expected = settlementSchema(template).fields.map(([, label]) => label)
    const book = XLSX.read(fs.readFileSync(new URL(template + '.xlsx', root)), { type: 'buffer' })
    assert.deepEqual(XLSX.utils.sheet_to_json(book.Sheets['数据'], { header: 1 })[0], expected)
    assert.deepEqual(catalog.templates[template].fields.map(field => field.label), expected)
    assert.deepEqual(XLSX.utils.sheet_to_json(book.Sheets['数据']), [])
  }
})
