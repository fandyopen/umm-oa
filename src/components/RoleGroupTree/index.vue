<template>
  <div class="role-group-tree">
    <a-tree v-if="nodes.length" :tree-data="nodes" :selected-keys="selectedRoleId == null ? [] : ['role:' + selectedRoleId]" :expanded-keys="expandedKeys" block-node @select="select" @expand="keys => expandedKeys = keys">
      <template slot="title" slot-scope="item">
        <span class="role-group-title" :class="{ 'is-group': item.kind === 'group' }">
          <span class="role-group-label" :title="item.label">{{ item.label }}</span>
          <span v-if="item.kind === 'group'" class="role-group-actions">
            <button v-if="actions.role_add" type="button" :aria-label="'在' + item.label + '下新建角色'" title="新建角色" @click.stop="$emit('create-role', item.group)"><a-icon type="plus" /></button>
            <a-dropdown v-if="actions.group_add || actions.group_edit || actions.group_delete" :trigger="['click']" placement="bottomRight">
              <button type="button" :aria-label="item.label + '的更多操作'" title="更多分组操作" @click.stop><a-icon type="ellipsis" /></button>
              <a-menu slot="overlay">
                <a-menu-item v-if="actions.group_add" key="add" @click="$emit('add', item.group)"><a-icon type="folder-add" />新增子分组</a-menu-item>
                <a-menu-item v-if="actions.group_edit" key="edit" @click="$emit('edit', item.group)"><a-icon type="edit" />修改分组名称</a-menu-item>
                <a-menu-item v-if="actions.group_delete" key="delete" @click="$emit('delete', item.group)"><a-icon type="delete" />删除分组</a-menu-item>
              </a-menu>
            </a-dropdown>
          </span>
          <span v-else class="role-group-actions">
            <button v-if="actions.role_edit" type="button" aria-label="修改角色" title="修改角色" @click.stop="$emit('edit-role', item.role)"><a-icon type="edit" /></button>
            <button v-if="actions.role_delete" type="button" aria-label="删除角色" title="删除角色" @click.stop="$emit('delete-role', item.role)"><a-icon type="delete" /></button>
          </span>
        </span>
      </template>
    </a-tree>
  </div>
</template>
<script>
import { roleGroupNodes } from '/src/utils/roleGroups.js'
export default {
  name: 'RoleGroupTree',
  props: { actions: { type: Object, default: () => ({}) }, groups: { type: Array, default: () => [] }, selectedRoleId: { type: [Number, String], default: null } },
  data: () => ({ expandedKeys: [], knownGroupKeys: [] }),
  computed: {
    nodes() { return roleGroupNodes(this.groups) }
  },
  watch: {
    groups: {
      immediate: true,
      handler(groups) {
        const keys = groups.map(g => 'group:' + g.groupId)
        this.expandedKeys = [...new Set([...this.expandedKeys.filter(key => keys.includes(key)), ...keys.filter(key => !this.knownGroupKeys.includes(key))])]
        this.knownGroupKeys = keys
        this.expandSelectedRole()
      }
    },
    selectedRoleId() { this.expandSelectedRole() }
  },
  methods: {
    expandSelectedRole() {
      const byId = new Map(this.groups.map(g => [Number(g.groupId), g]))
      let group = this.groups.find(g => (g.roles || []).some(r => String(r.roleId) === String(this.selectedRoleId)))
      const seen = new Set()
      const path = []
      while (group && !seen.has(Number(group.groupId))) {
        seen.add(Number(group.groupId))
        path.push('group:' + group.groupId)
        group = Number(group.parentId) ? byId.get(Number(group.parentId)) : null
      }
      this.expandedKeys = [...new Set([...this.expandedKeys, ...path])]
    },
    select(keys, info) {
      const item = info.node.dataRef
      if (info.selected && item?.kind === 'role') this.$emit('select-role', item.role)
    }
  }
}
</script>
<style lang="less" scoped>
.role-group-tree {
  padding: 0 8px 12px;
  ::v-deep .ant-tree-node-content-wrapper { min-width: 0; width: calc(100% - 24px); }
  ::v-deep .ant-tree-title { display: block; width: 100%; }
}
.role-group-title { display: flex; align-items: center; min-width: 0; position: relative; padding-right: 48px; }
.role-group-label { flex: 1; overflow: hidden; white-space: nowrap; text-overflow: ellipsis; }
.role-group-actions { position: absolute; right: 0; top: 0; display: inline-flex; align-items: center; opacity: 0; pointer-events: none; }
.role-group-title:hover .role-group-actions, .role-group-title:focus-within .role-group-actions { opacity: 1; pointer-events: auto; }
.role-group-actions button { border: 0; padding: 0; width: 23px; height: 24px; background: transparent; color: #687991; cursor: pointer; }
.role-group-actions button:hover, .role-group-actions button:focus { color: #1890ff; }
@media (hover: none) { .role-group-actions { opacity: 1; pointer-events: auto; } }
</style>
