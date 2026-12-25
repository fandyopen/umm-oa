<template>
  <div>
    <a-select :value="superAdmin ? '1' : String(value)" :disabled="superAdmin" style="width:100%" @change="change"><a-select-option value="5">本人负责、创建或参与的数据</a-select-option><a-select-option value="3">本部门数据</a-select-option><a-select-option value="4">本部门及下级部门数据</a-select-option><a-select-option value="1">全部数据</a-select-option><a-select-option v-if="String(value) === '2'" value="2" disabled>保留原有数据范围</a-select-option></a-select>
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
      if (['2', '3', '4'].includes(scope)) return '按所选部门范围查看已授权业务；查看范围不会授予修改权限。项目空间仍需满足项目关联或部门管理关系。'
      return '默认仅查看本人负责、创建或参与的数据。此设置统一作用于已授权的业务模块；我的待办、本人审批任务等个人入口仍按本人关系展示。'
    }
  },
  methods: {
    change(scope) { if (!this.superAdmin && ['1', '3', '4', '5'].includes(String(scope))) this.$emit('input', String(scope)) }
  }
}
</script>
<style scoped>
.scope-hint { margin: 6px 0 0; color: #8590a2; font-size: 12px; line-height: 1.6; }
</style>
