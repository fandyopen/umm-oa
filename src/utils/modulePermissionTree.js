function permissionNodes(nodes = [], parent = null, index = new Map()) {
  for (const node of nodes) {
    index.set(String(node.id), { ...node, parent })
    permissionNodes(node.children || [], node.id, index)
  }
  return index
}

function isPermissionCategory(node) {
  return node?.isPermissionCategory === true || String(node?.id).startsWith('permission-group:')
}

// Module access and button grants are independent. Never expand saved parent grants.
export function permissionTreeState(nodes, keys = []) {
  const index = permissionNodes(nodes)
  // Keep grants for temporarily hidden/disabled modules when saving unrelated changes.
  const checked = [...new Map(keys.filter(key => !isPermissionCategory(index.get(String(key)) || { id: key })).map(key => [String(key), index.get(String(key))?.id ?? key])).values()]
  const selected = new Set(checked.map(String))
  const halfChecked = new Set()
  for (const key of checked) {
    let parent = index.get(String(key))?.parent
    while (parent != null) {
      if (!selected.has(String(parent)) && !isPermissionCategory(index.get(String(parent)))) halfChecked.add(parent)
      parent = index.get(String(parent)).parent
    }
  }
  return { checked, halfChecked: [...halfChecked] }
}

// A parent is visually full only when its own grant and every descendant are selected.
// Derived category/half-check state must never expand the underlying saved grants.
export function permissionDisplayState(nodes, keys = []) {
  const selected = new Set(permissionTreeState(nodes, keys).checked.map(String))
  const checked = [], halfChecked = []
  const visit = node => {
    const children = (node.children || []).map(visit)
    const own = selected.has(String(node.id))
    const full = isPermissionCategory(node)
      ? children.length > 0 && children.every(child => child.full)
      : own && children.every(child => child.full)
    const any = own || children.some(child => child.any)
    if (full) checked.push(node.id)
    else if (any) halfChecked.push(node.id)
    return { full, any }
  }
  nodes.forEach(visit)
  return { checked, halfChecked }
}

// Cascade only after an explicit user click, not while loading or switching modes.
export function changePermissionSelection(nodes, keys, targetKey, checked, linked) {
  const index = permissionNodes(nodes)
  const target = index.get(String(targetKey))
  if (!target) return permissionTreeState(nodes, keys).checked
  const selected = new Map(permissionTreeState(nodes, keys).checked.map(key => [String(key), key]))
  const cascade = linked || isPermissionCategory(target)
  const apply = node => {
    if (!isPermissionCategory(node)) {
      if (checked) selected.set(String(node.id), node.id)
      else selected.delete(String(node.id))
    }
    if (cascade) (node.children || []).forEach(apply)
  }
  apply(target)
  if (checked && linked) {
    let parent = target.parent
    while (parent != null) {
      if (!isPermissionCategory(index.get(String(parent)))) selected.set(String(parent), parent)
      parent = index.get(String(parent)).parent
    }
  }
  return [...selected.values()]
}

export function allPermissionKeys(nodes) {
  return [...permissionNodes(nodes).values()].filter(node => !isPermissionCategory(node)).map(node => node.id)
}

export function readOnlyPermissionSelection(nodes, keys, targetKey) {
  const index = permissionNodes(nodes)
  const target = index.get(String(targetKey))
  if (!target || target.isAction) return permissionTreeState(nodes, keys).checked
  const selected = new Map(permissionTreeState(nodes, keys).checked.map(key => [String(key), key]))
  const apply = node => {
    if (node.isAction) {
      if (node.readOnlySelectable === true && node.permissionCategory === 'view') selected.set(String(node.id), node.id)
      else selected.delete(String(node.id))
    } else {
      selected.set(String(node.id), node.id)
      ;(node.children || []).forEach(apply)
    }
  }
  apply(target)
  let parent = target.parent
  while (parent != null) { selected.set(String(parent), parent); parent = index.get(String(parent)).parent }
  return [...selected.values()]
}

export function groupedPermissionTree(nodes = []) {
  const labels = { view: '普通查看', sensitive: '敏感数据查看', operation: '业务操作', approval: '审批与办理', export: '导出与下载' }
  const hasBoth = nodes.some(node => String(node.id) === '340352') && nodes.some(node => String(node.id) === '340590')
  const grouped = nodes.map(node => {
    const modules = (node.children || []).filter(child => !child.isAction)
    const actions = (node.children || []).filter(child => child.isAction)
    const groups = Object.entries(labels).flatMap(([category, label]) => {
      const children = actions.filter(action => (action.permissionCategory || 'operation') === category)
      return children.length ? [{ id: `permission-group:${node.id}:${category}`, label, isPermissionCategory: true, checkable: true, selectable: false, children }] : []
    })
    return { ...node, children: [...groupedPermissionTree(modules), ...groups] }
  })
  if (!hasBoth) return grouped
  const sales = grouped.find(node => String(node.id) === '340590')
  // Display grouping only. Keep both saved role grants and each underlying action ID.
  return grouped.filter(node => node !== sales).map(node => String(node.id) === '340352'
    ? { ...node, label: '客户商机', children: [...node.children, { ...sales, label: '商机信息与阶段推进' }] }
    : node)
}

export function permissionPageOptions(nodes = [], prefix = '') {
  return nodes.flatMap(node => {
    if (node.isAction) return []
    const label = prefix ? `${prefix} / ${node.label}` : node.label
    return [...(node.isPage || node.permissionGroup ? [{ value: node.id, label }] : []), ...permissionPageOptions(node.children || [], label)]
  })
}
