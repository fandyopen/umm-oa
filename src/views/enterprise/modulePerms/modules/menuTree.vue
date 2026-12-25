<!-- 菜单树 -->
<template>
  <a-drawer width="42%" :label-col="4" :wrapper-col="14" :visible="open" @close="onClose">
    <a-divider orientation="left">
      <b>{{ formTitle }}</b>
    </a-divider>
    <a-form-model ref="form" :model="form">
      <a-form-model-item label="数据范围"><role-data-scope v-model="form.dataScope" :super-admin="superAdmin" /></a-form-model-item>
      <a-form-model-item label="模块权限">
        <a-button size="small" class="tw-mb-3" @click="sourcesVisible = true">查询成员权限来源</a-button>
        <a-alert class="tw-mb-3" type="info" show-icon message="页面入口、普通查看、敏感数据和业务操作分别授权。勾选页面不会选中操作按钮；多个角色的权限合并生效。" />
        <div class="readonly-tools"><a-select v-model="readOnlyTarget" show-search option-filter-prop="children" placeholder="选择需要设为只读的页面" style="width:100%"><a-select-option v-for="item in readOnlyPages" :key="item.value" :value="item.value">{{ item.label }}</a-select-option></a-select><a-button :disabled="!readOnlyTarget || superAdmin" @click="applyReadOnly">设为只读</a-button></div>
        <p class="permission-help">只读配置会选中该页面与普通查看项，取消该页面下的操作、审批、敏感数据和导出权限；其他页面保持原有勾选。数据范围仍按上方设置。</p>
        <a-checkbox @change="handleCheckedTreeExpand($event)"> 展开/折叠 </a-checkbox>
        <a-checkbox @change="handleCheckedTreeNodeAll($event)"> 全选/全不选 </a-checkbox>
        <a-checkbox @change="handleCheckedTreeConnect($event)" :checked="form.menuCheckStrictly"> 父子联动 </a-checkbox>
        <a-tree
          :checked-keys="displayCheckedKeys"
          checkable
          checkStrictly
          :expanded-keys="menuExpandedKeys"
          :auto-expand-parent="autoExpandParent"
          :tree-data="displayMenuOptions"
          @check="onCheck"
          @expand="onExpandMenu"
          :replaceFields="defaultProps"
        />
      </a-form-model-item>
      <div class="bottom-control">
        <a-space>
          <a-button type="primary" @click="submitForm"> 保存 </a-button>
          <a-button type="dashed" @click="cancel"> 取消 </a-button>
        </a-space>
      </div>
    </a-form-model>
    <permission-sources :visible="sourcesVisible" @close="sourcesVisible = false" />
  </a-drawer>
</template>

<script>
import { addMenuPerm } from '/src/api/enterprise/index.js'
import { roleMenuTree } from '/src/api/system/menu.js'
import { allPermissionKeys, changePermissionSelection, permissionTreeState, readOnlyPermissionSelection, groupedPermissionTree, permissionPageOptions } from '/src/utils/modulePermissionTree.js'
import RoleDataScope from '/src/components/RoleDataScope/index.vue'
import PermissionSources from './PermissionSources.vue'

export default {
  name: 'MenuTree',
  components: { RoleDataScope, PermissionSources },
  data() {
    return {
      loading: false,
      sourcesVisible: false,
      superAdmin: false,
      menuExpandedKeys: [],
      autoExpandParent: false,
      menuCheckedKeys: [],
      menuOptions: [],
      readOnlyTarget: undefined,
      formTitle: '',
      // 表单参数
      form: {
        roleId: undefined,
        tenantModuleIds: [],
        menuCheckStrictly: true,
        dataScope: '5'
      },
      open: false,
      menuExpand: false,
      menuNodeAll: false,
      defaultProps: {
        children: 'children',
        title: 'label',
        key: 'id'
      }
    }
  },
  computed: {
    displayMenuOptions() { return groupedPermissionTree(this.menuOptions) },
    displayCheckedKeys() { return permissionTreeState(this.displayMenuOptions, this.menuCheckedKeys) },
    readOnlyPages() { return permissionPageOptions(this.menuOptions) },
    treeCheckedKeys() {
      return permissionTreeState(this.menuOptions, this.menuCheckedKeys)
    }
  },
  methods: {
    applyReadOnly() {
      this.menuCheckedKeys = readOnlyPermissionSelection(this.menuOptions, this.menuCheckedKeys, this.readOnlyTarget)
      this.$message.success('已设置只读勾选，保存后生效；其他角色已有的操作授权仍会合并生效')
    },
    onExpandMenu(expandedKeys) {
      this.menuExpandedKeys = expandedKeys
      this.autoExpandParent = false
    },
    // 所有菜单节点数据
    getMenuAllCheckedKeys() {
      // Half-checked ancestors are display state, not additional grants.
      return permissionTreeState(this.menuOptions, this.menuCheckedKeys).checked
    },
    handleCheckedTreeNodeAll(value) {
      if (value.target.checked) {
        this.menuCheckedKeys = allPermissionKeys(this.menuOptions)
      } else {
        this.menuCheckedKeys = []
      }
    },
    handleCheckedTreeExpand(value) {
      if (value.target.checked) {
        const treeList = this.menuOptions
        for (let i = 0; i < treeList.length; i++) {
          this.menuExpandedKeys.push(treeList[i].id)
        }
      } else {
        this.menuExpandedKeys = []
      }
    },
    // 树权限（父子联动）
    handleCheckedTreeConnect(value) {
      this.form.menuCheckStrictly = value.target.checked
    },
    /** 根据角色ID查询菜单树结构 */
    getRoleMenuTreeselect(roleId) {
      return roleMenuTree({ roleId: roleId, tenantAppId: this.$store.getters.tenantAppId }).then(response => {
        this.menuOptions = response.menus
        this.menuExpandedKeys = groupedPermissionTree(this.menuOptions).flatMap(node => [node.id])
        return response
      })
    },
    onCheck(checkedKeys, info) {
      this.menuCheckedKeys = changePermissionSelection(
        this.menuOptions, this.menuCheckedKeys, info.node.eventKey,
        info.checked, this.form.menuCheckStrictly, info.checked && !String(info.node.eventKey).startsWith('action:')
      )
    },
    onClose() {
      this.open = false
    },
    // 取消按钮
    cancel() {
      this.open = false
      this.reset()
    },
    // 表单重置
    reset() {
      if (this.$refs.menu !== undefined) {
        this.menuCheckedKeys = []
      }
      this.menuExpand = false
      this.menuNodeAll = false
      this.menuExpandedKeys = []
      this.autoExpandParent = false
      this.menuCheckedKeys = []
      this.readOnlyTarget = undefined
      this.form = {
        roleId: undefined,
        tenantModuleIds: [],
        menuCheckStrictly: true,
        dataScope: '5'
      }
    },
    /** 修改按钮操作 */
    handleUpdate(row) {
      this.reset()
      this.form.roleId = row.roleId
      this.formTitle = '角色模块'
      return this.getRoleMenuTreeselect(row.roleId).then(res => {
        this.superAdmin = Boolean(res.superAdmin)
        this.form.dataScope = res.dataScope || '5'
        this.menuCheckedKeys = permissionTreeState(this.menuOptions, res.checkedKeys).checked
        this.open = true
      })
    },
    /** 提交按钮 */
    submitForm: function () {
      this.$refs.form.validate(valid => {
        if (valid) {
          this.form.tenantModuleIds = this.getMenuAllCheckedKeys()
          addMenuPerm(this.form).then(response => {
            this.$message.success('修改成功', 3)
            this.open = false
            this.$emit('ok')
          })
        }
      })
    }
  }
}
</script>

<style scoped>
.readonly-tools{display:flex;gap:8px;margin-bottom:8px}.permission-help{color:#8590a2;font-size:12px;line-height:1.6}
</style>
