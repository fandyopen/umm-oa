import fs from 'node:fs/promises'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import * as XLSX from 'xlsx'
import { settlementTemplateSchemas, settlementSchema } from '../../src/views/eos/crm/finance/settlementTemplates.js'
import { buildSettlementWorkbook } from '../../src/views/eos/crm/finance/settlementWorkbook.js'

const root = fileURLToPath(new URL('../../public/templates/finance/', import.meta.url))
const catalog = { templates: {} }
for (const template of Object.keys(settlementTemplateSchemas)) {
  const schema = settlementSchema(template)
  catalog.templates[template] = {
    name: schema.name + '明细模板',
    note: schema.hint + ' 通用模板包含全部服务字段，导入时仅允许填写合同已勾选的服务。',
    fields: schema.fields.map(([key, label]) => ({ key, label }))
  }
  await fs.writeFile(path.join(root, template + '.xlsx'), XLSX.write(buildSettlementWorkbook(template), { bookType: 'xlsx', type: 'buffer' }))
  console.log('Created finance/' + template + '.xlsx')
}
await fs.writeFile(path.join(root, 'catalog.json'), JSON.stringify(catalog, null, 2) + '\n')
