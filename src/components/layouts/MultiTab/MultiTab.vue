<script lang="jsx">
import events from './events'
import { isNavigationFailure } from 'vue-router'
import { routeTabKey, rememberRouteTab } from '/src/utils/multiTab.js'

export default {
  name: 'MultiTab',
  data() {
    return {
      pages: [],
      activeKey: '',
      newTabIndex: 0
    }
  },
  created() {
    this._tabListeners = {
      open: val => {
        if (!val) {
          throw new Error(`multi-tab: open tab ${val} err`)
        }
        this.navigateTo(val)
      },
      close: val => {
        if (!val) {
          this.closeThat(this.activeKey)
          return
        }
        const page = this.pages.find(item => item.fullPath === val || routeTabKey(item) === val)
        this.closeThat(page ? routeTabKey(page) : val)
      },
      rename: ({ key, name }) => {
        const item = this.pages.find(item => routeTabKey(item) === key || item.fullPath === key || item.path === key)
        if (item) this.$set(item.meta, 'customTitle', name)
      }
    }
    Object.entries(this._tabListeners).forEach(([event, listener]) => events.$on(event, listener))
    this.visitRoute(this.$route)
  },
  beforeDestroy() {
    Object.entries(this._tabListeners).forEach(([event, listener]) => events.$off(event, listener))
  },
  methods: {
    routeTabKey,
    visitRoute(route) {
      this.pages = rememberRouteTab(this.pages, route)
      this.activeKey = routeTabKey(route)
    },
    navigateTo(target) {
      const destination = typeof target === 'string' ? this.pages.find(page => routeTabKey(page) === target)?.fullPath || target : target
      const resolved = this.$router.resolve(destination).route
      if (resolved.fullPath === this.$route.fullPath) return
      return this.$router.push(destination).catch(error => { if (!isNavigationFailure(error)) throw error })
    },
    onEdit(targetKey, action) {
      this[action](targetKey)
    },
    remove(targetKey) {
      this.pages = this.pages.filter(page => routeTabKey(page) !== targetKey)
      // 判断当前标签是否关闭，若关闭则跳转到最后一个还存在的标签页
      if (!this.fullPathList.includes(this.activeKey)) {
        this.selectedLastPath()
      }
    },
    selectedLastPath() {
      this.activeKey = this.fullPathList[this.fullPathList.length - 1]
    },

    // content menu
    closeThat(e) {
      // 判断是否为最后一个标签页，如果是最后一个，则无法被关闭
      if (this.fullPathList.length > 1) {
        this.remove(e)
      } else {
        this.$message.info('这是最后一个标签了, 无法被关闭')
      }
    },
    closeLeft(e) {
      const currentIndex = this.fullPathList.indexOf(e)
      if (currentIndex > 0) {
        this.fullPathList.forEach((item, index) => {
          if (index < currentIndex) {
            this.remove(item)
          }
        })
      } else {
        this.$message.info('左侧没有标签')
      }
    },
    closeRight(e) {
      const currentIndex = this.fullPathList.indexOf(e)
      if (currentIndex < this.fullPathList.length - 1) {
        this.fullPathList.forEach((item, index) => {
          if (index > currentIndex) {
            this.remove(item)
          }
        })
      } else {
        this.$message.info('右侧没有标签')
      }
    },
    closeAll(e) {
      const currentIndex = this.fullPathList.indexOf(e)
      this.fullPathList.forEach((item, index) => {
        if (index !== currentIndex) {
          this.remove(item)
        }
      })
    },
    closeMenuClick(key, route) {
      this[key](route)
    },
    renderTabPaneMenu(e) {
      return (
        <a-menu
          {...{
            on: {
              click: ({ key, item, domEvent }) => {
                this.closeMenuClick(key, e)
              }
            }
          }}
        >
          <a-menu-item key="closeThat">关闭当前标签</a-menu-item>
          <a-menu-item key="closeRight">关闭右侧</a-menu-item>
          <a-menu-item key="closeLeft">关闭左侧</a-menu-item>
          <a-menu-item key="closeAll">关闭全部</a-menu-item>
        </a-menu>
      )
    },
    // render
    renderTabPane(title, keyPath) {
      const menu = this.renderTabPaneMenu(keyPath)

      return (
        <a-dropdown overlay={menu} trigger={['contextmenu']}>
          <span class="tw-select-none multi-tab-title" title={title}>{title} </span>
        </a-dropdown>
      )
    }
  },
  watch: {
    $route: function (newVal) {
      this.visitRoute(newVal)
    },
    activeKey: function (key) {
      this.navigateTo(key)
    }
  },
  computed: {
    fullPathList() {
      return this.pages.map(routeTabKey)
    },
    moduleTitles() {
      const titles = {}
      const collect = routes => (routes || []).forEach(route => {
        if (route.meta && route.meta.moduleId) titles[route.meta.moduleId] = route.meta.title
        collect(route.children)
      })
      collect(this.$store.getters.addRouters)
      return titles
    }
  },
  render() {
    const {
      onEdit,
      $data: { pages }
    } = this
    const panes = pages.map(page => {
      return (
        <a-tab-pane
          class="tw-h-0"
          tab={this.renderTabPane(page.meta.customTitle || this.moduleTitles[page.meta.moduleId] || page.meta.title, routeTabKey(page))}
          key={routeTabKey(page)}
          closable={pages.length > 1 && (routeTabKey(page) === this.activeKey || page.path === '/processDesign')}
        ></a-tab-pane>
      )
    })

    return (
      <div class="ant-pro-multi-tab">
        <div class="ant-pro-multi-tab-wrapper">
          <a-tabs hideAdd type={'editable-card'} v-model={this.activeKey} tabBarStyle={{ background: '#FFF', margin: 0, paddingLeft: '16px', paddingTop: '1px' }} {...{ on: { edit: onEdit } }}>
            {panes}
          </a-tabs>
        </div>
      </div>
    )
  }
}
</script>

<style lang="less">
.ant-pro-multi-tab {
  .multi-tab-title {
    display: inline-block;
    max-width: 180px;
    overflow: hidden;
    text-overflow: ellipsis;
    vertical-align: top;
    white-space: nowrap;
  }
  .ant-tabs-bar {
    height: 36px;
    padding-top: 0 !important;
  }
  .ant-tabs-nav-container {
    height: 36px !important;
    font-size: 12px !important;
  }
  .ant-tabs-tab {
    height: 36px !important;
    line-height: 36px !important;
    color: #999 !important;
    padding: 0 10px !important;
  }
  .ant-tabs-tab-active {
    font-size: 12px;
    background-color: #109eff !important;
    color: #fff !important;
  }
  .ant-tabs-close-x {
    color: #fff !important;
    margin-left: 0 !important;
  }
}
</style>
