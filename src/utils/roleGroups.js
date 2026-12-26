export function roleGroupOptions(groups) {
  const byId = new Map(groups.filter(g => !g.ungrouped).map(g => [Number(g.groupId), g]))
  return groups.map(group => {
    const names = [group.groupName]
    const seen = new Set([Number(group.groupId)])
    let parent = byId.get(Number(group.parentId))
    while (parent && !seen.has(Number(parent.groupId))) {
      names.unshift(parent.groupName)
      seen.add(Number(parent.groupId))
      parent = byId.get(Number(parent.parentId))
    }
    return { ...group, pathName: names.join(' / ') }
  })
}

export function roleGroupNodes(groups) {
  const byId = new Map(groups.map(g => [Number(g.groupId), g]))
  const visited = new Set()
  const build = group => {
    const id = Number(group.groupId)
    visited.add(id)
    const children = group.ungrouped ? [] : groups.filter(g => !g.ungrouped && Number(g.parentId) === id && Number(g.groupId) !== id && !visited.has(Number(g.groupId))).map(build)
    for (const role of group.roles || []) children.push({ key: 'role:' + role.roleId, title: role.roleName, label: role.roleName, role, kind: 'role', isLeaf: true, scopedSlots: { title: 'title' } })
    return { key: 'group:' + id, title: group.groupName, label: group.groupName, group, kind: 'group', selectable: false, children, scopedSlots: { title: 'title' } }
  }
  // ID 0 is a virtual root alongside ordinary top-level groups, never their parent.
  const roots = groups.filter(g => g.ungrouped || !Number(g.parentId) || !byId.has(Number(g.parentId))).filter(g => !visited.has(Number(g.groupId))).map(build)
  for (const group of groups) if (!visited.has(Number(group.groupId))) roots.push(build(group))
  return roots
}
