// Ant Design Vue 1.x renders separate tables for fixed columns. Its scroll.y
// keeps these panes in sync. Other tables use a single sticky header so columns
// with automatic widths and expandable rows retain their original layout.
const bodyHeight = 'var(--oa-table-height, 55vh)'

export function businessTableProps(props) {
  const { columns = [], scroll, bodyStyle } = props
  const last = columns[columns.length - 1]
  const hasAction = last && (['操作', '更多操作'].includes(last.title) || /^(actions?|operations?)$/i.test(last.key))
  const next = { ...props }
  if (hasAction && !last.fixed) {
    const className = [last.className || last.class, 'oa-table-action'].filter(Boolean).join(' ')
    next.columns = [...columns.slice(0, -1), { ...last, className }]
  } else if (hasAction && last.fixed === 'right' && !last.width) {
    next.columns = [...columns.slice(0, -1), { ...last, width: 180 }]
  }
  if (scroll?.y || bodyStyle?.maxHeight || props.showHeader === false) return next
  if (columns.some(column => column.fixed) || props.rowSelection?.fixed) {
    next.scroll = { ...scroll, y: bodyHeight }
  } else {
    next.bodyStyle = { overflowX: 'auto', overflowY: 'auto', maxHeight: bodyHeight, ...bodyStyle }
    // Also let the table reset its own vertical position on page changes.
    if (!scroll && props.pagination !== false) next.scroll = {}
  }
  return next
}

function fitTable(root) {
  const body = root.querySelector('.ant-table-body')
  if (!body || !body.clientWidth) return
  const viewport = window.innerHeight
  const drawer = root.closest('.ant-drawer-body')
  const bottom = drawer ? Math.min(viewport, drawer.getBoundingClientRect().bottom) : viewport
  const top = Math.max(0, body.getBoundingClientRect().top + (drawer?.scrollTop || 0))
  const sibling = root.nextElementSibling
  const pager = root.querySelector('.ant-table-pagination') || (sibling?.matches('.ant-pagination') ? sibling : null)
  let reserve = 24
  if (pager) {
    const style = getComputedStyle(pager)
    reserve += pager.offsetHeight + parseFloat(style.marginTop) + parseFloat(style.marginBottom)
  }
  // Leave a usable body below long toolbars. The surrounding page can still scroll.
  const height = Math.floor(Math.max(Math.min(240, viewport * 0.35), bottom - top - reserve))
  root.style.setProperty('--oa-table-height', height + 'px')
}

export function installBusinessTable(Vue, Table) {
  Vue.component(Table.name, {
    extends: Table,
    render(h) {
      // Apply the same layout after Ant has normalized both :columns and <a-table-column>.
      return Table.render.call(this, (component, data) => h(component, {
        ...data,
        class: 'oa-business-table',
        props: businessTableProps(data.props)
      }))
    },
    mounted() {
      const resize = () => {
        if (this._fitFrame) return
        this._fitFrame = requestAnimationFrame(() => {
          this._fitFrame = null
          fitTable(this.$el)
        })
      }
      this._fitTable = resize
      if (window.ResizeObserver) {
        this._tableObserver = new ResizeObserver(resize)
        this._tableObserver.observe(this.$el)
        if (this.$el.parentElement) this._tableObserver.observe(this.$el.parentElement)
      }
      window.addEventListener('resize', resize)
      resize()
    },
    updated() {
      this._fitTable()
    },
    beforeDestroy() {
      this._tableObserver?.disconnect()
      window.removeEventListener('resize', this._fitTable)
      cancelAnimationFrame(this._fitFrame)
    }
  })
}
