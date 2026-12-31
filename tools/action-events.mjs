// Vue 2 compiles a bare method and a method call differently. Keep the original
// event arguments and modifiers, including row references from scoped slots.
export const actionEvents = {
  postTransformNode(node) {
    for (const events of [node.events, node.nativeEvents]) {
      if (!events) continue
      for (const [name, handler] of Object.entries(events)) {
        if (!['click', 'ok', 'confirm', 'submit', 'pressEnter'].includes(name)) continue
        if (name === 'ok' && node.tag !== 'a-modal') continue
        if (name === 'confirm' && node.tag !== 'a-popconfirm') continue
        if (name === 'click' && !['a', 'button', 'a-button', 'el-button', 'a-menu-item', 'a-menu', 'li', 'a-icon', 'span', 'i'].includes(node.tag)) continue
        const expression = handler.value?.trim()
        if (!expression) continue
        if (/^[a-zA-Z_$][\w$]*$/.test(expression)) {
          handler.value = 'function(...args){return $runAction(args[0], () => ' + expression + '(...args))}'
        } else if (/^[a-zA-Z_$][\w$]*(?:\.[\w$]+)*\([^;]*\)$/.test(expression)) {
          handler.value = 'function($event){return $runAction($event, () => ' + expression + ')}'
        }
      }
    }
  }
}
