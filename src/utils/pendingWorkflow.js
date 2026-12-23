// Shared presentation for Web, H5 and WeChat. Keep template expressions compatible with Vue 2.
export function pendingWorkflowLines(record) {
  const flows = record && Array.isArray(record.pendingWorkflows) ? record.pendingWorkflows : []
  return flows.map((flow, index) => {
    if (flow.issue) return { key: flow.instanceId || 'issue-' + index, label: '审批信息异常：', text: flow.issue, issue: true }
    const people = (flow.people || []).map(person => (person.department || '公司直属') + '/' + (person.name || '未指定人员') + (person.unavailable ? '（账号异常）' : ''))
    return { key: flow.taskId || flow.instanceId || String(index), label: flow.nodeType === 'handling' ? '待办理人：' : '待审批人：', text: people.length ? people.join('、') : '未找到当前处理人，请联系管理员', node: flows.length > 1 ? flow.taskName : '', issue: !people.length || (flow.people || []).some(person => person.unavailable) }
  })
}
