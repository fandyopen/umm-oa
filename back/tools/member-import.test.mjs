import assert from 'node:assert/strict'
import fs from 'node:fs'
import test from 'node:test'
import * as XLSX from 'xlsx'
import compiler from 'vue-template-compiler'
import { parseMemberImport } from '../../src/utils/memberImport.mjs'

const schema = JSON.parse(fs.readFileSync(new URL('../../public/templates/hr/catalog.json', import.meta.url), 'utf8')).templates.employee
const file = (headers, rows, formula = false) => {
  const book = XLSX.utils.book_new()
  const sheet = XLSX.utils.aoa_to_sheet([headers, ...rows])
  if (formula) sheet.D2 = { t: 's', f: '"部门"', v: '部门' }
  XLSX.utils.book_append_sheet(book, sheet, '数据')
  return XLSX.write(book, { type: 'buffer', bookType: 'xlsx' })
}

test('new and legacy department headers parse IDs and names without losing physical rows or phone zeros', () => {
  for (const label of ['部门ID/部门', '部门ID', '部门', '部门名称']) {
    const bytes = file(['姓名', '手机号码', '邮箱', label], [[], ['甲', '00123456789', '', ' 综合部 '], ['乙', '13900001234', '', 324]])
    const rows = parseMemberImport(bytes, schema)
    assert.equal(rows.length, 2)
    assert.equal(rows[0].rowNumber, 3)
    assert.equal(rows[0].deptName, '综合部')
    assert.equal(rows[0].phonenumber, '00123456789')
    assert.equal(rows[1].deptName, '324')
  }
})
test('rejects invalid sheet structure and oversized batches while reporting row data errors', () => {
  assert.throws(() => parseMemberImport(file(['姓名', '手机号'], [['甲', '13900000001']]), schema), /缺少表头：部门/)
  assert.throws(() => parseMemberImport(file(['姓名', '手机号', '部门ID', '部门'], [['甲', '13900000001', 324, '综合部']]), schema), /只保留一列/)
  const headers = ['姓名', '手机号', '邮箱', '部门']
  assert.throws(() => parseMemberImport(file(headers, []), schema), /1至200/)
  const formula = parseMemberImport(file(headers, [['甲', '13900000001', '', '部门']], true), schema)
  assert.match(formula[0].importError, /第2行.*不能使用公式/)
  const imprecise = parseMemberImport(file(headers, [['甲', '13900000001', '', 9007199254740992]]), schema)
  assert.match(imprecise[0].importError, /第2行.*文本格式/)
  assert.throws(() => parseMemberImport(file(headers, Array.from({ length: 201 }, () => ['甲', '13900000001', '', 324])), schema), /1至200/)
})
test('member invitation and employee import share one employee information template', () => {
  const book = XLSX.read(fs.readFileSync(new URL('../../public/templates/hr/employee.xlsx', import.meta.url)), { type: 'buffer', cellNF: true, sheetStubs: true })
  assert.equal(book.Sheets['数据'].C1.v, '部门')
  assert.equal(book.Sheets['数据'].E1.v, '手机')
  assert.equal(book.Sheets['数据'].D501.z, '@')
  assert.equal(schema.fields.find(field => field.key === 'deptName').required, true)
  const guide = JSON.stringify(XLSX.utils.sheet_to_json(book.Sheets['填写说明'], { header: 1 }))
  assert.match(guide, /通讯录批量邀请共用22列/)
})
test('member import preview and approval views compile', () => {
  for (const path of ['src/views/enterprise/components/memberElement/index.vue', 'src/views/workflow/todoDetail.vue']) {
    const source = fs.readFileSync(new URL('../../' + path, import.meta.url), 'utf8')
    assert.deepEqual(compiler.compile(compiler.parseComponent(source).template.content).errors, [], path)
    if (path.includes('memberElement')) {
      assert.match(source, /dataIndex: field\.key/)
      assert.match(source, /importTableWidth/)
      assert.match(source, /import-error-cell/)
    }
  }
})

test('employee invitation preserves Excel dates, decimal salary, ID text and masked fields', () => {
  const fields = schema.fields
  const record = { employeeName: '日期测试', deptName: '测试部门', phonenumber: '13900000099', positionName: '项目经理', idCard: '001234567890123456', entryDate: 46331, baseAmount: 6200.25, allowance: 0, bankAccount: '***', contractStart: '***', salaryDescription: '***' }
  const bytes = file(fields.map(f => f.label), [fields.map(f => record[f.key] ?? '')])
  const [row] = parseMemberImport(bytes, schema)
  const date = (XLSX.SSF || XLSX.default?.SSF).parse_date_code(46331)
  assert.equal(row.entryDate, `${date.y}-${String(date.m).padStart(2, '0')}-${String(date.d).padStart(2, '0')}`)
  assert.equal(row.idCard, '001234567890123456')
  assert.equal(row.baseAmount, '6200.25')
  assert.equal(row.allowance, '0')
  assert.equal(row.importError, undefined)
  for (const key of ['bankAccount', 'contractStart', 'salaryDescription']) assert.equal(row[key], undefined)
})
