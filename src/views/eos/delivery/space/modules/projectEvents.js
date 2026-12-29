export const states = [
  { value: 'planned', label: '待开始' },
  { value: 'doing', label: '进行中' },
  { value: 'done', label: '已完成' }
]

export const eventIcons = {
  里程碑: 'flag',
  客户沟通: 'message',
  项目交接: 'swap',
  人员到岗: 'team',
  交付验收: 'check-square',
  结算回款: 'account-book',
  风险异常: 'warning',
  其他: 'calendar'
}

// Siblings follow event time. Never reorder a child outside its own branch.
export function eventTree(rows) {
  const sorted = [...rows].sort((a, b) => a.eventAt.localeCompare(b.eventAt) || a.id - b.id)
  // Some API responses serialize the parent key as a string. Preserve the original IDs for edits.
  const index = new Map(sorted.map(row => [String(row.id), { ...row, children: [] }]))
  const roots = []
  for (const node of index.values()) {
    const parent = index.get(String(node.parentId))
    if (parent) parent.children.push(node)
    else roots.push(node)
  }
  return roots
}

export function parentOptions(nodes, exclude) {
  return nodes.filter(node => node.id !== exclude).map(node => ({
    key: String(node.id), value: String(node.id), title: node.nodeName,
    children: parentOptions(node.children, exclude)
  }))
}

export function filterEvents(nodes, { keyword, status, type }) {
  const term = keyword.trim().toLowerCase()
  const visible = []
  for (const node of nodes) {
    const match = (!status || node.status === status) && (!type || node.eventType === type) &&
      (!term || [node.nodeName, node.remark, node.eventType].some(v => (v || '').toLowerCase().includes(term)))
    const children = filterEvents(node.children, { keyword: term, status, type })
    if (match || children.length) visible.push({ ...node, children, contextOnly: !match, childCount: node.children.length })
  }
  return visible
}
