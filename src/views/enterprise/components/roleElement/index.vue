<template>
  <div class="role-content">
    <div class="role-content-head">
      <div class="head-name">{{ roleTitel }}</div>
      <div class="role-edit-btn">
        <a-popover v-if="canEditRole" placement="bottom" title="调整分组" v-model="adjustVisible" trigger="click">
          <template slot="content">
            <div class="roleMenu">
              <h3 class="msg">请选择目标分组</h3>
              <ul class="menu-Wallperpar">
                <li :class="current === index ? 'active' : ''" class="menuItem" v-for="(item, index) in roleGroupTree" :key="index" @click="handlerCurrent(item, index)">
                  <span class="folderIcon">
                    <a-icon type="folder" theme="filled" />
                  </span>
                  <span class="menuName">{{ item.pathName || item.groupName }}</span>
                  <span class="circleIcon">
                    <a-icon type="check-circle" theme="filled" />
                  </span>
                </li>
              </ul>
            </div>
            <div class="role-ele-confirmBtn">
              <a-button class="abtn" @click="adjustConfirm(0)"> 取消 </a-button>
              <a-button class="abtn" type="primary" @click="adjustConfirm(1)"> 确认 </a-button>
            </div>
          </template>
          <a-button type="link" @click="adjustCallback"> 调整分组 </a-button>
        </a-popover>
      </div>
    </div>
    <div class="role-btn-pane">
      <div class="btn-group">
        <a-button v-if="canAssignSelectedRole" @click="addRangebtn">添加成员</a-button>
        <a-button v-if="canAssignSelectedRole" :disabled="!selectedRowKeys.length" @click="batchDelete">批量移出角色</a-button>
      </div>
      <div class="search-input">
        <a-input-search size="small" placeholder="搜索成员" class="tw-w-[200px]" allow-clear @search="onSearch" />
      </div>
    </div>
    <div class="role-table">
      <!-- 数据表格 -->
      <s-table ref="table" size="default" rowKey="userId" :columns="columns" :data="loadData" :row-selection="rowSelection">
        <span slot="action" slot-scope="text, record, index">
          <a-button v-if="canAssignSelectedRole && Number(record.userId) !== 1" type="link" @click="deleteMember(text, record, index)">移出角色</a-button>
        </span>
      </s-table>
    </div>
    <!-- 添加成员弹窗 -->
    <a-modal destroyOnClose title="成员列表" width="600px" :visible="visible" @ok="handleOk" @cancel="handleCancel">
      <MemberSelect @checkedList="checkedList" />
    </a-modal>
  </div>
</template>

<script lang="jsx">
import { getAssignableMemberRoles } from '/src/api/system/user.js'
import { roleGroupOptions } from '/src/utils/roleGroups.js'
import { STable } from '/src/components/index.js'
import MemberSelect from '../memberSelect/index.vue'
import { getRoleMemberList, addRoleinMember, deleteRoleinMember, updateRole, getRoleListClass } from '/src/api/enterprise/index.js'

export default {
  props: {
    canEditRole: { type: Boolean, default: false },
    canAssign: { type: Boolean, default: false },
    title: {
      type: String,
      default: ''
    },
    roleMenuId: {
      type: [String, Number],
      default: -1
    }
  },
  components: { STable, MemberSelect },
  data() {
    return {
      /* 调整分组 */
      adjustVisible: false,
      assignableRoles: [],
      columns: [
        {
          title: '姓名',
          dataIndex: 'nickName',
          ellipsis: true
        },
        {
          title: '部门',
          dataIndex: 'dept',
          ellipsis: true,
          customRender: (text, record) => {
            if (record.dept.deptName) {
              return record.dept.deptName
            } else {
              return ''
            }
          }
        },
        {
          title: '',
          width: 100,
          align: 'center',
          scopedSlots: { customRender: 'action' }
        }
      ],
      /* 表格查询参数 */
      UserListParams: {
        roleId: ''
      },
      // 加载数据方法 必须为 Promise 对象
      loadData: param => {
        this.UserListParams.roleId = this.roleId
        this.UserListParams = Object.assign(this.UserListParams, param)
        return this.changeTableData(this.UserListParams)
      },
      selectedRowKeys: [],
      selectedRows: [],
      visible: false,
      /* 选中的人员 */
      intoCheckedData: [],
      // 角色id
      roleId: -1,
      /* 角色组 */
      roleGroupTree: [],
      /** 角色titel */
      roleTitel: '',
      current: -1,
      groupId: null
    }
  },
  methods: {
    /* 调整部门btn */
    adjustConfirm(v) {
      if (v === 1) {
        if (this.groupId === null || this.groupId === undefined) return this.$message.warning('请选择目标分组')
        return updateRole({ groupId: this.groupId, roleId: this.roleId }).then(res => {
          if (res.code === 200) {
            this.adjustVisible = false
            this.current = -1
            this.$emit('modifySuccess')
            return this.$message.success('修改成功')
          }
        })
      } else {
        this.adjustVisible = false
      }
    },
    /* 调整分组回调 */
    adjustCallback() {
      /* 查询角色组 */
      getRoleListClass().then(res => {
        const groups = roleGroupOptions(res.data)
        if (!groups.some(g => Number(g.groupId) === 0)) groups.push({ groupId: 0, pathName: '未分组角色' })
        this.roleGroupTree = groups
        this.groupId = null
        this.current = -1
      })
    },
    /* 搜索 */
    onSearch(val) {
      this.$refs.table.refresh()
    },
    /* 表格数据 */
    changeTableData(param) {
      return getRoleMemberList(param).then(res => {
        return {
          data: res.rows,
          totalCount: res.total,
          pageNum: param.pageNum,
          pageSize: param.pageSize
        }
      })
    },
    /* 表格多选 */
    onSelectChange(selectedRowKeys, selectedRows) {
      this.selectedRowKeys = selectedRowKeys
      this.selectedRows = selectedRows
    },
    /* 添加成员 */
    addRangebtn() {
      if (this.isEmpty(this.UserListParams.roleId)) {
        return this.$message.warning('选择角色在添加成员')
      } else {
        this.visible = true
      }
    },
    /* 添加成员提交 */
    handleOk() {
      return addRoleinMember({ roleId: this.roleId, userIds: this.intoCheckedData }).then(res => {
        if (res.code === 200) {
          this.visible = false
          this.$message.success('添加成功')
          this.$refs.table.refresh()
        }
      })
    },
    /* 取消 */
    handleCancel() {
      this.visible = false
    },
    /* 单个删除人员 */
    deleteMember(text, record, index) {
      const id = [record.userId]
      this.$antdconfirm({
        title: '您是否要移除所选成员？',
        content: h => <div>移除成员会同时移除所选成员的当前角色身份，但不会在通讯录中删除所选成员</div>,
        onOk: () => {
          return deleteRoleinMember({ roleId: this.roleMenuId, userIds: id }).then(res => {
            if (res.code === 200) {
              this.$refs.table.refresh()
              this.$message.success('删除成功')
            }
          })
        }
      })
    },
    /* 批量删除人员 */
    batchDelete() {
      this.$antdconfirm({
        title: '您是否要移除所选成员？',
        content: h => <div>移除成员会同时移除所选成员的当前角色身份，但不会在通讯录中删除所选成员</div>,
        onOk: () => {
          return deleteRoleinMember({ roleId: this.roleId, userIds: this.selectedRowKeys }).then(res => {
            if (res.code === 200) {
              this.$refs.table.refresh()
              this.$message.success('删除成功')
            }
          })
        }
      })
    },
    /* 人员组件选中的人员回调 */
    checkedList(data) {
      this.intoCheckedData = data
    },
    /* 处理当前选中的分组 */
    handlerCurrent(item, index) {
      this.groupId = item.groupId
      this.current = index
    }
  },
  computed: {
    canAssignSelectedRole() {
      return this.canAssign && this.assignableRoles.some(role => Number(role.roleId) === Number(this.roleId))
    },
    rowSelection() {
      if (!this.canAssignSelectedRole) return null
      return {
        selectedRowKeys: this.selectedRowKeys,
        onChange: this.onSelectChange,
        getCheckboxProps: row => ({ props: { disabled: Number(row.userId) === 1 } })
      }
    }
  },
  mounted() {},
  created() {
    this.roleTitel = this.title
    this.roleId = this.roleMenuId ? this.roleMenuId : -1
  },
  watch: {
    canAssign: {
      immediate: true,
      async handler(enabled) {
        this.assignableRoles = []
        if (enabled) this.assignableRoles = (await getAssignableMemberRoles()).data || []
      }
    },
    roleMenuId(data) {
      this.selectedRowKeys = []
      this.selectedRows = []
      this.roleId = data
      this.$refs.table.refresh()
    },
    title(val) {
      this.roleTitel = val
    }
  }
}
</script>

<style lang="less" scoped>
@import './index.less';
</style>
