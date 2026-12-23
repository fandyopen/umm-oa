import defaultSettings from '/src/config/defaultSettings.js'
import { Icon } from 'ant-design-vue'
import iconfontUrl from '/src/assets/font/iconfont.js?url'

const FontIcon = Icon.createFromIconfontCN({
  scriptUrl: defaultSettings.iconfontUrl || iconfontUrl
})

// Keep existing menu configurations and cached routes compatible with the bundled sprite.
const aliases = {
  'iconfont-kehuguanli': 'iconfont-xiaoshou',
  'iconfont-jinggao': 'iconfont-yujing'
}

export const IconFont = {
  ...FontIcon,
  render(h, context) {
    return FontIcon.render(h, {
      ...context,
      props: { ...context.props, type: aliases[context.props.type] || context.props.type }
    })
  }
}
