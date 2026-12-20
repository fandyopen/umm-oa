const dimension = value => typeof value === 'number' && Number.isFinite(value) && value >= 0 ? value : null

export function miniProgramNavigationLayout(windowInfo = {}, menu = {}) {
  const width = dimension(windowInfo.windowWidth) || dimension(windowInfo.screenWidth) || 375
  const reportedTop = dimension(windowInfo.statusBarHeight) ?? dimension(windowInfo.safeAreaInsets?.top) ?? dimension(windowInfo.safeArea?.top)
  const statusBarHeight = reportedTop ?? (dimension(menu.top) ? Math.max(0, menu.top - 8) : 20)
  const usableMenu = dimension(menu.left) > 0 && dimension(menu.height) > 0 && dimension(menu.top) !== null && menu.top >= statusBarHeight && menu.left < width
  return {
    statusBarHeight,
    barHeight: usableMenu ? Math.max(44, menu.height + 2 * (menu.top - statusBarHeight)) : 48,
    rightInset: usableMenu ? Math.max(16, width - menu.left + 12) : 104
  }
}

export function readNavigationLayout(api) {
  let layout = null
  // H5 leaves the status area to CSS safe-area-inset-top; it must not add the native height again.
  // #ifdef MP-WEIXIN
  let info = {}, menu = {}
  try { if (typeof api.getWindowInfo === 'function') info = api.getWindowInfo() || {} } catch (_) {}
  if (!info.windowWidth || dimension(info.statusBarHeight) === null) {
    try { if (typeof api.getSystemInfoSync === 'function') info = { ...(api.getSystemInfoSync() || {}), ...info } } catch (_) {}
  }
  try { if (typeof api.getMenuButtonBoundingClientRect === 'function') menu = api.getMenuButtonBoundingClientRect() || {} } catch (_) {}
  layout = miniProgramNavigationLayout(info, menu)
  // #endif
  return layout
}
