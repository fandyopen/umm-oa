<template>
  <div class="header-right-box" :class="wrpCls">
    <div v-if="layout === 'sidemenu' && showFirstLevelMenu" class="first-level-menu" :class="{ 'menu-line-height': !menuIconHorizontal }">
      <a-menu v-model="current" mode="horizontal">
        <a-menu-item v-for="item in rightContentMenus" :key="item.meta.moduleId || item.name" @click="changeCurrentFirstLevelMenu(item)">
          <IconFont :type="item.meta.icon !== '#' ? item.meta.icon : 'iconfont-caidanguanli'" :class="{ 'icon-upon': !menuIconHorizontal }" />
          <span :class="{ 'menu-name-upon': !menuIconHorizontal }">{{ item.meta.title }}</span>
        </a-menu-item>
      </a-menu>
    </div>
    <div class="header-right-content" :class="{ 'header-msg-bkc': layout !== 'sidemenu' }">
      <theme-switcher v-if="$store.getters.themeSwitcherEnabled" />
      <a-tooltip v-if="docsEntry" :title="docsTitle">
        <a class="docs-entry" @click="openDocs"><a-icon type="book" /><span v-if="!isMobile">{{ docsTitle }}</span></a>
      </a-tooltip>
      <a-badge :count="todoTotal" class="badge" @click="gotodo"><a-icon type="bell" class="icon" /></a-badge>
      <div class="selectBox">
        <a-dropdown placement="bottomCenter" :trigger="['click']" @visibleChange="handleCompanyDropdown">
          <a class="ant-dropdown-link" @click="e => e.preventDefault()">
            <Ellipsis :length="12" tooltip>{{ defaultCompany || '当前企业' }}</Ellipsis
            ><a-icon type="down" />
          </a>
          <a-menu slot="overlay">
            <a-menu-item v-if="companyLoading" disabled>加载中...</a-menu-item>
            <a-menu-item v-for="item in items" :key="item.tenantId || item.id" @click="handleChange(item.tenantId || item.id)">
              <Ellipsis :length="12" tooltip>{{ item.name }}</Ellipsis>
            </a-menu-item>
            <a-menu-item
              ><div class="addItem" @click="addItem"><a-icon type="plus" class="addicon" />新建企业</div></a-menu-item
            >
          </a-menu>
        </a-dropdown>
      </div>
      <avatar-dropdown :menu="showMenu" :current-user="currentUser" :class="prefixCls" />
    </div>
    <a-modal :visible="visible" @ok="handleOk" @cancel="handleCancel">
      <div slot="title"><a-icon type="usergroup-add" class="tw-mr-5" /><span>新建企业</span></div>
      <a-textarea v-model="EnterpriseName" placeholder="请输入企业名称" :autoSize="{ minRows: 2, maxRows: 6 }" />
    </a-modal>
  </div>
</template>

<script>
import AvatarDropdown from './AvatarDropdown.vue'
import Ellipsis from '/src/components/Ellipsis/Ellipsis.vue'
import { mapState, mapGetters, mapActions } from 'vuex'
import { IconFont } from '/src/components/IconFont/index.js'
import ThemeSwitcher from './ThemeSwitcher.vue'
import { docsLocation } from '/src/utils/docsNavigation.js'

export default {
  name: 'RightContent',
  components: { Ellipsis, AvatarDropdown, IconFont, ThemeSwitcher },
  props: {
    prefixCls: { type: String, default: 'ant-pro-global-header-index-action' },
    isMobile: { type: Boolean, default: false },
    topMenu: { type: Boolean, required: true },
    theme: { type: String, required: true }
  },
  data() {
    return {
      showMenu: true,
      currentUser: {},
      items: [],
      visible: false,
      EnterpriseName: '',
      current: ['mail'],
      companyLoaded: false,
      companyLoading: false
    }
  },
  computed: {
    ...mapGetters(['todoTotal', 'addRouters', 'layout', 'defaultCompany', 'nickname', 'currentFirstLevelMenu']),
    ...mapState({
      showFirstLevelMenu: state => state.app.showFirstLevelMenu,
      menuIconHorizontal: state => state.app.menuIconHorizontal
    }),
    wrpCls() {
      return {
        'ant-pro-global-header-index-right': true,
        'ant-pro-global-header-index-left': false,
        [`ant-pro-global-header-index-${this.isMobile || !this.topMenu ? 'light' : this.theme}`]: true,
        'self-info-flex': !this.showFirstLevelMenu
      }
    },
    rightContentMenus() {
      const root = this.addRouters[0]
      return ((root && root.children) || []).filter(item => item.hidden !== true)
    },
    docsEntry() {
      if (!this.$store.getters.docsEnabled) return null
      return docsLocation(this.addRouters)
    },
    docsTitle() {
      if (this.$store.getters.docsTitle) return this.$store.getters.docsTitle
      const find = nodes => {
        for (const node of nodes || []) {
          if (Number(node.meta?.moduleId) === 341100) return node.meta.title
          const child = find(node.children)
          if (child) return child
        }
        return ''
      }
      return find(this.addRouters) || '使用文档'
    }
  },
  watch: {
    currentFirstLevelMenu: {
      immediate: true,
      handler(menus) {
        const item = menus[0]
        this.current = item ? [item.meta.moduleId || item.name] : []
      }
    }
  },
  mounted() {
    this.currentUser = { name: this.nickname || 'Seal' }
  },
  methods: {
    ...mapActions(['_enterprise', '_addEnterprise', '_toggleEnterprise', 'SetCurrentLevelOneMenu']),
    gotodo() {
      this.$router.push('/todoItem/todo')
    },
    openDocs() {
      if (this.docsEntry) this.$router.push(this.docsEntry).catch(() => {})
    },
    handleCompanyDropdown(visible) {
      if (!visible || this.companyLoaded || this.companyLoading) return
      this.companyLoading = true
      this._enterprise()
        .then(res => {
          this.items = res.data || []
          this.companyLoaded = true
        })
        .finally(() => {
          this.companyLoading = false
        })
    },
    addItem() {
      this.visible = true
    },
    handleOk() {
      return this._addEnterprise({ name: this.EnterpriseName }).then(res => {
        if (res.code === 200) this.$router.go(0)
      })
    },
    handleCancel() {
      this.EnterpriseName = ''
      this.visible = false
    },
    handleChange(id) {
      return this._toggleEnterprise(id).then(res => {
        if (res.code === 200) this.$router.go(0)
      })
    },
    changeCurrentFirstLevelMenu(item) {
      this.SetCurrentLevelOneMenu([])
      if (!item.children || !item.children.length) {
        this.$router.push({ name: item.name })
        return
      }
      this.SetCurrentLevelOneMenu([item])
      let child = item.children.find(route => !route.hidden)
      while (child && child.children && child.children.length) child = child.children.find(route => !route.hidden)
      if (child) this.$router.push({ name: child.name })
    }
  }
}
</script>

<style lang="less" scoped>
@import './RightContent.less';
.header-msg-bkc {
  .selectBox {
    /deep/ span,
    i {
      color: rgba(0, 0, 0, 0.65);
    }
  }
  /deep/ svg {
    color: rgba(0, 0, 0, 0.65);
  }
}
</style>
