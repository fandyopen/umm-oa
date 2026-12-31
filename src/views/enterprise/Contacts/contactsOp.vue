/* 通讯录 */
<template>
  <div>
    <!-- 在组织架构 角色 管理员都没有的时候弹窗提示没有权限 -->
    <a-modal :visible="optionList.length === 0" :closable="false">
      <template slot="title">
        <a-icon type="smile" theme="twoTone" />
        温馨提醒
      </template>
      <template slot="footer">
        <a-button type="primary" @click="goIndex"> 返回首页 </a-button>
      </template>
      <p class="tw-text-[25px] tw-my-0 tw-mx-auto tw-text-center">您没有相关权限,请联系管理员授权</p>
    </a-modal>
    <div class="contacts-internal" :class="{ 'menu-is-collapsed': menuCollapsed }">
      <div class="layout-menu">
        <button type="button" class="menu-collapse-trigger" :title="menuCollapsed ? '展开左侧栏' : '收起左侧栏'" :aria-label="menuCollapsed ? '展开左侧栏' : '收起左侧栏'" @click="toggleMenuCollapsed">
          <a-icon :type="menuCollapsed ? 'right' : 'left'" />
        </button>
        <div class="menu-header">
          <a-radio-group button-style="solid" v-model="gvalue">
            <a-radio-button v-for="(item, index) in optionList" :key="index" :value="item">{{ item }}</a-radio-button>
          </a-radio-group>
        </div>
        <div class="menu-content" v-if="gvalue === '组织架构'">
          <div class="menu-type">成员</div>
          <div class="member-all">
            <a-menu class="member-menu" mode="inline" :selectedKeys="selectedKeys" @click="handleMemberMenu">
              <a-menu-item key="全部成员">
                <a-icon type="user" />
                全部成员
              </a-menu-item>
              <a-menu-item key="离职成员">
                <a-icon type="user" />
                离职成员
              </a-menu-item>
            </a-menu>
          </div>
          <div class="menu-type department-heading">
            <span>公司</span>
            <a-button v-if="departmentActions.add && companyInScope" type="link" size="small" icon="plus" title="新建部门" @click="openCreateDepartment">新建部门</a-button>
          </div>
          <a-menu class="member-menu company-direct-menu" mode="inline" :selectedKeys="selectedKeys" @click="handleCompanyDirectMenu">
            <a-menu-item key="公司直属成员">
              <a-icon type="user" />
              公司直属成员
            </a-menu-item>
          </a-menu>
          <department-tree :tree-data="treeData" :selected-keys="selectedTreeKeys" :actions="departmentActions" @select="treeNodeSelect" @add="openCreateChildDepartment" @edit="openEditDepartment" @delete="deleteDepartment" />
          <a-modal title="新建部门" :visible="createDepartmentVisible" :confirm-loading="savingDepartment" @ok="createDepartment" @cancel="createDepartmentVisible = false">
            <a-form-model :model="departmentForm" layout="vertical">
              <a-form-model-item label="部门名称" required><a-input v-model="departmentForm.deptName" :max-length="64" placeholder="请输入部门名称" @pressEnter="createDepartment" /></a-form-model-item>
              <a-form-model-item :label="departmentForm.parentDeptName ? '部门类型（继承上级）' : '部门类型'"
                ><a-radio-group v-model="departmentForm.deptType" :disabled="!!departmentForm.parentDeptName"
                  ><a-radio value="internal">内部部门</a-radio><a-radio value="outsourced">外包部门</a-radio></a-radio-group
                ></a-form-model-item
              >
            </a-form-model>
          </a-modal>
          <a-modal title="修改部门名称" :visible="editDepartmentVisible" @ok="saveDepartmentName" @cancel="editDepartmentVisible = false">
            <a-input v-model="editDepartmentName" placeholder="输入部门名称" allowClear @pressEnter="saveDepartmentName" />
          </a-modal>
        </div>
        <div class="menu-content" v-if="gvalue === '角色'">
          <div class="menu-type">
            角色分组
            <a-button type="link" size="small" v-if="roleActions.group_add" @click="createRoleGroup()">新建一级分组</a-button>
            <!-- 创建角色组弹窗 -->
            <a-modal :title="roleGroupParentName ? '新增子分组' : '新增角色分组'" width="450px" :visible="crg_Visible" :confirm-loading="savingRoleGroup" @ok="crg_handleOk" @cancel="crg_handleCancel">
              <p v-if="roleGroupParentName">上级分组：{{ roleGroupParentName }}</p><p>角色组名称</p>
              <a-input placeholder="输入角色组名称" :max-length="100" allowClear v-model="roleGroupName" @pressEnter="crg_handleOk" />
            </a-modal>
            <!-- 创建角色弹窗 -->
            <a-modal title="新建角色" width="450px" :visible="cr_Visible" :confirm-loading="savingRole" destroy-on-close @ok="cr_handleOk" @cancel="cr_handleCancel">
              <p>角色名称</p>
              <a-input ref="roleNameInput" placeholder="输入角色名称，回车创建" :max-length="64" allowClear v-model="roleName" @pressEnter="cr_handleOk" />
              <template v-if="canModule('roles', 'manage')"><p>数据范围</p><role-data-scope v-model="roleDataScope" /></template>
              <p>所属分组</p>
              <a-select v-model="selectRoleGroup" placeholder="选择角色组" class="tw-w-full">
                <a-select-option v-for="item in RoleGroupMenu" :value="item.id" :key="item.id"> {{ item.value }} </a-select-option>
              </a-select>
            </a-modal>
            <!-- 修改角色名称弹窗 -->
            <a-modal title="修改角色" width="450px" :visible="editRoleVisible" @ok="editRoleHandleOk" @cancel="editRoleHandleCancel">
              <a-input placeholder="输入新的角色名称" allowClear v-model="editRoleName" @pressEnter="editRoleHandleOk" />
              <template v-if="canModule('roles', 'manage')"><p>数据范围</p><role-data-scope v-model="editRoleDataScope" /></template>
            </a-modal>
            <!-- 修改角色组名称弹窗 -->
            <a-modal title="修改角色组名称" width="450px" :visible="editRoleGroupVisible" :confirm-loading="savingRoleGroup" @ok="editRoleGroupHandleOk" @cancel="editRoleGroupHandleCancel">
              <a-alert v-if="editRoleGroupUngrouped" type="info" show-icon message="保存后会建立普通分组，当前未分组角色整体归入其中，角色和权限保持不变。" class="tw-mb-3" />
              <a-input :max-length="100" placeholder="输入新的角色组名称" allowClear v-model="editRoleGroupName" @pressEnter="editRoleGroupHandleOk" />
            </a-modal>
          </div>
          <a-modal title="移出未分组角色" :visible="deleteUngroupedVisible" :confirm-loading="savingRoleGroup" @ok="deleteUngroupedConfirm" @cancel="deleteUngroupedVisible = false">
            <a-alert type="info" show-icon message="未分组是系统收纳区。选择接收分组后，角色将整体移入该组，此节点自动消失；角色、成员和权限均保留。" class="tw-mb-3" />
            <a-select v-model="ungroupedTargetId" placeholder="选择接收分组" class="tw-w-full">
              <a-select-option v-for="group in realRoleGroupOptions" :key="group.groupId" :value="group.groupId">{{ group.pathName }}</a-select-option>
              <a-select-option value="__NEW__">新建接收分组</a-select-option>
            </a-select>
            <a-input v-if="ungroupedTargetId === '__NEW__'" v-model="ungroupedTargetName" :max-length="100" placeholder="输入新分组名称" class="tw-mt-3" />
          </a-modal>
          <role-group-tree :actions="roleActions" :groups="RoleMenuTree" :selected-role-id="roleMenuId" @select-role="selectRole" @create-role="createRole" @add="createRoleGroup" @edit="openEditRoleGroup" @delete="requestDeleteRoleGroup" @edit-role="openEditRole" @delete-role="role => deleteRole(role.roleId, role.roleName)" />
        </div>
        <div class="menu-content" v-if="gvalue === '管理员'">
          <div class="menu-type">超级管理员</div>
          <div class="member-all">
            <a-menu class="member-menu" mode="inline" :selectedKeys="selectedKeys_AdminMenu">
              <a-menu-item key="超级管理员" title="超级管理员">
                <a-icon type="user" />
                超级管理员
              </a-menu-item>
            </a-menu>
          </div>
        </div>
      </div>
      <!-- 成员 -->
      <div class="layout-content" v-if="gvalue === '组织架构'">
        <MemberElement
          :configured-action-submitter="submitConfiguredAction"
          :module-action-guard="checkModuleAction"
          :module-action-visible="showModuleAction"
          :module-meta="moduleContexts.members"
          :hide-department-name-actions="true"
          :allow-role-management="true"
          v-if="selectedKeys.includes('全部成员') || selectedKeys.includes('离职成员') || selectedKeys.includes('公司直属成员') || deptId"
          :title="mTitle"
          :deptId="deptId"
          :company-direct="companyDirect"
          @clearDeptId="clearDeptId"
          :treeNodeData="treeNodeData"
          @saveSuccess="saveSuccess"
        />
      </div>
      <!-- 角色 -->
      <div class="layout-content" v-if="gvalue === '角色'">
        <RoleElement :can-edit-role="roleActions.role_edit" :title="rtitle" :roleMenuId="roleMenuId" :can-assign="canModule('members', 'assign_roles')" @modifySuccess="modifySuccess" />
      </div>
      <!-- 管理员 -->
      <div class="layout-content" v-if="gvalue === '管理员'">
        <AdminElement :title="atitle" />
      </div>
    </div>
  </div>
</template>

<script>
import { withModuleContexts } from '/src/utils/moduleContext.js'
import MemberElement from '../components/memberElement/index.vue'
import DepartmentTree from '/src/components/DepartmentTree/index.vue'
import RoleGroupTree from '/src/components/RoleGroupTree/index.vue'
import { roleGroupOptions } from '/src/utils/roleGroups.js'
import RoleElement from '../components/roleElement/index.vue'
import RoleDataScope from '/src/components/RoleDataScope/index.vue'
import AdminElement from '../components/adminElement/index.vue'
import { getTreeMenu, editDeptName, insertRole, updateRole, updateRoleGroup, getRoleByAdmin, addSystemDepchild } from '/src/api/enterprise/index.js'
import { delDept } from '/src/api/system/dept.js'
import { delSaasRole, delRoleGroup } from '/src/api/system/role.js'

export default {
  mixins: [withModuleContexts({ members: { component: 'enterprise/Contacts/contactsOp', label: '组织机构' }, roles: { component: 'enterprise/modulePerms/index', label: '角色权限' }, employees: { component: 'enterprise/hr/employees', label: '员工档案' } })],
  name: 'ContactsOp',
  components: { MemberElement, DepartmentTree, RoleGroupTree, RoleElement, RoleDataScope, AdminElement },
  data() {
    return {
      // 岗位
      /* 岗位选中节点 */
      selectedPostTreeKeys: [],
      /* 岗位 */
      treePostData: [],
      /* 岗位 tree 字段 */
      replacePostFields: { title: 'postName', key: 'postId' },
      selectedPostKeys: ['全部成员'],
      /* 岗位ID */
      localPostId: null,
      /* 岗位树节点数据 */
      treeNodePostData: {},
      /* 左侧栏收起状态 */
      menuCollapsed: false,
      gvalue: '',
      optionList: ['组织架构', '角色', '管理员'],
      memberTitle: '',
      /* 部门 */
      treeData: [],
      companyDeptId: null,
      companyInScope: false,
      editDepartmentVisible: false,
      editDepartmentId: null,
      editDepartmentName: '',
      createDepartmentVisible: false,
      savingDepartment: false,
      departmentForm: { deptName: '', deptType: 'internal' },
      mTitle: '',
      /* 部门ID */
      deptId: null,
      companyDirect: false,
      selectedKeys: ['全部成员'],
      /* 部门选中节点 */
      selectedTreeKeys: [],
      /* 树节点数据 */
      treeNodeData: {},
      /* 创建角色组弹窗 */
      crg_Visible: false,
      /* 创建角色弹窗 */
      cr_Visible: false,
      /* 修改角色名称弹窗 */
      editRoleVisible: false,
      editRoleId: null,
      editRoleName: '',
      editRoleDataScope: '5',
      roleDataScope: '5',
      /* 修改角色组名称弹窗 */
      editRoleGroupVisible: false,
      editRoleGroupId: null,
      editRoleGroupName: '',
      /* 角色组树菜单 */
      RoleMenuTree: [],
      /* 角色树选中 */
      selectedKeysRole: [],
      /* 新建角色组名称 */
      roleGroupName: null,
      roleGroupParentId: 0,
      roleGroupParentName: '',
      roleGroupParentUngrouped: false,
      editRoleGroupUngrouped: false,
      savingRoleGroup: false,
      deleteUngroupedVisible: false,
      ungroupedTargetId: null,
      ungroupedTargetName: '',
      /* 新建角色 */
      roleName: null,
      savingRole: false,
      /* 角色组菜单 */
      RoleGroupMenu: [],
      rtitle: '',
      /* 选中角色ID */
      roleMenuId: null,
      /* 选中目标分组 */
      selectRoleGroup: null,
      selectedKeys_AdminMenu: ['超级管理员'],
      atitle: '超级管理员'
    }
  },
  methods: {
    toggleMenuCollapsed() {
      this.menuCollapsed = !this.menuCollapsed
      window.localStorage.setItem('enterprise-contacts-menu-collapsed', this.menuCollapsed ? '1' : '0')
    },
    handleOrgTab() {
      if (!this.isEmpty(this.localPostId)) {
        this.clearMemberSelectedKeys()
        this.clearDeptSelectedKeys()
      }
      if (!this.isEmpty(this.deptId)) {
        this.clearMemberSelectedKeys()
        this.clearPostSelectedKeys()
      }
    },
    // 返回首页
    goIndex() {
      this.$router.push('/index')
    },
    // 根据权限去掉相应模块 => 更新optionList里面的内容
    toshow() {
      const perms = this.$store.getters.userPermission || {}
      const globalPermissions = this.$store.getters.permissions || []
      const isSuperAdmin = (this.$store.getters.roles || []).includes('admin') || globalPermissions.includes('*:*:*') || perms.is_admin || perms.is_owner
      const teamReadPerms = isSuperAdmin || perms.has_team_read_perms
      const roleReadPerms = isSuperAdmin || perms.has_role_read_perms
      // 先判断有没有管理员这个模块
      if (!isSuperAdmin) {
        this.optionList.splice(
          this.optionList.findIndex(item => item === '管理员'),
          1
        )
        if (!teamReadPerms) {
          this.optionList.splice(
            this.optionList.findIndex(item => item === '组织架构'),
            1
          )
          if (!roleReadPerms) {
            this.optionList.splice(
              this.optionList.findIndex(item => item === '角色'),
              1
            )
          }
        } else if (!roleReadPerms) {
          this.optionList.splice(
            this.optionList.findIndex(item => item === '角色'),
            1
          )
          if (!teamReadPerms) {
            this.optionList.splice(
              this.optionList.findIndex(item => item === '组织架构'),
              1
            )
          }
        }
      } else {
        if (!teamReadPerms) {
          this.optionList.splice(
            this.optionList.findIndex(item => item === '组织架构'),
            1
          )
          if (!roleReadPerms) {
            this.optionList.splice(
              this.optionList.findIndex(item => item === '角色'),
              1
            )
          }
        } else if (!roleReadPerms) {
          this.optionList.splice(
            this.optionList.findIndex(item => item === '角色'),
            1
          )
          if (!teamReadPerms) {
            this.optionList.splice(
              this.optionList.findIndex(item => item === '组织架构'),
              1
            )
          }
        }
      }
    },
    // 全部成员
    handleMemberMenu({ key }) {
      this.mTitle = key
      this.selectedKeys[0] = key
      this.selectedTreeKeys = []
      this.treeNodeData = {}
      this.companyDirect = false
      this.deptId = null
    },
    handleCompanyDirectMenu() {
      this.mTitle = '公司直属成员'
      this.selectedKeys = ['公司直属成员']
      this.selectedTreeKeys = []
      this.treeNodeData = {}
      this.companyDirect = true
      this.deptId = null
    },
    /* 点击树节点 */
    treeNodeSelect(expandedKeys, { selected, node }) {
      if (selected) {
        this.selectedTreeKeys = expandedKeys
        this.mTitle = node.dataRef ? node.dataRef.label : node.title
        this.companyDirect = false
        // 全部成员、离职成员
        this.clearMemberSelectedKeys()
        // 岗位树
        this.clearPostSelectedKeys()
        this.deptId = expandedKeys[0]
        /* 树节点 */
        this.treeNodeData = node
      }
    },
    openEditDepartment(department) {
      this.editDepartmentId = department.id
      this.editDepartmentName = department.label
      this.editDepartmentVisible = true
    },
    openCreateDepartment() {
      if (!this.companyDeptId) return this.$message.warning('公司组织信息尚未加载，请刷新后重试')
      this.departmentForm = { deptName: '', deptType: 'internal', parentId: this.companyDeptId, parentDeptName: '' }
      this.createDepartmentVisible = true
    },
    openCreateChildDepartment(department) {
      const parentId = Number(department?.id || department?.deptId)
      if (!parentId) return this.$message.warning('无法识别上级部门，请刷新后重试')
      this.departmentForm = {
        deptName: '',
        deptType: department.deptType === 'outsourced' ? 'outsourced' : 'internal',
        parentId,
        parentDeptName: department.label || department.deptName || ''
      }
      this.createDepartmentVisible = true
    },
    async createDepartment() {
      if (this.savingDepartment) return
      const deptName = (this.departmentForm.deptName || '').trim()
      if (!deptName) return this.$message.warning('部门名称不能为空')
      this.savingDepartment = true
      try {
        const parentId = this.departmentForm.parentId || this.companyDeptId
        if (!parentId) return this.$message.warning('公司组织信息尚未加载，请刷新后重试')
        const res = await addSystemDepchild({ parentId, deptName, deptType: this.departmentForm.deptType || 'internal' })
        if (res.code !== 200) return
        this.createDepartmentVisible = false
        await this.initTreeMenuList(true)
        this.$message.success('部门创建成功')
      } finally {
        this.savingDepartment = false
      }
    },
    saveDepartmentName() {
      const label = (this.editDepartmentName || '').trim()
      if (!label) {
        return this.$message.warning('部门名称不能为空')
      }
      return editDeptName({ deptId: this.editDepartmentId, deptName: label }).then(res => {
        if (res.code === 200) {
          if (String(this.deptId) === String(this.editDepartmentId)) this.mTitle = label
          this.editDepartmentVisible = false
          this.initTreeMenuList(true)
          this.$message.success('部门名称修改成功')
        }
      })
    },
    deleteDepartment(department) {
      this.$antdconfirm({
        title: `确定删除部门“${department.label}”吗？`,
        content: '删除前请确认该部门没有下属部门或成员。',
        onOk: () =>
          delDept(department.id).then(res => {
            if (res.code === 200) {
              if (String(this.deptId) === String(department.id)) {
                this.deptId = null
                this.mTitle = '全部成员'
                this.selectedTreeKeys = []
                this.treeNodeData = {}
                this.selectedKeys = ['全部成员']
              }
              this.initTreeMenuList(true)
              this.$message.success('删除成功')
            }
          })
      })
    },
    /* 点击岗位树节点 */
    treeNodePostSelect(expandedKeys, { selected, node }) {
      if (selected) {
        this.selectedPostTreeKeys = expandedKeys
        this.mTitle = node.title
        // 全部成员、离职成员
        this.clearMemberSelectedKeys()
        // 部门树
        this.clearDeptSelectedKeys()
        this.localPostId = expandedKeys[0]
        /* 岗位树节点 */
        this.treeNodePostData = node
      }
    },
    // 清理全部成员、离职成员
    clearMemberSelectedKeys() {
      // 全部成员、离职成员
      this.selectedKeys = ['']
    },
    // 清理部门树选择
    clearDeptSelectedKeys() {
      // 部门树
      this.selectedTreeKeys = ['']
      // 清空部门树id
      this.deptId = null
    },
    // 清理岗位树选择
    clearPostSelectedKeys() {
      // 岗位树
      this.selectedPostTreeKeys = ['']
      // 清空岗位树id
      this.localPostId = null
    },
    /* 清除部门ID */
    clearDeptId() {
      this.deptId = null
    },
    /* 请求部门菜单 */
    initTreeMenuList(refresh = false) {
      /* 部门 */
      if (!refresh && this.gvalue === '组织架构') {
        this.handleMemberMenu({ key: '全部成员' })
      }
      return getTreeMenu().then(res => {
        const roots = res.data || []
        const company = roots.find(node => node.companyRoot === true)
        this.companyInScope = company?.inScope === true
        this.companyDeptId = Number(res.companyDeptId || company?.id) || null
        this.treeData = company ? company.children || [] : roots
      })
    },
    /* 添加子部门成功回调 */
    saveSuccess() {
      this.initTreeMenuList(true)
    },
    /* 新增角色组 */
    createRoleGroup(parent = null) {
      this.roleGroupParentId = Number(parent?.groupId) || 0
      this.roleGroupParentName = parent?.groupName || ''
      this.roleGroupParentUngrouped = !!parent?.ungrouped
      this.crg_Visible = true
      this.roleGroupName = null
    },
    /* 新增角色 */
    createRole(group = null) {
      this.roleDataScope = '5'
      this.roleName = ''
      this.selectRoleGroup = Number(group?.groupId) || 0
      const groups = roleGroupOptions(this.RoleMenuTree)
      if (!groups.some(g => Number(g.groupId) === 0)) groups.push({ groupId: 0, pathName: '未分组角色' })
      this.RoleGroupMenu = groups.map(g => ({ id: g.groupId, value: g.pathName }))
      this.cr_Visible = true
      this.$nextTick(this.focusRoleName)
    },
    focusRoleName() {
      // The modal renders its input through a portal on the following update.
      this.$nextTick(() => { if (this.cr_Visible) this.$refs.roleNameInput?.focus() })
    },
    selectRole(role) {
      this.selectedKeysRole = [role.roleId]
      this.rtitle = role.roleName
      this.roleMenuId = role.roleId
    },
    /* 角色树菜单选中回调 */
    onSelectRole(keys, { selected, node }) {
      if (!selected || keys.length === 0) {
        return
      }
      this.selectedKeysRole = keys
      this.rtitle = node.title
      this.roleMenuId = keys[0]
    },
    /* 打开角色名称修改 */
    openEditRole(role) {
      this.editRoleDataScope = role.dataScope || '5'
      this.editRoleId = role.roleId
      this.editRoleName = role.roleName
      this.editRoleVisible = true
    },
    /* 提交角色名称修改 */
    editRoleHandleOk() {
      const roleName = (this.editRoleName || '').trim()
      if (!roleName) {
        return this.$message.warning('角色名称不能为空')
      }
      return updateRole({ roleId: this.editRoleId, roleName, dataScope: this.editRoleDataScope }).then(res => {
        if (res.code === 200) {
          if (this.roleMenuId === this.editRoleId) {
            this.rtitle = roleName
          }
          this.editRoleVisible = false
          this.initRoleList(this.editRoleId)
          this.editRoleName = ''
          return this.$message.success('角色修改成功')
        }
      })
    },
    editRoleHandleCancel() {
      this.editRoleVisible = false
      this.editRoleId = null
      this.editRoleName = ''
    },
    /* 打开角色组名称修改 */
    openEditRoleGroup(group) {
      this.editRoleGroupUngrouped = !!group.ungrouped
      this.editRoleGroupId = group.groupId
      this.editRoleGroupName = group.groupName
      this.editRoleGroupVisible = true
    },
    /* 提交角色组名称修改 */
    async editRoleGroupHandleOk() {
      if (this.savingRoleGroup) return
      const groupName = (this.editRoleGroupName || '').trim()
      if (!groupName) return this.$message.warning('角色组名称不能为空')
      this.savingRoleGroup = true
      try {
        const res = await updateRoleGroup({ groupId: this.editRoleGroupId, groupName, fromUngrouped: this.editRoleGroupUngrouped })
        if (res.code !== 200) return
        this.editRoleGroupVisible = false
        await this.initRoleList(this.roleMenuId)
        this.$message.success('角色组名称修改成功')
      } finally { this.savingRoleGroup = false }
    },
    editRoleGroupHandleCancel() {
      this.editRoleGroupVisible = false
      this.editRoleGroupId = null
      this.editRoleGroupName = ''
    },
    /* 删除角色 */
    deleteRole(id, name) {
      this.$antdconfirm({
        title: '删除确认',
        content: `确定永久删除角色“${name}”吗？该角色的成员关联及权限配置也会一并删除。`,
        onOk: () => {
          if (id === null) {
            return this.$message.warning('请选择角色')
          }
          return delSaasRole(id).then(res => {
            if (res.code === 200) {
              this.initRoleList(this.roleMenuId)
              return this.$message.success('删除成功')
            }
          })
        }
      })
    },
    requestDeleteRoleGroup(group) {
      if (!group.ungrouped) return this.deleteRoleGroup(group.groupId, group.groupName)
      this.ungroupedTargetId = this.realRoleGroupOptions[0]?.groupId || '__NEW__'
      this.ungroupedTargetName = ''
      this.deleteUngroupedVisible = true
    },
    async deleteUngroupedConfirm() {
      if (this.savingRoleGroup) return
      if (!this.ungroupedTargetId) return this.$message.warning('请选择接收分组')
      if (this.ungroupedTargetId === '__NEW__' && !(this.ungroupedTargetName || '').trim()) return this.$message.warning('请输入接收分组名称')
      this.savingRoleGroup = true
      try {
        let target = this.ungroupedTargetId
        if (target === '__NEW__') {
          const created = await updateRoleGroup({ groupName: this.ungroupedTargetName.trim(), parentId: 0 })
          if (created.code !== 200) return
          target = created.data
        }
        const response = await delRoleGroup(0, target)
        if (response.code !== 200) return
        this.deleteUngroupedVisible = false
        await this.initRoleList(this.roleMenuId)
        this.$message.success('角色已移入接收分组，原未分组节点已清空')
      } finally { this.savingRoleGroup = false }
    },
    /* 删除角色组 */
    deleteRoleGroup(id, name) {
      this.$antdconfirm({
        title: '删除确认',
        content: `删除“${name}”角色组后，子分组会上移一级，组内角色移至上级分组（顶级角色移至未分组）。角色、成员及权限均保留。是否继续？`,
        onOk: () => {
          if (id === null) {
            return this.$message.warning('请选择角色组')
          }
          return delRoleGroup(id).then(res => {
            if (res.code === 200) {
              this.initRoleList()
              return this.$message.success('删除成功')
            }
          })
        }
      })
    },
    /* 查询角色组和角色 */
    initRoleList(preferredRoleId = null) {
      return getRoleByAdmin().then(res => {
        this.RoleMenuTree = res.data.roleGroups
        const roles = this.RoleMenuTree.reduce((items, group) => items.concat(group.roles || []), [])
        const selectedRole = roles.find(role => String(role.roleId) === String(preferredRoleId)) || roles[0]
        this.selectedKeysRole = selectedRole ? [selectedRole.roleId] : []
        this.rtitle = selectedRole ? selectedRole.roleName : ''
        this.roleMenuId = selectedRole ? selectedRole.roleId : null
      })
    },
    /* 创建角色组提交 */
    async crg_handleOk() {
      if (this.savingRoleGroup) return
      const groupName = (this.roleGroupName || '').trim()
      if (!groupName) return this.$message.warning('角色组名称不能为空')
      this.savingRoleGroup = true
      try {
        const res = await updateRoleGroup({ groupName, parentId: this.roleGroupParentId, parentUngrouped: this.roleGroupParentUngrouped })
        if (res.code !== 200) return
        await this.initRoleList(this.roleMenuId)
        this.crg_Visible = false
        this.$message.success('角色分组创建成功')
      } finally { this.savingRoleGroup = false }
    },
    /* 关闭 */
    crg_handleCancel() {
      this.crg_Visible = false
    },
    /* 创建角色提交 */
    async cr_handleOk(event) {
      if (this.savingRole || event?.isComposing || event?.target?.composing) return
      const roleName = (this.roleName || '').trim()
      if (!roleName || this.selectRoleGroup === null || this.selectRoleGroup === undefined) return this.$message.warning('角色和分组不能为空')
      this.savingRole = true
      try {
        const res = await insertRole({ roleName, groupId: this.selectRoleGroup, dataScope: this.roleDataScope })
        if (res.code !== 200) return
        this.cr_Visible = false
        this.roleName = null
        this.selectRoleGroup = null
        await this.initRoleList(res.data)
        this.$message.success('角色创建成功')
      } finally { this.savingRole = false }
    },
    /* 修改角色名称回调 */
    modifySuccess() {
      this.initRoleList()
    },
    /* 目标分组回调 */
    handleChange(value) {
      this.selectRoleGroup = value
    },
    /* 关闭 */
    cr_handleCancel() {
      if (this.savingRole) return
      this.cr_Visible = false
      this.selectRoleGroup = null
    }
  },
  computed: {
    realRoleGroupOptions() { return roleGroupOptions(this.RoleMenuTree).filter(g => !g.ungrouped) },
    roleActions() {
      return Object.fromEntries(['role_add','role_edit','role_delete','group_add','group_edit','group_delete'].map(code => [code,this.canModule('roles',code)]))
    },
    departmentActions() {
      return { add: this.canModule('members', 'dept_add'), edit: this.canModule('members', 'dept_edit'), remove: this.canModule('members', 'dept_delete') }
    }
  },
  created() {
    this.menuCollapsed = window.localStorage.getItem('enterprise-contacts-menu-collapsed') === '1'
    this.toshow()
    this.gvalue = this.optionList[0]
    this.initTreeMenuList()
  },
  watch: {
    gvalue(data) {
      if (data === '组织架构') {
        this.handleOrgTab()
        this.initTreeMenuList(true)
      }
      if (data === '角色') {
        this.initRoleList()
      }
      if (data === '管理员') {
        /* 默认选中固定超级管理员 */
        this.selectedKeys_AdminMenu = ['超级管理员']
        this.atitle = '超级管理员'
      }
    }
  },
  beforeDestroy() {
    this.clearMemberSelectedKeys()
    this.clearDeptSelectedKeys()
    this.clearPostSelectedKeys()
  }
}
</script>

<style lang="less" scoped>
@import './index.less';
.department-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding-right: 8px;
}
.role-tree-title {
  position: relative;
  display: block;
  width: 100%;
  height: 32px;
  padding-right: 54px;
  line-height: 32px;
  min-width: 0;
  box-sizing: border-box;

  .role-tree-label {
    display: block;
    min-width: 0;
    overflow: hidden;
    white-space: nowrap;
    text-overflow: ellipsis;
  }

  .role-tree-actions {
    position: absolute;
    top: 0;
    right: 2px;
    bottom: 0;
    display: inline-flex;
    align-items: center;
    gap: 12px;
    margin: 0;
    opacity: 0;
    visibility: hidden;
    pointer-events: none;
    transition: opacity 0.15s ease;

    i {
      width: 18px;
      line-height: 32px;
      text-align: center;
    }

    i:hover {
      color: #1890ff;
    }
  }

  &:hover .role-tree-actions {
    opacity: 1;
    visibility: visible;
    pointer-events: auto;
  }
}

.roleMenu {
  overflow-x: hidden;

  ::v-deep .ant-tree,
  ::v-deep .ant-tree li {
    width: 100%;
    box-sizing: border-box;
  }

  ::v-deep .ant-tree li .ant-tree-node-content-wrapper {
    width: calc(100% - 28px);
    height: 32px;
    padding: 0 6px;
    line-height: 32px;
    overflow: hidden;
    vertical-align: top;
    box-sizing: border-box;
  }

  ::v-deep .ant-tree-title {
    display: block;
    width: 100%;
  }
}
</style>
