<template>
  <a-card :bordered="false" class="business-cleanup-center">
    <h2>业务数据清理</h2>
    <p class="help">按业务列表查找并清理测试数据，也可按客户整链处理。仅限固定超级管理员，确认前展示完整影响范围。</p>
    <a-tabs v-model="tab">
      <a-tab-pane key="lists" tab="按业务列表清理"><business-lists v-if="tab === 'lists'" :key="version" @changed="changed" /></a-tab-pane>
      <a-tab-pane key="customer" tab="按客户整链清理"><customer-chain v-if="tab === 'customer'" /></a-tab-pane>
      <a-tab-pane key="history" tab="清理记录"><cleanup-history v-if="tab === 'history'" @changed="changed" /></a-tab-pane>
    </a-tabs>
  </a-card>
</template>
<script>
import BusinessLists from './components/BusinessLists.vue'
import CustomerChain from './components/CustomerChain.vue'
import CleanupHistory from './components/CleanupHistory.vue'
export default { name: 'SystemSpecialFunctions', components: { BusinessLists, CustomerChain, CleanupHistory }, data: () => ({ tab: 'lists', version: 0 }), methods: { changed() { this.version++ } } }
</script>
<style scoped>h2 { margin-bottom:8px; }.help { color:#8590a2; line-height:1.8; }</style>
