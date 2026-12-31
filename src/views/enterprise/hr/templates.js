import * as XLSX from 'xlsx'
import * as XLSXStyle from 'xlsx-js-style'
import { saveAs } from 'file-saver'
import { loadEmploymentTypes } from './employmentTypes.js'

import Vue from 'vue'
import { getHrTemplateCatalog, downloadFixedTemplate, fetchFixedTemplate } from '/src/api/system/templates.js'

export const templateState = Vue.observable({ templates: {}, groups: [], aliases: {}, ready: false, loading: false, error: '' })
let catalogRequest
export function loadTemplateCatalog() {
  if (templateState.ready) return Promise.resolve(templateState)
  if (catalogRequest) return catalogRequest
  templateState.loading = true
  templateState.error = ''
  catalogRequest = getHrTemplateCatalog()
    .then(response => {
      const catalog = response.data
      if (!catalog?.templates || !Array.isArray(catalog.groups)) throw new Error('模板目录格式无效')
      templateState.templates = Object.fromEntries(
        Object.entries(catalog.templates).map(([type, schema]) => [
          type,
          schema.schemaRef
            ? { ...schema, fields: catalog.templates[schema.schemaRef]?.fields || [] }
            : schema
        ])
      )
      templateState.groups = catalog.groups
      templateState.aliases = catalog.aliases || {}
      templateState.ready = true
      return templateState
    })
    .catch(error => {
      templateState.error = error.message || '模板目录加载失败，请重试'
      throw error
    })
    .finally(() => {
      templateState.loading = false
      catalogRequest = null
    })
  return catalogRequest
}
export function getTemplateSchema(type) {
  return templateState.templates[type] || { name: '模板加载中', note: '', fields: [] }
}
export function suggestColumn(headers, f) {
  return headers.find(h => h === f.key || h === f.label || (templateState.aliases[f.key] || []).includes(h)) || ''
}
export function normalizeEmploymentStatus(value) {
  const text = String(value ?? '').trim()
  if (!text) return ''
  const status = ({ 在职: 'active', 待离职: 'leaving', 已离职: 'departed' })[text] || text
  if (!['active', 'leaving', 'departed'].includes(status)) throw new Error('任职状态仅支持在职、待离职、已离职')
  return status
}
export function normalizeEmployeeSex(value) {
  const text = String(value ?? '').trim()
  if (!text) return ''
  const sex = ({ 男: '0', 女: '1', 未知: '2' })[text] || text
  if (!['0', '1', '2'].includes(sex)) throw new Error('性别仅支持男、女或未知')
  return sex
}
export function importableRows(schema, rows) {
  const keys = new Set(schema.fields.filter(field => field.importable !== false).map(field => field.key))
  return rows.map(row => Object.fromEntries(Object.entries(row).filter(([key]) => keys.has(key))))
}
export function convertCell(value, f) {
  if (f.salarySensitive && String(value ?? '').trim() === '***') return ''
  if (value === undefined || value === null || value === '') return ''
  if (f.type === 'number') {
    const number = Number(String(value).replace(/,/g, '').trim())
    if (!Number.isFinite(number)) throw new Error(f.label + '必须是数字')
    return number
  }
  if (f.type === 'date') {
    if (typeof value === 'number') {
      const date = XLSX.SSF.parse_date_code(value)
      if (!date) throw new Error(f.label + '无效')
      return date.y + '-' + String(date.m).padStart(2, '0') + '-' + String(date.d).padStart(2, '0')
    }
    const match = String(value).match(/([0-9]{4})[-/.年]([0-9]{1,2})[-/.月]([0-9]{1,2})/)
    if (!match) throw new Error(f.label + '应为YYYY-MM-DD')
    return match[1] + '-' + match[2].padStart(2, '0') + '-' + match[3].padStart(2, '0')
  }
  const text = String(value).trim()
  if(f.key === 'deptName' && ['公司直属','公司直属成员','公司直属人员','公司直属员工','无部门'].includes(text))return '公司直属'
  if (f.key === 'email' && text && (text.length > 128 || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(text))) throw new Error('邮箱格式错误或超过128个字符')
  return text
}
export function buildWorkbook(entries, employmentTypes = []) {
  const book = XLSX.utils.book_new()
  const instructions = [
    ['模板 / 报表', '说明', '字段', '要求'],
    ['通用说明', '空模板不含示例人员；前500行的编号、银行卡、日期等字段已设为文本。超过500行请复制已有空白行格式。员工编号用于匹配，不能仅凭姓名。缺失数据不能默认当零；工资调整回传必须使用实际批次导出文件。']
  ]
  entries.forEach(({ type, records = [], sheetName }) => {
    const schema = templateState.templates[type]
    if (!schema) throw new Error('未知报表类型：' + type)
    const sheet = XLSX.utils.aoa_to_sheet([schema.fields.map(f => f.label), ...records.map(row => schema.fields.map(f => (row[f.key] === null || row[f.key] === undefined ? '' : row[f.key])))])
    if (!records.length) {
      for (let r = 1; r <= 500; r++) {
        schema.fields.forEach((f, c) => {
          if (f.type === 'text' || f.type === 'date') sheet[XLSX.utils.encode_cell({ r, c })] = { t: 's', v: '', z: '@' }
        })
      }
      sheet['!ref'] = XLSX.utils.encode_range({ s: { r: 0, c: 0 }, e: { r: 500, c: schema.fields.length - 1 } })
    }
    sheet['!cols'] = schema.fields.map(f => ({ wch: Math.min(34, Math.max(14, f.label.length * 2)) }))
    sheet['!autofilter'] = { ref: XLSX.utils.encode_range({ s: { r: 0, c: 0 }, e: { r: records.length, c: schema.fields.length - 1 } }) }
    records.forEach((row, r) =>
      schema.fields.forEach((f, c) => {
        const cell = sheet[XLSX.utils.encode_cell({ r: r + 1, c })]
        if (!cell) return
        if (f.type === 'text' || f.type === 'date') {
          cell.t = 's'
          cell.v = String(cell.v)
          cell.z = '@'
        } else cell.z = f.type === 'money' ? '#,##0.00;[Red](#,##0.00)' : '#,##0.######'
      })
    )
    if (schema.totals && records.length) {
      const totalRow = records.length + 1
      XLSX.utils.sheet_add_aoa(sheet, [['合计']], { origin: { r: totalRow, c: 0 } })
      schema.fields.forEach((f, c) => {
        if (schema.totals.includes(f.key)) {
          const col = XLSX.utils.encode_col(c)
          const sum = records.reduce((total, row) => total + Number(row[f.key] || 0), 0)
          sheet[XLSX.utils.encode_cell({ r: totalRow, c })] = { t: 'n', f: 'SUM(' + col + '2:' + col + (records.length + 1) + ')', v: sum, z: f.type === 'money' ? '#,##0.00;[Red](#,##0.00)' : '0' }
        }
      })
    }
    XLSX.utils.book_append_sheet(book, sheet, (sheetName || (entries.length === 1 ? '数据' : schema.name)).slice(0, 31))
    instructions.push([schema.name, schema.note])
    schema.fields.forEach(f => {
      const requirement =
        f.key === 'employmentType' && employmentTypes.length
          ? '用工关系；' + employmentTypes.map(option => option.label + '（' + option.value + '）').join('、')
          : { number: '数字', money: '金额（元），两位小数', date: 'YYYY-MM-DD', text: '文本，编号请保持文本格式' }[f.type]
      instructions.push(['', '', f.label, (f.required ? '必填' : '选填') + '；' + requirement])
    })
  })
  const guide = XLSX.utils.aoa_to_sheet(instructions)
  guide['!cols'] = [{ wch: 28 }, { wch: 100 }, { wch: 28 }, { wch: 45 }]
  XLSX.utils.book_append_sheet(book, guide, '填写说明')
  return book
}
export async function exportWorkbook(entries, filename) {
  await loadTemplateCatalog()
  const employmentTypes = entries.some(entry => getTemplateSchema(entry.type).fields.some(f => f.key === 'employmentType')) ? await loadEmploymentTypes() : []
  const book = buildWorkbook(entries, employmentTypes)
  saveAs(new Blob([XLSX.write(book, { bookType: 'xlsx', type: 'array', compression: true })], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' }), filename + '.xlsx')
}
export async function exportTemplate(type, records = [], filename) {
  await loadTemplateCatalog()
  const schema = templateState.templates[type]
  if (!schema) throw new Error('未知报表类型：' + type)
  if (!records.length) return downloadFixedTemplate('hr/' + encodeURIComponent(type), filename || schema.name)
  if (['employee', 'employeeReport'].includes(type)) {
    const blob = await fetchFixedTemplate('hr/employee')
    const book = XLSXStyle.read(await blob.arrayBuffer(), { type: 'array', cellStyles: true, cellNF: true })
    fillEmployeeTemplate(XLSXStyle, book, schema.fields, records)
    saveAs(new Blob([XLSXStyle.write(book, { type: 'array', bookType: 'xlsx', compression: true })], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' }), (filename || schema.name) + '.xlsx')
    return
  }
  return exportWorkbook([{ type, records }], filename || schema.name)
}
export function exportProjectEmployeeReport(records, filename = '项目员工信息') {
  const fields = [
    ['employeeNo', '员工编号'], ['employeeName', '姓名'], ['deptName', '部门'],
    ['positionName', '职位'], ['phonenumber', '手机'], ['workLocation', '工作地'],
    ['entryDate', '入职日期'], ['employmentStatus', '任职状态'],
    ['effectiveDate', '薪资生效日期'], ['payType', '计薪方式'],
    ['baseAmount', '工资标准'], ['allowance', '月固定补贴'], ['salaryDescription', '薪资说明']
  ]
  const sheet = XLSX.utils.aoa_to_sheet([
    fields.map(([, label]) => label),
    ...records.map(row => fields.map(([key]) => row[key] ?? ''))
  ])
  sheet['!cols'] = fields.map(([, label]) => ({ wch: Math.max(14, label.length * 2) }))
  if (records.length) sheet['!autofilter'] = { ref: XLSX.utils.encode_range({ s: { r: 0, c: 0 }, e: { r: records.length, c: fields.length - 1 } }) }
  const book = XLSX.utils.book_new()
  XLSX.utils.book_append_sheet(book, sheet, '项目员工')
  saveAs(new Blob([XLSX.write(book, { bookType: 'xlsx', type: 'array', compression: true })], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' }), filename + '.xlsx')
}
export function fillEmployeeTemplate(excel, book, fields, records) {
  const sheet = book.Sheets['数据']
  const headers = excel.utils.sheet_to_json(sheet, { header: 1, blankrows: false })[0] || []
  if (JSON.stringify(headers) !== JSON.stringify(fields.map(f => f.label))) throw new Error('员工模板版本已更新，请刷新后重新导出')
  records.forEach((row, r) => fields.forEach((field, c) => {
    const address = excel.utils.encode_cell({ r: r + 1, c })
    const value = row[field.key] ?? ''
    const text = ['text', 'date'].includes(field.type) || value === '***'
    sheet[address] = { ...(sheet[address] || {}), t: text ? 's' : typeof value === 'number' ? 'n' : 's', v: text ? String(value) : value, z: text ? '@' : '0.00' }
    delete sheet[address].f
  }))
  sheet['!ref'] = excel.utils.encode_range({ s: { r: 0, c: 0 }, e: { r: Math.max(1, records.length), c: fields.length - 1 } })
  sheet['!autofilter'] = { ref: sheet['!ref'] }
  return book
}
export function downloadTemplatePack() {
  return downloadFixedTemplate('hr/all', '人事考勤与薪资模板大全')
}
