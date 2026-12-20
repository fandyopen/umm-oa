import assert from 'node:assert/strict'
import test from 'node:test'
import { parseInvoiceInfo } from '../../src/utils/invoiceInfo.js'

const example = '开票类型：差额普票  成都市聚优荟选食品有限公司 纳税人识别号：91510124MAK3RG2W18 银行账号：4402 0031 0910 0179 995 开户银行：中国工商银行 开户网点：工行成都郫都安靖支行 开户行行号：102651000315'

test('the supplied one-line invoice text fills company, ordinary invoice, differential tax and distinct bank fields', () => {
  const { fields, warnings } = parseInvoiceInfo(example)
  assert.deepEqual(fields, {
    invoiceType: 'ordinary', taxMethod: 'difference', invoiceTitle: '成都市聚优荟选食品有限公司',
    invoiceTaxNumber: '91510124MAK3RG2W18', invoiceBankAccount: '4402003109100179995',
    invoiceBankName: '中国工商银行', invoiceBankBranch: '工行成都郫都安靖支行', invoiceBankRoutingNumber: '102651000315'
  })
  assert.deepEqual(warnings, [])
  assert.equal(fields.invoiceCategory, undefined)
})

test('multiline invoice aliases preserve text identifiers and map tax and invoice type independently', () => {
  const result = parseInvoiceInfo('发票抬头: 测试（广州）有限公司\r\n统一社会信用代码: 09130120671170131d\r\n开户银行账号: 0035 2600 0400 1132 5\r\n开户行: 测试银行\r\n开户地址：广东省广州市\r\n开票地址: 注册地址1号\r\n联系电话: 021-65756675\r\n发票种类: 全额专票\r\n发票类目: 商务辅助服务')
  assert.equal(result.fields.invoiceTitle, '测试（广州）有限公司')
  assert.equal(result.fields.invoiceTaxNumber, '09130120671170131D')
  assert.equal(result.fields.invoiceBankAccount, '00352600040011325')
  assert.equal(result.fields.invoicePhone, '021-65756675')
  assert.equal(result.fields.invoiceType, 'special')
  assert.equal(result.fields.taxMethod, 'general')
  assert.equal(result.fields.invoiceCategory, '商务辅助服务')
})

test('partial invoice text does not invent tax method or clear unknown fields; conflicts require review', () => {
  assert.deepEqual(parseInvoiceInfo('开票类型：增值税专用发票').fields, { invoiceType: 'special' })
  assert.deepEqual(parseInvoiceInfo('不是开票信息').fields, {})
  const conflict = parseInvoiceInfo('发票类型：普票或专票 计税方式：全额或差额 账号：000012345678 账号：000087654321 税号：123 开户行行号：12')
  assert.equal(conflict.fields.invoiceType, undefined)
  assert.equal(conflict.fields.taxMethod, undefined)
  assert.equal(conflict.fields.invoiceBankAccount, undefined)
  assert.equal(conflict.fields.invoiceTaxNumber, undefined)
  assert.equal(conflict.fields.invoiceBankRoutingNumber, undefined)
  assert.equal(conflict.warnings.length, 5)
})

test('company names can be unlabelled after the invoice type without treating it as an invoice category', () => {
  assert.equal(parseInvoiceInfo('开票类型：差额增值税普通发票成都市示例有限公司 税号：91510124MAK3RG2W18').fields.invoiceTitle, '成都市示例有限公司')
  assert.equal(parseInvoiceInfo('测试客户有限公司\n税号：91510124MAK3RG2W18').fields.invoiceTitle, '测试客户有限公司')
})
