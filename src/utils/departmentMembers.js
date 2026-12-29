// Keep user IDs in their API type. Only department nodes use synthetic, non-selectable keys.
export function departmentMemberTree(members = [], { rootId, disabledId } = {}) {
  const roots = []
  const branches = new Map()
  const seen = new Set()
  const names = new Map()
  for (const member of members || []) {
    const name = member.name || member.userName || member.nickName
    const id = member.id ?? member.userId
    if (name && id != null) {
      if (!names.has(name)) names.set(name, new Set())
      names.get(name).add(String(id))
    }
  }
  for (const member of members || []) {
    const id = member?.id ?? member?.userId
    if (id == null || seen.has(String(id))) continue
    const name = member.name || member.userName || member.nickName || String(id)
    const dept = member.deptName || member.department
    let path = member.deptPath?.length ? member.deptPath : [
      { id: member.deptId ?? dept ?? 'direct', name: dept || '公司直属成员' }
    ]
    if (rootId != null && rootId !== '') {
      const start = path.findIndex(item => String(item.id) === String(rootId))
      if (start < 0) continue
      path = path.slice(start)
    }
    seen.add(String(id))
    let siblings = roots
    for (const part of path) {
      const key = 'dept:' + part.id
      if (!branches.has(key)) {
        const branch = {
          key, value: key, title: part.name, selectable: false, order: Number(part.order || 0),
          search: part.name, children: []
        }
        branches.set(key, branch)
        siblings.push(branch)
      }
      siblings = branches.get(key).children
    }
    const sameName = names.get(name)?.size > 1
    const identifier = member.employeeNo || (sameName && (member.phone ? '尾号' + String(member.phone).slice(-4) : '#' + id))
    const suffix = member.disabled ? '（已不在可选范围）' : identifier ? ' · ' + identifier : ''
    siblings.push({
      key: 'user:' + id, value: id, title: name + suffix, isLeaf: true,
      disabled: !!member.disabled || String(disabledId) === String(id),
      search: [...path.map(d => d.name), name, member.phone, member.employeeNo].filter(Boolean).join(' ')
    })
  }
  function sort(list) {
    list.sort((a, b) => Number(!!a.isLeaf) - Number(!!b.isLeaf) || (a.order || 0) - (b.order || 0))
    list.forEach(item => { if (item.children) sort(item.children) })
  }
  sort(roots)
  return roots
}
