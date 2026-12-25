function permissionNodes(nodes = [], parent = null, index = new Map()) {
  for (const node of nodes) {
    index.set(String(node.id), { ...node, parent })
    permissionNodes(node.children || [], node.id, index)
  }
  return index
}

// Module access and button grants are independent. Never expand saved parent grants.
export function permissionTreeState(nodes, keys = []) {
  const index = permissionNodes(nodes)
  // Keep grants for temporarily hidden/disabled modules when saving unrelated changes.
  const checked = [...new Map(keys.map(key => [String(key), index.get(String(key))?.id ?? key])).values()]
  const selected = new Set(checked.map(String))
  const halfChecked = new Set()
  for (const key of checked) {
    let parent = index.get(String(key))?.parent
    while (parent != null) {
      if (!selected.has(String(parent))) halfChecked.add(parent)
      parent = index.get(String(parent)).parent
    }
  }
  return { checked, halfChecked: [...halfChecked] }
}

// Cascade only after an explicit user click, not while loading or switching modes.
export function changePermissionSelection(nodes, keys, targetKey, checked, linked, pagesOnly = false) {
  const index = permissionNodes(nodes)
  const target = index.get(String(targetKey))
  if (!target) return permissionTreeState(nodes, keys).checked
  const selected = new Map(permissionTreeState(nodes, keys).checked.map(key => [String(key), key]))
  const apply = node => {
    if (checked) selected.set(String(node.id), node.id)
    else selected.delete(String(node.id))
    if (linked) (node.children || []).filter(child => !pagesOnly || !child.isAction).forEach(apply)
  }
  apply(target)
  if (checked && linked) {
    let parent = target.parent
    while (parent != null) {
      selected.set(String(parent), parent)
      parent = index.get(String(parent)).parent
    }
  }
  return [...selected.values()]
}

export function allPermissionKeys(nodes) {
  return [...permissionNodes(nodes).values()].map(node => node.id)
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
  return nodes.map(node => {
    const modules = (node.children || []).filter(child => !child.isAction)
    const actions = (node.children || []).filter(child => child.isAction)
    const groups = Object.entries(labels).flatMap(([category, label]) => {
      const children = actions.filter(action => (action.permissionCategory || 'operation') === category)
      return children.length ? [{ id: `permission-group:${node.id}:${category}`, label, checkable: false, selectable: false, children }] : []
    })
    return { ...node, children: [...groupedPermissionTree(modules), ...groups] }
  })
}

export function permissionPageOptions(nodes = [], prefix = '') {
  return nodes.flatMap(node => {
    if (node.isAction) return []
    const label = prefix ? `${prefix} / ${node.label}` : node.label
    return [...(node.isPage || node.permissionGroup ? [{ value: node.id, label }] : []), ...permissionPageOptions(node.children || [], label)]
  })
}
