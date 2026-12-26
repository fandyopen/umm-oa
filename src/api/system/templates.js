import request from '/src/utils/axios/request.js'
import { saveAs } from 'file-saver'

const staticTemplateUrl = path => '/templates/' + String(path).replace(/^\/+/, '')
const readJson = async path => {
  const response = await fetch(staticTemplateUrl(path), { cache: 'no-store' })
  if (!response.ok) throw new Error('模板目录加载失败，请重试')
  return response.json()
}

export const getHrTemplateCatalog = async () => ({ data: await readJson('hr/catalog.json') })
export const getEmployeeImportTemplateSchema = async () => (await readJson('hr/catalog.json')).templates.employee
export const previewMemberImport = (moduleId, rows) => request({ url: '/system/user/member-import/preview', method: 'post', params: { moduleId }, data: { rows }, silentError: true })
export const getBusinessTemplateSchema = async type => {
  const schema = (await readJson('business/catalog.json')).templates[type]
  if (!schema) throw new Error('模板不存在')
  return schema
}

export async function fetchFixedTemplate(path) {
  const normalized = ['employee-import', 'hr/employeeReport'].includes(path) ? 'hr/employee' : String(path).replace(/\/?$/, '')
  const response = await fetch(staticTemplateUrl(normalized + '.xlsx'), { cache: 'no-store' })
  if (!response.ok) throw new Error('模板下载失败，请重试')
  const blob = await response.blob()
  const signature = new Uint8Array(await blob.slice(0, 2).arrayBuffer())
  if (signature[0] !== 80 || signature[1] !== 75) throw new Error('模板文件无效，请联系管理员')
  return blob
}

export async function downloadFixedTemplate(path, filename) {
  saveAs(await fetchFixedTemplate(path), filename + '.xlsx')
}
