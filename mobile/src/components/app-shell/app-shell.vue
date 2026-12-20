<template>
  <view class="app" :style="themeStyle">
    <view class="top" :style="topStyle">
      <view class="topline" :style="toplineStyle">
        <button v-if="back" class="back" aria-label="返回" @click="backPage">‹</button>
        <view class="brand">
          <text class="brandmark">U</text>
          <text class="brandtitle">{{ title }}</text>
        </view>
        <text class="toplabel">移动办公</text>
      </view>
    </view>
    <view class="content"><slot /></view>
    <view v-if="tab" class="bottom">
      <view v-for="item in tabs" :key="item.key" class="tab" :class="{ selected: tab === item.key }" @click="openTab(item.key)">
        <text class="tabicon">{{ item.icon }}</text>
        <text>{{ item.label }}</text>
      </view>
    </view>
  </view>
</template>
<script>
import { state } from '../../services/runtime'
import { readNavigationLayout } from '../../services/navigationLayout'
export default {
  props: { title: String, tab: String, back: Boolean },
  data: () => ({
    state,
    navigation: readNavigationLayout(uni),
    tabs: [
      { key: 'home', label: '工作台', icon: '▦' },
      { key: 'apps', label: '应用', icon: '▤' },
      { key: 'messages', label: '消息', icon: '♧' },
      { key: 'my', label: '我的', icon: '◎' }
    ]
  }),
  computed: {
    topStyle() { return this.navigation ? { paddingTop: this.navigation.statusBarHeight + 'px' } : {} },
    toplineStyle() { return this.navigation ? { height: this.navigation.barHeight + 'px', paddingRight: this.navigation.rightInset + 'px' } : {} },
    themeStyle() {
      return { '--primary': this.state.theme }
    }
  },
  mounted() {
    // #ifdef MP-WEIXIN
    if (typeof uni.onWindowResize === 'function') uni.onWindowResize(this.updateNavigationLayout)
    // #endif
  },
  beforeDestroy() {
    // #ifdef MP-WEIXIN
    if (typeof uni.offWindowResize === 'function') uni.offWindowResize(this.updateNavigationLayout)
    // #endif
  },
  methods: {
    updateNavigationLayout() { this.navigation = readNavigationLayout(uni) },
    openTab(key) {
      if (this.tab !== key) uni.reLaunch({ url: '/pages/' + key + '/index' })
    },
    backPage() {
      if (getCurrentPages().length > 1) uni.navigateBack()
      else uni.reLaunch({ url: '/pages/home/index' })
    }
  }
}
</script>
