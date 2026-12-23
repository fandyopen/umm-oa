export const isHandoverHandling = task => task?.nodeType === 'handling' && task.businessPage !== 'business_form' && (task.form?.standaloneHandover === true || task.data?.standaloneHandover === true)

export function handoverHandlingLocation(task) {
  if (task.businessPage && task.businessPage !== 'project_handover') throw new Error('此办理页面尚未接入，请联系管理员检查节点配置')
  const id = Number(task.form?.handoverId || task.data?.handoverId)
  if (!Number.isSafeInteger(id) || id <= 0) throw new Error('交接单编号无效，请刷新待办')
  return { path: '/delivery/handovers', query: { handleId: String(id) } }
}
