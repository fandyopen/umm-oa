<template>
  <div>
    <a-checkbox :checked="superAdmin || String(value) === '1'" :disabled="superAdmin" @change="change">全部数据</a-checkbox>
    <p class="scope-hint">{{ hint }}</p>
  </div>
</template>
<script>
export default {
  name: 'RoleDataScope',
  props: {
    value: { type: [String, Number], default: '5' },
    superAdmin: Boolean
  },
  computed: {
    hint() {
      if (this.superAdmin) return '超级管理员拥有最高权限，无需配置数据范围。'
      const scope = String(this.value)
      if (scope === '1') return '可查看已授权业务模块的全部数据；页面和操作按钮仍需单独授权。多个角色按最宽数据范围生效。'
      if (['2', '3', '4'].includes(scope)) return '当前保留已有部门数据范围；勾选可改为全部数据，再取消勾选则改为仅本人。'
      return '默认仅查看本人负责、创建或参与的数据。此设置统一作用于已授权的业务模块；我的待办、本人审批任务等个人入口仍按本人关系展示。'
    }
  },
  methods: {
    change(event) { this.$emit('input', event.target.checked ? '1' : '5') }
  }
}
</script>
<style scoped>
.scope-hint { margin: 6px 0 0; color: #8590a2; font-size: 12px; line-height: 1.6; }
</style>
