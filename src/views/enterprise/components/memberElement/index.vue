<template>
  <div>
    <div class="depart-info">
      <div class="depart-name">
        <span class="depart-title">{{ userTitle }}</span>
        <span class="member-count">{{ memberCount }} 人</span>
        <span v-if="deptId && !companyDirect" class="tw-text-xs tw-text-gray-500">包含下级部门</span>
      </div>
      <div class="depart-operate" v-if="!readOnlyDepartments && deptId && title !== '全部成员' && title !== '离职成员'">
        <a-popover v-if="!hideDepartmentNameActions" trigger="click" v-model="visible">
          <template slot="content">
            <div class="editNameInput">
              <a-input placeholder="修改名称" v-model="editNameVal" />
            </div>
            <div class="editNameBtn">
              <a-button @click="editDepName(0)"> 取消 </a-button>
              <a-button type="primary" @click="editDepName(1)"> 确认 </a-button>
            </div>
          </template>
          <a-button type="link">修改名称</a-button>
        </a-popover>
        <a-divider v-if="!hideDepartmentNameActions" type="vertical" />
        <a-popover v-if="!hideDepartmentNameActions" trigger="click">
          <template slot="content">
            <div class="editNameBtn">
              <a-button @click="deleteDept(false)"> 取消 </a-button>
              <a-button type="primary" @click="deleteDept(true)"> 确认 </a-button>
            </div>
          </template>
          <a-button type="link">删除部门</a-button>
        </a-popover>
      </div>
    </div>
    <div class="member-btn-pane">
      <div class="btn-group">
        <template v-if="title !== '离职成员'">
          <a-button ghost type="primary" @click="inviteMembers" v-hasModuleAction="{ ...moduleMeta, actionCode: 'invite', allowUnresolved: !!moduleActionGuard }" :loading="!!moduleActionBusy.inviteMembers"> 邀请成员 </a-button>
          <a-popover placement="bottom" :trigger="[]" :visible="adjusDepVisible">
            <template slot="content">
              <div class="setDepTree">
                <SelectDepartmentElement v-if="adjusDepVisible" :multiple="false" :treeData="adjusDepTreeData" :replaceFields="adjusReplaceFields" @returnData="returnAdjusData" />
                <small>选择“公司直属成员”后，员工将不再归属具体部门。</small>
              </div>
              <div class="editNameBtn">
                <a-button @click="adjusting(0)"> 取消 </a-button>
                <a-button type="primary" @click="adjusting(1)"> 确认 </a-button>
              </div>
            </template>
            <a-button ghost type="primary" @click="initAdjusDepTreeData" v-hasModuleAction="{ ...moduleMeta, actionCode: 'transfer', allowUnresolved: !!moduleActionGuard }" :loading="!!moduleActionBusy.initAdjusDepTreeData"
              >调整部门</a-button
            >
          </a-popover>
          <a-button ghost type="primary" @click="mitosis" v-hasModuleAction="{ ...moduleMeta, actionCode: 'dismiss', allowUnresolved: !!moduleActionGuard }" :loading="!!moduleActionBusy.mitosis"> 转为离职 </a-button>
        </template>
        <a-button v-if="moduleActionVisible && moduleActionVisible('employees', 'export')" icon="export" :loading="exportingEmployees" @click="exportEmployees">导出员工信息</a-button>
        <a-button v-if="moduleActionVisible && moduleActionVisible('employees', 'profile_import')" icon="import" @click="openEmployeeImport">导入员工信息</a-button>
      </div>
      <a-button v-if="canAssignRoles" icon="team" :disabled="!selectedRows.length" @click="openRoleAssignment()">批量设置角色{{ selectedRows.length ? '（' + selectedRows.length + '人）' : '' }}</a-button>
      <a-button v-if="canDeleteMembers" type="danger" icon="delete" :disabled="!selectedRowKeys.length" @click="deleteMembers()">删除员工</a-button>
      <div class="member-filter-pane" v-if="showQueryFilters">
        <a-tree-select v-model="filterDeptId" :tree-data="treeData" :replace-fields="deptFilterFields" placeholder="全部部门" allow-clear show-search tree-default-expand-all class="tw-w-[190px]" @change="handleDeptFilterChange" />
        <a-range-picker v-model="addedDateRange" format="YYYY-MM-DD" :placeholder="['新增开始日期', '新增结束日期']" class="tw-w-[260px]" @change="handleAddedDateChange" />
      </div>
      <div class="earch-input">
        <a-input-search placeholder="手机号 / 姓名 / 员工编号" size="small" class="tw-w-[220px]" allow-clear @search="onSearch" />
      </div>
    </div>
    <div class="tw-flex tw-flex-wrap tw-gap-3 tw-mb-4">
      <a-select :value="UserListParams.loginEnabled" allow-clear placeholder="是否开启登录" style="width: 150px" @change="changeMemberFilter('loginEnabled', $event)">
        <a-select-option value="1">已开启登录</a-select-option>
        <a-select-option value="0">未开启登录</a-select-option>
      </a-select>
      <a-select v-if="showRoleInfo" :value="UserListParams.roleId" allow-clear show-search :filter-option="filterRole" placeholder="全部角色" style="width: 180px" @change="changeMemberFilter('roleId', $event)">
        <a-select-option value="none">未分配角色</a-select-option>
        <a-select-option v-for="role in memberRoleOptions" :key="role.roleId" :value="String(role.roleId)">{{ role.roleName }}</a-select-option>
      </a-select>
      <a-select v-model="UserListParams.workforceType" allow-clear placeholder="内部 / 项目员工" style="width: 160px" @change="$refs.table.refresh(true)"
        ><a-select-option value="internal">内部员工</a-select-option><a-select-option value="outsourced">项目员工</a-select-option></a-select
      ><a-input-search v-model="UserListParams.assignmentKeyword" placeholder="所属客户 / 项目" style="width: 220px" @search="$refs.table.refresh(true)" />
    </div>
    <div class="member-table-content">
      <div class="member-table">
        <!-- 数据表格 -->
        <s-table ref="table" size="default" rowKey="userId" :columns="visibleColumns" :data="loadData" :rowSelection="rowSelection" :customRow="customRow" :scroll="tableScroll" :body-style="{ overflowX: 'auto' }">
          <span slot="memberName" slot-scope="text, record">{{ text }}<pending-workflow :record="record" /></span>
          <a-tag slot="loginEnabled" slot-scope="text" :color="Number(text) === 1 ? 'green' : undefined">{{ Number(text) === 1 ? '已开启' : '未开启' }}</a-tag>
          <span slot="memberAction" slot-scope="text, record" @click.stop>
            <a-tooltip v-if="Number(record.userId) === 1" title="固定超级管理员">
              <a-icon type="lock" aria-label="固定超级管理员" />
            </a-tooltip>
            <a-dropdown v-else :trigger="['click']" placement="bottomRight">
              <a-button class="member-action-trigger" type="link" icon="ellipsis" title="更多操作" :aria-label="(record.nickName || '成员') + '的更多操作'" aria-haspopup="menu" @click.stop />
              <a-menu slot="overlay" class="member-action-menu">
                <a-menu-item v-if="canEditMembers || canManageLogin" key="edit" @click="editMember(record)"><a-icon type="edit" />{{ canEditMembers ? '编辑信息' : '设置登录' }}</a-menu-item>
                <a-menu-item v-if="canAssignRoles" key="roles" @click="openRoleAssignment(record)"><a-icon type="team" />修改角色</a-menu-item>
                <a-menu-divider v-if="canDeleteMembers && (canEditMembers || canManageLogin || canAssignRoles)" />
                <a-menu-item v-if="canDeleteMembers" key="delete" class="delete-member" @click="deleteMembers(record)"><a-icon type="delete" />删除</a-menu-item>
              </a-menu>
            </a-dropdown>
          </span>
        </s-table>
      </div>
    </div>
    <a-modal
      :visible="importPreviewVisible"
      title="通讯录导入预览"
      :width="1050"
      :confirm-loading="!!moduleActionBusy.submitMemberImport"
      :ok-button-props="{ props: { disabled: !importRows.length || importRows.some(row => row.importError) } }"
      ok-text="确认提交"
      @ok="submitMemberImport"
      @cancel="importPreviewVisible = false"
    >
      <a-alert
        :type="importRows.some(row => row.importError) ? 'warning' : 'info'"
        show-icon
        :message="
          '共 ' + importRows.length + ' 行；' + importRows.filter(row => !row.importError).length + ' 行可导入，' + importRows.filter(row => row.importError).length + ' 行有问题。请移除错误行后再提交；新成员仍按邀请审批流程处理。'
        "
        class="tw-mb-4"
      />
      <a-alert v-if="importSalaryWarning" type="warning" show-icon message="文件含薪资信息：邀请通过后保存为待完善薪资资料，不自动生效。请在员工档案补齐首次定薪资料并提交审批；员工编号由系统生成。" class="tw-mb-4" />
      <a-table class="import-preview-table" :columns="importColumns" :data-source="importRows" row-key="rowNumber" :pagination="{ pageSize: 8 }" :scroll="{ x: importTableWidth }" size="small">
        <span slot="importError" slot-scope="text" class="import-error-cell">{{ text || '可导入' }}</span>
        <span slot="importRowAction" slot-scope="_, row">
          <a-button v-if="row.importError" type="link" @click="removeImportRow(row)">移除</a-button>
          <span v-else>可导入</span>
        </span>
      </a-table>
    </a-modal>
    <a-modal v-model="roleAssignmentVisible" :title="roleAssignmentTitle" :confirm-loading="roleSaving" :ok-button-props="{ props: { disabled: roleSaving } }" @ok="saveRoleAssignment">
      <a-alert type="info" show-icon :message="roleAssignmentNotice" class="tw-mb-4" />
      <a-select v-model="assignedRoleIds" mode="multiple" show-search option-filter-prop="children" :filter-option="filterRole" :loading="rolesLoading" :disabled="roleSaving" placeholder="搜索并选择角色" class="tw-w-full">
        <a-select-option v-for="role in assignableRoles" :key="role.roleId" :value="role.roleId">{{ role.roleName }}</a-select-option>
      </a-select>
    </a-modal>
    <!-- 邀请成员弹窗 -->
    <a-modal v-model="isIMmodal" title="邀请成员" width="600px" :footer="null" destroyOnClose>
      <a-menu v-model="current" mode="horizontal">
        <a-menu-item key="手动添加成员">手动添加成员 </a-menu-item>
        <a-menu-item key="批量导入成员">批量导入成员 </a-menu-item>
      </a-menu>
      <div class="modelContent">
        <div v-if="current[0] === '手动添加成员'">
          <div class="manual-tip">
            <li class="tip-item">成员加入时无法更改您输入的内容，请输入正确的信息</li>
            <li class="tip-item">按输入的联系方式发送邀请；同时输入手机和邮箱，只发送手机邀请</li>
          </div>
          <div class="member-info-form">
            <a-form-model ref="ruleForm" :model="form" :rules="rules" :label-col="{ span: 3 }" :wrapper-col="{ span: 21 }">
              <a-form-model-item label="姓名" prop="nickName">
                <a-input v-model="form.nickName" />
              </a-form-model-item>
              <a-form-model-item label="手机" prop="phonenumber">
                <div class="p-a-c">
                  <countryCodeSelector :countryCode.sync="countryCode" />
                  <a-input v-model="form.phonenumber" />
                </div>
              </a-form-model-item>
              <a-form-model-item class="item-label" label="邮箱" prop="email">
                <a-input v-model="form.email" />
              </a-form-model-item>
            </a-form-model>
          </div>
          <div class="dept-item">
            <div class="item-label">成员归属：</div>
            <div class="item-content">
              <a-radio-group v-model="inviteCompanyDirect">
                <a-radio :value="false">加入部门</a-radio>
                <a-radio :value="true">公司直属（不归属部门）</a-radio>
              </a-radio-group>
            </div>
          </div>
          <div class="dept-item" v-if="!inviteCompanyDirect">
            <div class="item-label">部门：</div>
            <div class="item-content">
              <SelectDepartmentElement :multiple="false" :treeData="treeData" @returnData="returnData" />
            </div>
          </div>
          <div class="btn-group">
            <a-button type="primary" @click="onSubmit" :loading="!!moduleActionBusy.onSubmit"> 邀请 </a-button>
            <a-button @click="resetForm">清空</a-button>
          </div>
        </div>
        <div v-if="current[0] === '批量导入成员'">
          <div class="manual-tip">
            <li class="tip-item">请下载<span class="Download_tem" @click="downloadTem">员工信息导入模板</span>，按格式修改后导入</li>
            <li class="tip-item">部门可填ID或完整名称，无部门人员填“无部门”或“公司直属”；名称错误、停用或重名时整批不导入，重名请填写部门ID。</li>
            <li class="tip-item">员工编号由系统自动生成，格式为 UMM 加 6 位数字。每次最多200名成员，先校验预览再确认；任一行错误整批不导入，沿用邀请成员审批流程。</li>
          </div>
          <div class="upload-wrapper">
            <a-upload :before-upload="readMemberImport" :show-upload-list="false" accept=".xlsx,.xls">
              <a-button :loading="!!moduleActionBusy.readMemberImport">选择文件并校验</a-button>
            </a-upload>
            <a-alert v-if="importError" type="error" show-icon message="导入校验失败，整批未导入" :description="importError" class="tw-mt-3" style="white-space: pre-wrap" />
          </div>
        </div>
      </div>
    </a-modal>
    <hr-excel-import v-if="employeeImportVisible" :visible="employeeImportVisible" type="employee" :commit-api="commitEmployeeImport" @close="employeeImportVisible = false" @done="$refs.table.refresh()" />
  </div>
</template>

<script>
import { withModuleActionGuards } from '/src/utils/moduleActionGuard.js'
import { STable } from '/src/components/index.js'
import { parseMemberImport } from '/src/utils/memberImport.mjs'
import { downloadFixedTemplate, getEmployeeImportTemplateSchema, previewMemberImport } from '/src/api/system/templates.js'
import { previewDoc } from '/src/components/Office/office.js'
import { getUserList, getDismissList, editDeptName, getTreeMenu } from '/src/api/enterprise/index.js'
import { delDept } from '/src/api/system/dept.js'
import { delUser, getMemberRoleOptions, getAssignableMemberRoles } from '/src/api/system/user.js'
import { replaceMemberRoles } from '/src/api/enterprise/index.js'
import SelectDepartmentElement from '../selectDepartmentElement/index.vue'
import countryCodeSelector from '/src/components/CountryCodeSelector/index.vue'
import Details from './details.vue'
import { hasModuleAction } from '/src/utils/modulePermission.js'
import { hr } from '/src/api/enterprise/hr.js'
import { employeeRecords } from '../../hr/reports.js'
import { exportTemplate } from '../../hr/templates.js'
import HrExcelImport from '/src/components/HrExcelImport/index.vue'

export default {
  mixins: [
    withModuleActionGuards({
      inviteMembers: { module: 'members', action: 'invite', label: '邀请成员' },
      onSubmit: { module: 'members', action: 'invite', label: '提交成员邀请' },
      readMemberImport: { module: 'members', action: 'invite', label: '校验导入成员' },
      submitMemberImport: { module: 'members', action: 'invite', label: '批量邀请成员' },
      initAdjusDepTreeData: { module: 'members', action: 'transfer', label: '调整部门' },
      adjusting: function (value) {
        return value === 1 ? { module: 'members', action: 'transfer', label: '保存部门调整' } : null
      },
      mitosis: { module: 'members', action: 'dismiss', label: '转为离职' },
      editDepName: function (value) {
        return value === 1 ? { module: 'members', action: 'manage', label: '修改部门名称' } : null
      },
      deleteDept: function (value) {
        return value ? { module: 'members', action: 'manage', label: '删除部门' } : null
      }
    })
  ],
  components: { STable, SelectDepartmentElement, countryCodeSelector, HrExcelImport },
  props: {
    configuredActionSubmitter: { type: Function, default: null },
    moduleActionGuard: { type: Function, default: null },
    moduleActionVisible: { type: Function, default: null },
    // The owner (HR or organization) resolves this context; shared members never borrow an unrelated route.
    moduleMeta: { type: Object, default: null },
    title: {
      type: String,
      default: '',
      require: true
    },
    deptId: {
      type: Number,
      default: null
    },
    companyDirect: { type: Boolean, default: false },
    treeNodeData: {
      type: Object,
      require: false,
      default: () => ({})
    },
    showRoleInfo: {
      type: Boolean,
      default: true
    },
    hideDepartmentNameActions: {
      type: Boolean,
      default: false
    },
    readOnlyDepartments: {
      type: Boolean,
      default: false
    },
    allowRoleManagement: { type: Boolean, default: false }
  },
  data() {
    return {
      exportingEmployees: false,
      employeeImportVisible: false,
      importSalaryWarning: false,
      selectedRowKeys: [],
      selectedRows: [],
      roleAssignmentVisible: false,
      roleSaving: false,
      rolesLoading: false,
      roleAssignmentTarget: [],
      roleAssignmentBulk: false,
      assignableRoles: [],
      memberRoleOptions: [],
      assignedRoleIds: [],
      /* 查询参数 */
      UserListParams: {
        orderByColumn: 'create_time',
        isAsc: 'desc',
        ...(this.deptId ? { deptId: this.deptId } : {}),
        ...(this.companyDirect ? { companyDirect: true } : {})
      },
      filterDeptId: null,
      addedDateRange: [],
      deptFilterFields: { children: 'children', title: 'label', label: 'label', value: 'id', key: 'id' },
      // 加载数据方法 必须为 Promise 对象
      loadData: param => {
        this.UserListParams = Object.assign({}, this.UserListParams, param, {
          orderByColumn: 'create_time',
          isAsc: 'desc'
        })
        if (this.title === '离职成员') {
          return getDismissList(this.UserListParams).then(res => {
            this.memberCount = Number(res.total || 0)
            return {
              data: res.rows,
              totalCount: res.total,
              pageNum: param.pageNum,
              pageSize: param.pageSize
            }
          })
        } else {
          return getUserList(this.UserListParams).then(res => {
            this.memberCount = Number(res.total || 0)
            return {
              data: res.rows,
              totalCount: res.total,
              pageNum: param.pageNum,
              pageSize: param.pageSize
            }
          })
        }
      },
      columns: [
        {
          title: '员工编号',
          dataIndex: 'employeeNo',
          width: 110,
          align: 'center',
          ellipsis: true,
          customRender: text => text || '-'
        },
        {
          title: '姓名',
          dataIndex: 'nickName',
          width: 88,
          align: 'center',
          scopedSlots: { customRender: 'memberName' },
          ellipsis: false
        },
        {
          title: '手机',
          dataIndex: 'phonenumber',
          align: 'center',
          width: 120,
          ellipsis: true
        },
        {
          title: '是否开启登录',
          dataIndex: 'loginEnabled',
          width: 112,
          align: 'center',
          scopedSlots: { customRender: 'loginEnabled' }
        },
        {
          title: '部门',
          dataIndex: 'deptName',
          align: 'center',
          ellipsis: true,
          customRender: (text, record) => record.dept?.deptName || text || (record.deptId == null ? '公司直属' : '-')
        },
        // {
        //   title: '部门ID',
        //   dataIndex: 'deptId',
        //   width: 80,
        //   align: 'center',
        //   customRender: (text, record) => text ?? record.dept?.deptId ?? '-'
        // },
        {
          title: '角色',
          dataIndex: 'roles',
          roleRelated: true,
          align: 'center',
          width: 126,
          ellipsis: true,
          customRender: roles => (roles || []).map(role => role.roleName).filter(Boolean).join('、') || '未分配角色'
        },
        {
          title: '新增日期',
          dataIndex: 'createTime',
          width: 110,
          align: 'center',
          customRender: text => (text ? String(text).replace('T', ' ') : '-')
        },
        {
          title: '部门身份',
          dataIndex: 'departmentIdentity',
          width: 126,
          align: 'center',
          customRender: (text, record) => text || (Number(record.deptPrincipal) === 1 ? '部门主管' : '成员')
        }
      ],
      /* 标题 */
      userTitle: '',
      /* 当前筛选条件下的成员人数 */
      memberCount: 0,
      /* 修改名称气泡弹窗 */
      visible: false,
      /* 添加子部门气泡 */
      /* 修改名称val */
      editNameVal: '',
      /* 添加子部门 */
      /* 部门ID */
      selectTreeNodeId: null,
      inviteCompanyDirect: false,
      /* 邀请成员弹窗 */
      isIMmodal: false,
      current: ['手动添加成员'],
      /* 表单 */
      form: {},
      /* 表单规则 */
      rules: {
        nickName: [{ required: true, message: '输入名称', trigger: 'blur' }],
        phonenumber: [{ required: true, message: '输入手机号', trigger: 'blur' }]
      },
      /* 部门树 */
      treeData: [],
      importPreviewVisible: false,
      importRows: [],
      importSchema: null,
      importFileName: '',
      importError: '',
      /* 区号 */
      countryCode: 86,
      /* 部门树返回的数据 */
      rData: [],
      /* 调整部门 */
      adjusDepVisible: false,
      /* 调整部门树 */
      adjusDepTreeData: [],
      adjusReplaceFields: { children: 'children', title: 'label', key: 'id', value: 'id' },
      /* 调整部门返回数据 */
      adjus_rData: null
      /* 单选 */
    }
  },
  methods: {
    async openEmployeeImport() {
      if (!(await this.checkModuleAction({ module: 'employees', action: 'profile_import', label: '导入员工信息' }))) return
      this.employeeImportVisible = true
    },
    async commitEmployeeImport(payload) {
      if (!(await this.checkModuleAction({ module: 'employees', action: 'profile_import', label: '导入员工信息' }))) throw new Error('没有导入员工信息的权限')
      return hr('/employees/import', 'post', payload)
    },
    async exportEmployees() {
      if (this.exportingEmployees) return
      if (this.$refs.table?.localLoading) return this.$message.info('成员列表加载中，请稍后导出')
      const expectedCount = this.memberCount
      this.exportingEmployees = true
      try {
        if (!(await this.checkModuleAction({ module: 'employees', action: 'export', label: '导出员工信息' }))) return
        const { pageNum, pageSize, ...filters } = this.UserListParams
        const query = { ...filters, memberScope: this.title === '离职成员' ? 'departed' : 'active' }
        const { data } = await hr('/reports/employees', 'get', query)
        if (!Array.isArray(data) || data.length !== expectedCount) return this.$message.error('导出人数与列表总人数不一致，请刷新列表后重试')
        if (!data?.length) return this.$message.info('当前筛选条件下没有可导出的员工')
        await exportTemplate('employeeReport', employeeRecords(data), '员工信息-' + (this.userTitle || '全部成员'))
        this.$message.success('已导出当前筛选的全部 ' + data.length + ' 名员工信息')
      } finally {
        this.exportingEmployees = false
      }
    },
    async checkModuleAction(check) {
      if (!this.moduleActionGuard) {
        this.$message.warning(check.label + '暂不可用：成员模块未配置，请联系管理员。')
        return false
      }
      const allowed = await this.moduleActionGuard(check)
      await this.$nextTick()
      return allowed
    },
    /* 表格多选 */
    onSelectChange(selectedRowKeys, selectedRows) {
      this.selectedRowKeys = selectedRowKeys
      this.selectedRows = selectedRows
    },
    /* 搜索成员 */
    onSearch(val) {
      if (val) this.UserListParams.keyword = val.trim()
      else delete this.UserListParams.keyword
      this.$refs.table.refresh(true)
    },
    filterRole(input, option) {
      return String(option.componentOptions.children[0].text || '')
        .toLowerCase()
        .includes(String(input || '').toLowerCase())
    },
    async openRoleAssignment(record) {
      if (this.title === '离职成员') return
      this.roleAssignmentTarget = record ? [record] : this.selectedRows.filter(row => Number(row.userId) !== 1)
      if (!this.roleAssignmentTarget.length) return this.$message.warning('请选择成员')
      this.roleAssignmentBulk = !record
      this.rolesLoading = true
      this.roleAssignmentVisible = true
      try {
        const response = await getAssignableMemberRoles()
        this.assignableRoles = response.data || []
        if (!this.assignableRoles.length) {
          this.roleAssignmentVisible = false
          return this.$message.info('当前没有可分配的角色，请联系管理员设置。')
        }
        this.assignedRoleIds = record ? (record.roles || []).map(role => Number(role.roleId)).filter(id => this.assignableRoles.some(role => Number(role.roleId) === id)) : []
      } catch (error) {
        this.roleAssignmentVisible = false
        this.$message.error('角色列表加载失败')
      } finally {
        this.rolesLoading = false
      }
    },
    async saveRoleAssignment() {
      if (this.roleSaving) return
      this.roleSaving = true
      try {
        await replaceMemberRoles({ userIds: this.roleAssignmentTarget.map(row => row.userId), roleIds: this.assignedRoleIds })
        this.roleAssignmentVisible = false
        this.selectedRowKeys = []
        this.selectedRows = []
        this.$refs.table.refresh(false)
        this.$message.success('已更新 ' + this.roleAssignmentTarget.length + ' 名成员的角色')
      } finally {
        this.roleSaving = false
      }
    },
    changeMemberFilter(key, value) {
      if (value == null || value === '') this.$delete(this.UserListParams, key)
      else this.$set(this.UserListParams, key, value)
      this.onSelectChange([], [])
      this.$refs.table.refresh(true)
    },
    handleDeptFilterChange(value) {
      if (value) {
        this.UserListParams.deptId = value
      } else {
        delete this.UserListParams.deptId
      }
      this.$refs.table.refresh(true)
    },
    handleAddedDateChange(dates, dateStrings) {
      if (dates && dates.length === 2) {
        this.UserListParams.beginTime = dateStrings[0]
        this.UserListParams.endTime = dateStrings[1]
      } else {
        delete this.UserListParams.beginTime
        delete this.UserListParams.endTime
      }
      this.$refs.table.refresh(true)
    },
    loadFilterDepartments() {
      getTreeMenu().then(res => {
        this.treeData = res.data || []
      })
    },
    /* 修改部门名称 */
    editDepName(v) {
      if (v === 1) {
        if (!this.editNameVal) {
          return this.$message.error('输入要修改的名称')
        } else {
          return editDeptName({ deptId: this.selectTreeNodeId, deptName: this.editNameVal })
            .then(res => {
              if (res.code === 200) {
                this.visible = false
                this.$emit('saveSuccess')
                this.updateUserTitle(this.editNameVal, this.selectTreeNodeId)
                return this.$message.success('修改成功')
              }
            })
            .catch(err => {
              this.visible = false
              return this.$message.error(err)
            })
        }
      } else {
        this.editNameVal = ''
        this.visible = false
      }
    },
    /* 删除部门 */
    deleteDept(isDelete) {
      if (isDelete) {
        if (this.selectTreeNodeId === null) {
          return this.$message.warning('请选择部门后删除')
        }
        return delDept(this.selectTreeNodeId)
          .then(res => {
            if (res.code === 200) {
              this.$emit('saveSuccess')
              return this.$message.success('删除成功')
            }
          })
          .catch(err => {
            return this.$message.error(err)
          })
      } else {
      }
    },
    updateUserTitle(deptName, deptId) {
      this.userTitle = deptName
    },
    /* 邀请成员 */
    inviteMembers() {
      this.isIMmodal = true
      this.inviteCompanyDirect = this.companyDirect
      this.rData = null
      /* 部门 */
      getTreeMenu().then(res => {
        this.treeData = res.data || []
      })
    },
    /* 邀请成员提交 */
    onSubmit() {
      return new Promise(resolve => this.$refs.ruleForm.validate(resolve)).then(valid => {
        if (valid) {
          if (!this.inviteCompanyDirect && !this.rData) return this.$message.warning('请选择部门，或将成员归属切换为公司直属')
          const params = { ...this.form, countryCode: this.countryCode, deptId: this.inviteCompanyDirect ? null : this.rData, companyDirect: this.inviteCompanyDirect }
          return this.submitConfiguredAction('invite', params, '邀请成员').then(res => {
            if (res && res.code === 200) {
              this.form = {}
              this.countryCode = 86
              this.isIMmodal = false
              this.$refs.table.refresh()
              return this.$message.success(this.actionSuccessMessage(res, '新增成功'))
            }
          })
        } else {
          return false
        }
      })
    },
    /* 重置表单 */
    resetForm() {
      this.$refs.ruleForm.resetFields()
    },
    /* 调整部门 */
    adjusting(v) {
      if (v === 1) {
        if (this.selectedRowKeys.length === 0) {
          return this.$message.warning('选择需要调整的部门成员')
        }
        const companyDirect = this.adjus_rData === 'company-direct'
        if (!companyDirect && !(Number(this.adjus_rData) > 0)) {
          return this.$message.warning('请选择目标部门或公司直属成员')
        }
        return this.submitConfiguredAction(
          'transfer',
          {
            deptId: companyDirect ? null : this.adjus_rData,
            companyDirect,
            userIds: this.selectedRowKeys
          },
          '调整部门'
        ).then(res => {
          if (res && res.code === 200) {
            this.$message.success(this.actionSuccessMessage(res, '调整成功'))
            this.adjusDepVisible = false
            this.selectedRowKeys = []
            this.selectedRows = []
            this.$refs.table.refresh()
          }
        })
      } else {
        this.adjusDepTreeData = []
        this.adjusDepVisible = false
      }
    },
    /* 超级管理员直接删除员工 */
    deleteMembers(record) {
      if (!this.canDeleteMembers) return
      const userIds = record ? [record.userId] : this.selectedRowKeys.slice()
      if (!userIds.length) return this.$message.warning('请选择需要删除的员工')
      if (userIds.some(id => Number(id) === 1)) {
        return this.$message.warning('固定超级管理员不能被删除')
      }
      const name = record ? '“' + record.nickName + '”' : '选中的 ' + userIds.length + ' 名员工'
      this.$antdconfirm({
        title: '删除员工',
        content: '确定删除' + name + '吗？删除后员工无法登录，也不会出现在在职或离职列表中，历史业务记录保留。',
        okText: '确认删除',
        okType: 'danger',
        onOk: () =>
          delUser(userIds.join(','), this.moduleMeta?.moduleId).then(res => {
            if (res.code === 200) {
              this.selectedRowKeys = []
              this.selectedRows = []
              this.$refs.table.refresh()
              this.$emit('saveSuccess')
              this.$message.success('员工删除成功')
            }
          })
      })
    },
    /* 转为离职 */
    mitosis() {
      if (this.selectedRowKeys.length === 0) {
        return this.$message.warning('选择需要转为离职的成员')
      }
      return this.submitConfiguredAction('dismiss', { userIds: this.selectedRowKeys }, '转为离职').then(res => {
        if (res && res.code === 200) {
          this.selectedRowKeys = []
          this.$refs.table.refresh()
          return this.$message.success(this.actionSuccessMessage(res, '设置成功'))
        }
      })
    },
    submitConfiguredAction(actionCode, payload, label) {
      if (!this.configuredActionSubmitter) {
        this.$message.warning('成员操作暂不可用：所属模块未就绪，请刷新后重试')
        return Promise.resolve(null)
      }
      return this.configuredActionSubmitter(actionCode, payload, label)
    },
    actionSuccessMessage(response, completedMessage) {
      return response.data?.status === 'pendingApproval' ? '已提交审批，请等待审批人处理' : completedMessage
    },
    /* 再次邀请 */
    makeInvite(text, record, index) {},
    async readMemberImport(file) {
      this.importError = ''
      this.importRows = []
      this.importPreviewVisible = false
      try {
        if (file.size > 10 * 1024 * 1024) throw new Error('文件不能超过10MB')
        const schema = await getEmployeeImportTemplateSchema()
        this.importSchema = schema
        const rows = parseMemberImport(await file.arrayBuffer(), schema)
        const salaryFields = ['effectiveDate', 'payType', 'baseAmount', 'allowance', 'reason']
        this.importSalaryWarning = rows.some(row => salaryFields.some(key => String(row[key] ?? '').trim()))
        const response = await previewMemberImport(this.moduleMeta?.moduleId, rows)
        this.importRows = response.data.rows
        this.importFileName = file.name
        this.importPreviewVisible = true
      } catch (error) {
        this.importError = error.message || String(error)
      }
      return false
    },
    async removeImportRow(row) {
      const rows = this.importRows.filter(item => item.rowNumber !== row.rowNumber)
      if (!rows.length) {
        this.importRows = []
        return
      }
      try {
        const response = await previewMemberImport(this.moduleMeta?.moduleId, rows)
        this.importRows = response.data.rows
      } catch (error) {
        this.importError = error.message || String(error)
      }
    },
    async submitMemberImport() {
      if (!this.importRows.length) return
      try {
        const response = await this.submitConfiguredAction('invite', { rows: this.importRows, memberImport: true, fileName: this.importFileName, title: '批量邀请成员（' + this.importRows.length + '人）' }, '批量邀请成员')
        if (response?.code !== 200) return
        this.importPreviewVisible = false
        this.isIMmodal = false
        this.importRows = []
        this.$refs.table.refresh()
        this.$message.success(this.actionSuccessMessage(response, '成员导入成功'))
      } catch (error) {
        this.importPreviewVisible = false
        this.importError = error.message || String(error)
      }
    },
    /* 下载模板 */
    async downloadTem() {
      try {
        await downloadFixedTemplate('employee-import', '员工信息导入模板')
      } catch (error) {
        this.$message.error(error.message || '模板下载失败')
      }
    },
    // 查看图片
    async handlePreview(file) {
      previewDoc(file.name, file.url)
    },
    /* 部门树选中返回的数据 */
    returnData(d) {
      this.rData = d
    },
    /* 初始化调整部门树 */
    initAdjusDepTreeData() {
      if (!this.selectedRowKeys.length) return this.$message.warning('请选择需要调整的成员')
      this.adjus_rData = null
      return getTreeMenu().then(res => {
        this.adjusDepTreeData = [{ id: 'company-direct', label: '公司直属成员' }, ...(res.data || [])]
        this.adjusDepVisible = true
      })
    },
    /* 调整部门返回数据回调 */
    returnAdjusData(d) {
      this.adjus_rData = d
    },
    /* 编辑 */
    async editMember(record) {
      if ((!this.canEditMembers && !this.canManageLogin) || Number(record.userId) === 1) return
      if (!(await this.checkModuleAction({ module: 'members', action: this.canEditMembers ? 'edit' : 'login_manage', label: '编辑成员信息' }))) return
      this.rowClick(record, true)
    },
    rowClick(record, editing = false) {
      this.$createAntdDrawer({
        stopPropagation: true,
        drawerProps: {
          title: (editing ? '编辑成员信息 · ' : '成员信息 · ') + record.nickName,
          width: Math.min(window.innerWidth, 520),
          maskClosable: true
        },
        content: {
          template: Details,
          props: {
            row: record,
            canManageLogin: editing && this.canManageLogin && Number(record.userId) !== 1,
            canEdit: editing && this.canEditMembers && Number(record.userId) !== 1,
            moduleId: this.moduleMeta?.moduleId
          },
          on: {
            ok: () => {
              this.$refs.table.refresh(false)
            }
          }
        }
      })
    },
    customRow(record, index) {
      return {
        style: {
          cursor: 'pointer'
        },
        on: {
          click: e => this.rowClick(record)
        }
      }
    },
    resetListFilters() {
      this.$delete(this.UserListParams, 'loginEnabled')
      this.$delete(this.UserListParams, 'roleId')
      this.filterDeptId = null
      this.addedDateRange = []
      delete this.UserListParams.nickName
      delete this.UserListParams.deptId
      delete this.UserListParams.beginTime
      delete this.UserListParams.endTime
    }
  },
  watch: {
    title(data) {
      if (data === '离职成员' || data === '全部成员') {
        this.userTitle = data
        this.$emit('clearDeptId') // 清除部门ID
        this.resetListFilters()
        this.$refs.table.refresh()
      } else {
        this.updateUserTitle(data, this.deptId)
      }
    },
    deptId(data) {
      if (this.title !== '全部成员' && this.title !== '离职成员' && !this.companyDirect) {
        if (data) this.UserListParams.deptId = data
        else delete this.UserListParams.deptId
        this.$refs.table.refresh()
      }
    },
    companyDirect(data) {
      if (data) {
        delete this.UserListParams.deptId
        this.UserListParams.companyDirect = true
      } else {
        delete this.UserListParams.companyDirect
      }
      this.resetListFilters()
      this.$refs.table.refresh(true)
    },
    /* 树节点Data */
    treeNodeData: {
      handler(v) {
        if (!v || !v.eventKey) return
        this.selectTreeNodeId = v.eventKey
        this.editNameVal = v.title
      },
      immediate: true
    }
  },
  computed: {
    importColumns() {
      const fields = (this.importSchema && this.importSchema.fields) || []
      return [
        { title: '文件行号', dataIndex: 'rowNumber', width: 80, fixed: 'left' },
        ...fields.map(field => ({ title: field.label, dataIndex: field.key, width: 145 })),
        { title: '校验结果', dataIndex: 'importError', width: 260, scopedSlots: { customRender: 'importError' } },
        { title: '操作', key: 'importRowAction', width: 90, fixed: 'right', scopedSlots: { customRender: 'importRowAction' } }
      ]
    },
    importTableWidth() {
      return this.importColumns.reduce((total, column) => total + (column.width || 145), 0)
    },
    roleAssignmentTitle() {
      return this.roleAssignmentBulk ? '批量设置成员角色' : '修改成员角色'
    },
    roleAssignmentNotice() {
      return '对所选成员统一保存下方角色，清空选择会移除可分配范围内的角色。范围外的角色保留。'
    },
    showQueryFilters() {
      return this.title === '全部成员' || this.title === '离职成员'
    },
    visibleColumns() {
      const columns = this.showRoleInfo ? this.columns : this.columns.filter(column => !column.roleRelated)
      if (!this.canDeleteMembers && !this.canAssignRoles && !this.canEditMembers && !this.canManageLogin) {
        return columns
      }
      return columns.concat({
        title: '操作',
        key: 'memberAction',
        width: 68,
        fixed: 'right',
        align: 'center',
        scopedSlots: { customRender: 'memberAction' }
      })
    },
    tableScroll() {
      // 部门列随容器伸缩，侧栏展开时也保留最小可读宽度。
      const selectionWidth = this.rowSelection ? this.rowSelection.columnWidth : 0
      return { x: this.visibleColumns.reduce((total, column) => total + (column.width || 110), selectionWidth) }
    },
    rowSelection() {
      if (!this.canManageMembers && !this.canAssignRoles) {
        return null
      }
      return {
        columnWidth: 48,
        selectedRowKeys: this.selectedRowKeys,
        onChange: this.onSelectChange,
        getCheckboxProps: record => ({ props: { disabled: Number(record.userId) === 1 } })
      }
    },
    canDeleteMembers() {
      return hasModuleAction(this.$store.getters.permissions || [], this.moduleMeta, 'member_delete')
    },
    canManageLogin() {
      return hasModuleAction(this.$store.getters.permissions || [], this.moduleMeta, 'login_manage')
    },
    canEditMembers() {
      if (this.moduleActionVisible) return this.moduleActionVisible('members', 'edit')
      return hasModuleAction(this.$store.getters.permissions || [], this.moduleMeta, 'edit')
    },
    canAssignRoles() {
      return this.allowRoleManagement && hasModuleAction(this.$store.getters.permissions || [], this.moduleMeta, 'assign_roles') && this.title !== '离职成员'
    },
    canManageMembers() {
      const permissions = this.$store.getters.permissions || []
      const meta = this.moduleMeta
      if (this.moduleActionVisible) return this.canDeleteMembers || this.moduleActionVisible('members', 'transfer') || this.moduleActionVisible('members', 'dismiss')
      return this.canDeleteMembers || hasModuleAction(permissions, meta, 'transfer') || hasModuleAction(permissions, meta, 'dismiss')
    }
  },
  created() {},
  mounted() {
    this.userTitle = this.title
    this.loadFilterDepartments()
    if (this.showRoleInfo) {
      getMemberRoleOptions()
        .then(res => {
          this.memberRoleOptions = res.data || []
        })
        .catch(() => this.$message.error('角色筛选选项加载失败，请刷新后重试'))
    }
  }
}
</script>

<style lang="less" scoped>
@import './index.less';
.delete-member {
  color: #f5222d;
}
.import-preview-table {
  max-width: 100%;
  overflow: hidden;
}
.import-error-cell {
  display: block;
  max-width: 240px;
  white-space: normal;
  overflow-wrap: anywhere;
  word-break: break-word;
}
</style>
