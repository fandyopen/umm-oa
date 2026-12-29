<template>
  <a-tree-select
    class="department-member-select"
    v-bind="$attrs"
    :tree-data="tree"
    :value="value"
    :multiple="multiple"
    :loading="loading"
    :not-found-content="loading ? '正在加载成员…' : emptyText"
    :dropdown-style="{ maxHeight: '360px', overflow: 'auto' }"
    :tree-default-expand-all="tree.length === 1 && members.length < 50"
    show-search
    :filter-tree-node="matches"
    @change="change"
  />
</template>
<script>
import { departmentMemberTree } from '/src/utils/departmentMembers.js'

export default {
  name: 'DepartmentMemberSelect',
  inheritAttrs: false,
  props: {
    value: { type: [Number, String, Array], default: undefined },
    members: { type: Array, default: () => [] },
    multiple: Boolean,
    loading: Boolean,
    rootId: { type: [Number, String], default: undefined },
    disabledId: { type: [Number, String], default: undefined },
    emptyText: { type: String, default: '没有匹配的可选成员' }
  },
  computed: {
    tree() { return departmentMemberTree(this.members, { rootId: this.rootId, disabledId: this.disabledId }) }
  },
  methods: {
    matches(input, node) {
      const item = node.componentOptions?.propsData?.dataRef || node.dataRef || {}
      return String(item.search || item.title || '').toLowerCase().includes(input.trim().toLowerCase())
    },
    change(value) {
      const next = this.multiple && !value ? [] : value
      this.$emit('input', next)
      this.$emit('change', next)
    }
  }
}
</script>
<style scoped>
.department-member-select { width: 100%; }
</style>
