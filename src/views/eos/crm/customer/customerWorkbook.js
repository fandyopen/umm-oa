export const customerSheetName = '数据'

export function customerArchiveMatrix(fields, rows) {
  return [
    fields.map(field => field.label),
    ...rows.map(row => fields.map(field => row[field.key + 'Label'] ?? row[field.key] ?? ''))
  ]
}

export function fillCustomerTemplate(XLSX, workbook, fields, rows) {
  const sheet = workbook.Sheets[customerSheetName]
  if (!sheet) throw new Error('客户导入模板缺少数据工作表')
  const expectedHeaders = fields.map(field => field.label)
  const currentHeaders = XLSX.utils.sheet_to_json(sheet, { header: 1, blankrows: false })[0] || []
  if (currentHeaders.length !== expectedHeaders.length || currentHeaders.some((header, index) => header !== expectedHeaders[index])) {
    throw new Error('客户导出模板与导入模板表头不一致，请刷新前端后重试')
  }
  const matrix = customerArchiveMatrix(fields, rows)
  const headerStyle = {
    fill: { patternType: 'solid', fgColor: { rgb: '164E63' } },
    font: { name: 'Arial', sz: 10, color: { rgb: 'FFFFFF' }, bold: true },
    alignment: { horizontal: 'center', vertical: 'center', wrapText: true }
  }
  for (let rowIndex = 1; rowIndex < matrix.length; rowIndex++) {
    for (let columnIndex = 0; columnIndex < expectedHeaders.length; columnIndex++) {
      const address = XLSX.utils.encode_cell({ r: rowIndex, c: columnIndex })
      const cell = sheet[address] || { t: 's', v: '' }
      const value = matrix[rowIndex][columnIndex]
      if (value === '' || value === null || value === undefined) {
        cell.v = ''
        cell.t = 's'
      } else if (typeof value === 'number') {
        cell.v = value
        cell.t = 'n'
      } else {
        cell.v = String(value)
        cell.t = 's'
      }
      sheet[address] = cell
    }
  }
  expectedHeaders.forEach((_, columnIndex) => {
    const address = XLSX.utils.encode_cell({ r: 0, c: columnIndex })
    sheet[address] = { ...sheet[address], s: headerStyle }
  })
  const lastRow = Math.max(1, rows.length + 1)
  sheet['!ref'] = XLSX.utils.encode_range({ s: { r: 0, c: 0 }, e: { r: lastRow - 1, c: expectedHeaders.length - 1 } })
  sheet['!autofilter'] = { ref: 'A1:' + XLSX.utils.encode_col(expectedHeaders.length - 1) + lastRow }
  return workbook
}
