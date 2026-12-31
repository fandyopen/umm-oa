<template>
  <page-header-wrapper :breadcrumb="$store.getters.breadcrumb">
    <a-card :bordered="false">
      <div class="hr-heading">
        <div>
          <h2>员工档案</h2>
          <p>{{ isInternalTab ? '统一维护内部员工任职资料，薪资按生效日期留存版本。' : '查询和导出项目员工基本信息。' }}</p>
        </div>
        <a-space v-if="isInternalTab"
          ><hr-template-downloads /><a-button v-if="showModuleAction('employees', 'profile_import')" icon="import" @click="openImport('employee')">导入员工信息</a-button><a-button v-if="showModuleAction('employees', 'salary_manage')" @click="openImport('salary')">导入薪资标准</a-button
          ></a-space
        >
      </div>
      <a-tabs :active-key="activeWorkforceTab" class="employee-kind-tabs" @change="changeWorkforceTab">
        <a-tab-pane key="internal" tab="内部员工" />
        <a-tab-pane key="outsourced" tab="项目员工" />
      </a-tabs>
      <div class="hr-toolbar">
        <a-input-search v-if="!isInternalTab" v-model="query.assignmentKeyword" placeholder="所属客户 / 项目" class="tw-w-[200px]" @search="load" /><a-input-search v-model="query.keyword" placeholder="手机号 / 姓名 / 员工编号" class="tw-w-[280px]" @search="load" /><a-select v-model="query.status" allow-clear placeholder="任职状态" class="tw-w-[140px]" @change="load"
          ><a-select-option value="active">在职</a-select-option><a-select-option value="leaving">待离职</a-select-option><a-select-option value="departed">已离职</a-select-option></a-select
        ><a-button icon="reload" @click="load">刷新</a-button>
        <template v-if="isInternalTab">
          <a-button v-if="showModuleAction('employees', 'export') && showModuleAction('employees', 'salary_export')" icon="export" @click="exportSalaries">导出薪资历史</a-button>
          <a-button v-if="showModuleAction('employees', 'export') && showModuleAction('employees', 'salary_export') && showModuleAction('employees', 'salary_manage')" icon="download" @click="exportSalaryImportTemplate">导出全员薪资导入表</a-button>
        </template>
        <a-button v-if="showModuleAction('employees', 'export')" icon="export" @click="exportEmployees">导出员工信息</a-button>
        <a-button v-if="isInternalTab && showModuleAction('employees', 'salary_submit')" icon="check-square" :disabled="!selectedRowKeys.length" :loading="batchSubmitting" @click="batchSubmitSalary">批量提交薪资审批<span v-if="selectedRowKeys.length">（{{ selectedRowKeys.length }}）</span></a-button>
      </div>
      <a-table :loading="loading" :data-source="rows" row-key="userId" :pagination="{ pageSize: 15 }" :row-selection="isInternalTab && canSubmitSalary ? rowSelection : undefined"
        ><a-table-column title="员工编号" data-index="employeeNo" /><a-table-column title="姓名" data-index="nickName" /><a-table-column title="部门" data-index="deptName" /><a-table-column v-if="isInternalTab" title="人员类别"><template slot-scope="_, r"><a-tag>{{ r.workforceType === 'outsourced' ? '项目员工' : '内部员工' }}</a-tag></template></a-table-column><a-table-column
          title="手机"
          data-index="phonenumber"
        /><a-table-column title="工作地"><template slot-scope="_, row">{{ row.workProvince }} / {{ row.workCity }}</template></a-table-column><a-table-column title="入职日期" data-index="entryDate"
          ><template slot-scope="value">{{ dateText(value) }}</template></a-table-column
        ><a-table-column title="状态"
          ><template slot-scope="_, row"
            ><a-tag>{{ statusNames[row.employmentStatus] }}</a-tag><pending-workflow :record="row" /></template
          ></a-table-column
        ><a-table-column v-if="isInternalTab && canViewSalaryStatus" title="薪资状态" data-index="salaryStatus"
          ><template slot-scope="value"><a-tag v-if="value" :color="salaryStatusColor(value)">{{ statusNames[value] || value }}</a-tag><span v-else>未设置</span></template></a-table-column
        ><a-table-column v-if="isInternalTab" title="操作" fixed="right" :width="110"
          ><template slot-scope="_, row"><a-button type="link" @click="open(row)">查看档案</a-button></template></a-table-column
        ></a-table
      >
    </a-card>
    <a-drawer :visible="!!employee" title="员工档案" width="min(1000px, 94vw)" @close="employee = null" destroy-on-close>
      <template v-if="employee"
        ><div class="employee-name">
          <a-avatar size="large" icon="user" />
          <div>
            <h2>{{ employee.nickName }}</h2>
            <span>{{ employee.employeeNo }} · {{ employee.deptName }}</span>
          </div>
          <a-tag>{{ statusNames[employee.employmentStatus] }}</a-tag><pending-workflow :record="employee" />
        </div>
        <a-tabs v-model="tab"
          ><a-tab-pane key="projectAssignments" tab="项目关联"><a-table :data-source="employee.projectAssignments || []" row-key="id" :pagination="false"><a-table-column title="客户" data-index="customerName" /><a-table-column title="项目" data-index="projectName" /><a-table-column title="服务岗位" data-index="positionName" /><a-table-column title="城市名称" data-index="cityName" /><a-table-column title="人员类型名称" data-index="personnelTypeName" /><a-table-column title="开始日期" data-index="startDate" /><a-table-column title="结束日期" data-index="endDate" /></a-table></a-tab-pane><a-tab-pane key="profile" tab="基本与任职资料"
            ><a-alert type="info" show-icon message="历史成员的入职日期需补录，不使用账号创建日期代替。账号启停与任职状态分别管理。" class="tw-mb-4" /><a-form-model layout="vertical" :model="employee"
              ><div class="hr-form-grid">
                <a-form-model-item v-for="field in profileFields" :key="field.key" :label="field.label"
                  ><a-input v-if="employee[field.key] === '***'" value="***" disabled />
                  <a-date-picker v-else-if="field.date" v-model="employee[field.key]" :disabled="field.salary && !canModule('employees', 'salary_manage')" format="YYYY-MM-DD" value-format="YYYY-MM-DD" class="tw-w-full" />
                  <template v-else-if="field.key === 'employmentType'">
                    <a-select
                      v-model="employee.employmentType"
                      allow-clear
                      placeholder="请选择用工类型"
                      :loading="loadingTypes"
                      :disabled="!employmentTypes.length"
                      :get-popup-container="trigger => trigger.parentNode"
                      class="tw-w-full"
                    >
                      <a-select-option v-if="employmentTypeNeedsReview" :value="employee.employmentType" disabled>{{ employee.employmentType }}（历史值，待核对）</a-select-option>
                      <a-select-option v-for="option in employmentTypes" :key="option.value" :value="option.value">{{ option.label }}</a-select-option>
                    </a-select>
                    <div v-if="employmentTypeNeedsReview" class="employment-type-warning">历史用工类型尚未归类，请核对后重新选择；未修改时保留原值。</div>
                    <div v-if="employmentTypesError" class="employment-type-warning">{{ employmentTypesError }} <a @click="loadTypes">重试</a></div>
                  </template>
                  <a-select v-else-if="field.key === 'workProvince'" v-model="employee.workProvince" show-search option-filter-prop="children" placeholder="请选择工作省份" :loading="locationsLoading" @change="changeWorkProvince">
                    <a-select-option v-for="p in workLocations" :key="p.name" :value="p.name">{{ p.name }}</a-select-option>
                  </a-select>
                  <a-select v-else-if="field.key === 'workCity'" v-model="employee.workCity" show-search option-filter-prop="children" placeholder="请选择工作城市" :disabled="!workCities.length">
                    <a-select-option v-for="city in workCities" :key="city" :value="city">{{ city }}</a-select-option>
                  </a-select>
                  <a-textarea v-else-if="field.key === 'salaryDescription'" v-model="employee.salaryDescription" :max-length="4000" :disabled="!canModule('employees', 'salary_manage')" />
                  <a-input v-else v-model="employee[field.key]" :max-length="field.max || 100" :disabled="field.key === 'employeeNo' || field.salary && !canModule('employees', 'salary_manage')"
                /></a-form-model-item></div></a-form-model
            ><a-alert v-if="locationsError" type="error" :message="locationsError" class="tw-mb-4"><a slot="description" @click="loadLocations">点击重新加载工作地选项</a></a-alert><a-button v-if="showModuleAction('employees', 'edit')" type="primary" :loading="saving" @click="save">保存档案</a-button></a-tab-pane
          >
          <a-tab-pane key="salary" tab="薪资标准">
            <a-alert v-if="!employee.salaryVisible" type="info" message="***（需单独配置“查看薪资信息”权限）" />
            <template v-else><a-alert v-if="employee.salaryImportPending" type="warning" show-icon message="导入的工资和补贴已暂存，尚未参与核算。请点击新增定薪，补齐生效日期和计薪方式后提交审批。" class="tw-mb-4" />
            <a-alert type="info" show-icon message="工资取所属月份月底之前最新已确认的薪资标准。同月多条取最后生效的一条。已确认标准可修改并重新提交，生效前继续使用原标准；调薪请新增生效版本。" class="tw-mb-4" /><a-space class="tw-mb-4"
              ><a-button
                v-if="showModuleAction('employees', 'salary_manage')"
                type="primary"
                @click="
                  salaryForm = { effectiveDate: null, payType: 'monthly', baseAmount: employee.salaryImportPending ? employee.baseAmount : null, allowance: employee.salaryImportPending ? employee.allowance : 0 }
                  salaryVisible = true
                "
                >新增定薪 / 调薪</a-button
              ><a-button @click="downloadSalary">下载薪资标准模板</a-button></a-space
            ><a-table :data-source="employee.salaries" row-key="id" :pagination="false" size="small"
              ><a-table-column title="生效日期" data-index="effectiveDate"
                ><template slot-scope="value">{{ dateText(value) }}</template></a-table-column
              ><a-table-column title="方式" data-index="payType"
                ><template slot-scope="value">{{ value === 'daily' ? '日薪' : '月薪' }}</template></a-table-column
              ><a-table-column title="工资标准" data-index="baseAmount" /><a-table-column title="月固定补贴" data-index="allowance" /><a-table-column title="原因" data-index="reason" /><a-table-column
                title="状态"
                data-index="status"
                ><template slot-scope="value, row">{{ statusNames[value] }}<pending-workflow :record="row" /><div v-if="row.confirmedSalary" class="salary-correction-tip">更正未生效，仍按原标准 {{ row.confirmedSalary.baseAmount }} 元核算</div></template></a-table-column
              ><a-table-column title="操作"
                ><template slot-scope="_, row"
                  ><a-button v-if="['draft', 'rejected', 'confirmed'].includes(row.status) && showModuleAction('employees', 'salary_manage')" type="link" @click="editSalary(row)">修改</a-button
                  ><a-button v-if="['draft', 'rejected'].includes(row.status) && showModuleAction('employees', 'salary_submit')" type="link" @click="submitSalary(row)">提交薪资审批</a-button><business-record-delete kind="salary" :record="row" @deleted="reloadSalaries" /></template
                ></a-table-column
              ></a-table
            ><a-collapse v-if="employee.salaryHistory && employee.salaryHistory.length" class="tw-mt-4">
              <a-collapse-panel key="history" header="薪资修改与审批记录">
                <a-timeline><a-timeline-item v-for="(record, index) in employee.salaryHistory" :key="index">
                  <strong>{{ record.action }} · {{ dateText(record.createTime) }}</strong>
                  <div v-if="record.detail.before && record.detail.after">原标准：{{ record.detail.before.baseAmount }} 元，补贴 {{ record.detail.before.allowance }} 元 → 修改为：{{ record.detail.after.baseAmount }} 元，补贴 {{ record.detail.after.allowance }} 元；原因：{{ record.detail.after.reason }}</div>
                  <div v-else-if="record.detail.approvedSalary">生效标准：{{ record.detail.approvedSalary.baseAmount }} 元，补贴 {{ record.detail.approvedSalary.allowance }} 元</div>
                </a-timeline-item></a-timeline>
              </a-collapse-panel>
            </a-collapse></template></a-tab-pane
          >
          <a-tab-pane key="payAccount" tab="发薪账户"
            ><a-form-model layout="vertical"
              ><div class="hr-form-grid">
                <a-form-model-item label="开户人"><a-input v-model="employee.accountName" :disabled="!employee.salaryVisible || !canModule('employees', 'salary_manage')" /></a-form-model-item><a-form-model-item label="开户银行"><a-input v-model="employee.bankName" :disabled="!employee.salaryVisible || !canModule('employees', 'salary_manage')" /></a-form-model-item
                ><a-form-model-item label="银行卡号"><a-input v-model="employee.bankAccount" :disabled="!employee.salaryVisible || !canModule('employees', 'salary_manage')" /></a-form-model-item></div></a-form-model
            ><a-button v-if="showModuleAction('employees', 'salary_manage')" type="primary" :loading="saving" @click="save">保存发薪账户</a-button></a-tab-pane
          >
          <a-tab-pane key="history" tab="任职历史"
            ><a-timeline
              ><a-timeline-item v-for="event in employee.events" :key="event.id"
                ><strong>{{ eventNames[event.eventType] || event.eventType }} · {{ dateText(event.effectiveDate) }}</strong>
                <p>{{ event.reason }} · {{ statusNames[event.status] || event.status }}</p><pending-workflow :record="event" /></a-timeline-item
              ></a-timeline
            ><a-empty v-if="!employee.events.length" description="暂无异动记录"
          /></a-tab-pane>
          <a-tab-pane key="files" tab="档案附件"
            ><a-upload v-if="showModuleAction('employees', 'edit')" :before-upload="upload" :show-upload-list="false"><a-button icon="upload">上传私有附件</a-button></a-upload
            ><a-list :data-source="employee.attachments"
              ><a-list-item slot="renderItem" slot-scope="file"
                ><a @click="downloadFile(file.id)">{{ file.fileName }}</a
                ><span>{{ dateText(file.createTime) }}</span></a-list-item
              ></a-list
            ></a-tab-pane
          >
        </a-tabs>
      </template>
    </a-drawer>
    <a-modal v-model="salaryVisible" :title="salaryForm.id ? '修改薪资标准' : '新增薪资生效版本'" :confirm-loading="saving" @ok="saveSalary"
      ><a-alert v-if="salaryForm.status === 'confirmed' || salaryForm.confirmedSalary" type="info" show-icon message="保存后需重新提交生效。审批通过前继续使用原标准，已生成工资需重新核算才会更新。生效日期保持原值，调薪请新增版本。" class="tw-mb-4" /><a-form-model layout="vertical"
        ><a-form-model-item label="生效日期"><a-date-picker v-model="salaryForm.effectiveDate" :disabled="salaryForm.status === 'confirmed' || !!salaryForm.confirmedSalary" format="YYYY-MM-DD" value-format="YYYY-MM-DD" class="tw-w-full" /></a-form-model-item
        ><a-form-model-item label="计薪方式"
          ><a-select v-model="salaryForm.payType"><a-select-option value="monthly">月薪</a-select-option><a-select-option value="daily">日薪</a-select-option></a-select></a-form-model-item
        ><a-form-model-item label="工资标准（元）"><a-input-number v-model="salaryForm.baseAmount" :min="0" :precision="2" class="tw-w-full" /></a-form-model-item
        ><a-form-model-item label="月固定补贴（元）"><a-input-number v-model="salaryForm.allowance" :min="0" :precision="2" class="tw-w-full" /></a-form-model-item
        ><a-form-model-item label="定薪调薪原因"><a-textarea v-model="salaryForm.reason" :max-length="1000" /></a-form-model-item></a-form-model
    ></a-modal>
    <hr-excel-import v-if="importType" :visible="!!importType" :type="importType" :commit-api="commitImport" @close="importType = ''" @done="load" />
  </page-header-wrapper>
</template>
<script>
import { withModuleContexts } from '/src/utils/moduleContext.js'
import { hr } from '/src/api/enterprise/hr.js'
import HrTemplateDownloads from '/src/components/HrTemplateDownloads/index.vue'
import { employeeRecords, salaryStandardRecords, salaryImportRecords, projectEmployeeRecords } from './reports.js'
import HrExcelImport from '/src/components/HrExcelImport/index.vue'
import { exportProjectEmployeeReport, exportTemplate } from './templates.js'
import { statusNames, eventNames, dateText, fileBody } from './hrShared.js'
import { loadEmploymentTypes } from './employmentTypes.js'
import { saveAs } from 'file-saver'
export default {
  name: 'HrEmployees',
  components: { HrExcelImport, HrTemplateDownloads },
  mixins: [withModuleContexts({ employees: { component: 'enterprise/hr/employees', label: '员工档案' } })],
  data: () => ({
    rows: [],
    query: {},
    loading: false,
    batchSubmitting: false,
    selectedRowKeys: [],
    saving: false,
    employee: null,
    employmentTypes: [],
    loadingTypes: false,
    employmentTypesError: '',
    workLocations: [],
    locationsLoading: false,
    locationsError: '',
    tab: 'profile',
    salaryVisible: false,
    salaryForm: {},
    importType: '',
    statusNames,
    eventNames,
    activeWorkforceTab: 'internal',
    profileFields: [
      { key: 'employeeNo', label: '员工编号（系统自动生成）', max: 9 },
      { key: 'positionName', label: '职位', max: 200 },
      { key: 'idCard', label: '身份证号', max: 32 },
      { key: 'dingtalkUserId', label: '钉钉人员ID', max: 128 },
      { key: 'email', label: '邮箱', max: 128 },
      { key: 'entryDate', label: '入职日期', date: true },
      { key: 'regularDate', label: '转正日期', date: true },
      { key: 'employmentType', label: '用工类型' },
      { key: 'workProvince', label: '工作地 · 省份' },
      { key: 'workCity', label: '工作地 · 城市' },
      { key: 'emergencyContact', label: '紧急联系人' },
      { key: 'emergencyPhone', label: '紧急联系电话', max: 32 },
      { key: 'socialInsurance', label: '社保（五险）', salary: true },
      { key: 'housingFund', label: '公积金', salary: true },
      { key: 'contractStart', label: '合同开始日期', date: true, salary: true },
      { key: 'contractEnd', label: '合同结束日期', date: true, salary: true },
      { key: 'salaryDescription', label: '薪资说明', max: 4000, salary: true }
    ]
  }),
  computed: {
    isInternalTab() {
      return this.activeWorkforceTab === 'internal'
    },
    canSubmitSalary() {
      return this.canModule('employees', 'salary_submit')
    },
    canViewSalaryStatus() {
      return this.canModule('employees', 'salary_view') || this.canModule('employees', 'salary_manage') || this.canSubmitSalary
    },
    rowSelection() {
      return { selectedRowKeys: this.selectedRowKeys, onChange: this.onSelectChange, getCheckboxProps: () => ({ disabled: this.batchSubmitting }) }
    },
    workCities() {
      return this.workLocations.find(p => p.name === this.employee?.workProvince)?.cities || []
    },
    employmentTypeNeedsReview() {
      return !!this.employee?.employmentType && !this.employmentTypes.some(option => option.value === this.employee.employmentType) && !this.loadingTypes && !this.employmentTypesError
    }
  },
  mounted() {
    this.query.workforceType = this.activeWorkforceTab
    this.loadTypes()
    this.loadLocations()
    this.load()
    if (this.$route.query.userId) this.open({ userId: this.$route.query.userId }, this.$route.query.tab)
  },
  methods: {
    dateText,
    changeWorkforceTab(tab) {
      if (!['internal', 'outsourced'].includes(tab) || tab === this.activeWorkforceTab) return
      this.activeWorkforceTab = tab
      this.query.workforceType = tab
      this.query.assignmentKeyword = ''
      this.employee = null
      this.load()
    },
    onSelectChange(keys) {
      this.selectedRowKeys = keys
    },
    salaryStatusColor(status) {
      return { draft: 'orange', rejected: 'red', approving: 'blue', confirmed: 'green', superseded: 'default' }[status] || 'default'
    },
    async loadLocations() {
      this.locationsLoading = true
      this.locationsError = ''
      try {
        this.workLocations = (await hr('/employees/work-locations')).data || []
      } catch (error) {
        this.locationsError = '工作地选项加载失败，请重试'
      } finally {
        this.locationsLoading = false
      }
    },
    changeWorkProvince() {
      this.employee.workCity = undefined
    },
    async loadTypes() {
      this.loadingTypes = true
      this.employmentTypesError = ''
      try {
        this.employmentTypes = await loadEmploymentTypes()
      } catch (error) {
        this.employmentTypesError = error.message || '用工类型加载失败'
      } finally {
        this.loadingTypes = false
      }
    },
    async load() {
      this.selectedRowKeys = []
      this.loading = true
      try {
        this.rows = (await hr('/employees', 'get', this.query)).data || []
      } finally {
        this.loading = false
      }
    },
    setEmployee(employee) {
      const form = { ...employee }
      // Define optional fields before Vue observes the object so selecting an empty date updates immediately.
      for (const field of this.profileFields) {
        const value = employee[field.key]
        form[field.key] = value === '***' ? '***' : field.date ? (value ? String(value).slice(0, 10) : null) : value ?? ''
      }
      form.employmentType = employee.employmentType || undefined
      this.employee = form
    },
    async reloadSalaries() { this.setEmployee((await hr('/employees/' + this.employee.userId)).data) },
    async open(row, tab) {
      if (!this.isInternalTab) return
      this.setEmployee((await hr('/employees/' + row.userId)).data)
      this.tab = tab === 'payAccount' ? 'payAccount' : 'profile'
    },
    async save() {
      const accountOnly = this.tab === 'payAccount'
      if (!accountOnly && (!this.employee.workProvince || !this.employee.workCity)) return this.$message.warning('请选择完整的工作地省份和城市')
      if (!(await this.checkModuleAction({ module: 'employees', action: accountOnly ? 'salary_manage' : 'edit', label: accountOnly ? '保存发薪账户' : '保存档案' }))) return
      this.saving = true
      try {
        const payload = accountOnly ? this.employee : { ...this.employee, employmentType: this.employee.employmentType || null }
        await hr('/employees/' + this.employee.userId + (accountOnly ? '/accounts' : ''), 'put', payload)
        this.$message.success(accountOnly ? '发薪账户已保存' : '档案已保存')
        await this.open(this.employee)
        this.load()
      } finally {
        this.saving = false
      }
    },
    editSalary(row) {
      this.salaryForm = { ...row, effectiveDate: row.effectiveDate ? String(row.effectiveDate).slice(0, 10) : null }
      this.salaryVisible = true
    },
    async saveSalary() {
      if (!(await this.checkModuleAction({ module: 'employees', action: 'salary_manage', label: '维护薪资' }))) return
      this.saving = true
      try {
        await hr('/employees/' + this.employee.userId + '/salary', 'post', this.salaryForm)
        this.salaryVisible = false
        this.$message.success('已保存草稿，请提交生效审批')
        this.setEmployee((await hr('/employees/' + this.employee.userId)).data)
      } finally {
        this.saving = false
      }
    },
    async submitSalary(row) {
      const response = await this.submitConfiguredAction('salary_submit', { salaryId: row.id, revision: row.revision, title: '员工薪资审批' }, '提交薪资审批')
      if (!response) return
      this.setEmployee((await hr('/employees/' + this.employee.userId)).data)
      await this.load()
      this.$message.success('已按审批配置提交或生效')
    },
    async batchSubmitSalary() {
      if (!this.selectedRowKeys.length) return this.$message.warning('请先选择员工')
      if (this.batchSubmitting) return
      if (!(await this.checkModuleAction({ module: 'employees', action: 'salary_submit', label: '批量提交薪资审批' }))) return
      this.batchSubmitting = true
      const selected = new Set(this.selectedRowKeys.map(String))
      const selectedRows = this.rows.filter(row => selected.has(String(row.userId)))
      const targets = []
      const failed = []
      try {
        for (const row of selectedRows) {
          try {
            const employee = (await hr('/employees/' + row.userId)).data || {}
            const latest = (employee.salaries || []).slice().sort((a, b) =>
              String(b.effectiveDate || '').localeCompare(String(a.effectiveDate || '')) || Number(b.id) - Number(a.id)
            )[0]
            if (latest && ['draft', 'rejected'].includes(latest.status)) targets.push({ ...row, salaryId: latest.id, salaryRevision: latest.revision })
          } catch (error) {
            failed.push({ row, reason: error.message || '读取薪资记录失败' })
          }
        }
        if (!targets.length) {
          this.batchSubmitting = false
          if (failed.length) this.$notification.warning({
            message: `未能读取 ${failed.length} 名员工的薪资记录`,
            description: failed.map(({ row, reason }) => `${row.nickName}：${reason}`).join('；'),
            duration: 0
          })
          else this.$message.warning('所选员工的最新薪资记录均不是草稿或已退回状态')
          return
        }
      this.$antdconfirm({
        title: '批量提交薪资审批',
        content: `将为 ${targets.length} 名员工提交最新的草稿或已退回薪资标准；审批流程按当前配置逐条发起。`,
        onOk: async () => {
          const succeeded = []
          try {
            for (const row of targets) {
              try {
                const response = await this.submitConfiguredAction('salary_submit', {
                  salaryId: row.salaryId,
                  revision: row.salaryRevision,
                  title: '员工薪资审批：' + row.nickName
                }, '提交薪资审批：' + row.nickName)
                if (response) succeeded.push(row)
                else failed.push({ row, reason: '权限校验未通过' })
              } catch (error) {
                failed.push({ row, reason: error.message || '提交失败' })
              }
            }
            this.selectedRowKeys = []
            await this.load()
            if (!failed.length) this.$message.success(`已提交 ${succeeded.length} 名员工的薪资审批`)
            else this.$notification.warning({
              message: `批量提交完成：成功 ${succeeded.length} 项，失败 ${failed.length} 项`,
              description: failed.map(({ row, reason }) => `${row.nickName}：${reason}`).join('；'),
              duration: 0
            })
          } finally {
            this.batchSubmitting = false
          }
        },
        onCancel: () => { this.batchSubmitting = false }
      })
      } catch (error) {
        this.batchSubmitting = false
        this.$message.error(error.message || '批量薪资审批准备失败')
      }
    },
    async openImport(type) {
      if (!(await this.checkModuleAction({ module: 'employees', action: type === 'salary' ? 'salary_manage' : 'profile_import', label: type === 'salary' ? '导入薪资标准' : '导入员工信息' }))) return
      this.importType = type
    },
    commitImport(payload) {
      return hr(this.importType === 'salary' ? '/salaries/import' : '/employees/import', 'post', payload)
    },
    downloadSalary() {
      exportTemplate('salary')
    },
    async exportEmployees() {
      if (!(await this.checkModuleAction({ module: 'employees', action: 'export', label: '导出员工信息' }))) return
      if (!this.isInternalTab) {
        const response = await hr('/reports/employees', 'get', this.query)
        await exportProjectEmployeeReport(projectEmployeeRecords(response.data || []))
        return
      }
      const response = await hr('/reports/employees', 'get', this.query)
      await exportTemplate('employeeReport', employeeRecords(response.data || []))
    },
    async exportSalaries() {
      if (!(await this.checkModuleAction({ module: 'employees', action: 'export', label: '导出薪资标准' }))) return
      if (!(await this.checkModuleAction({ module: 'employees', action: 'salary_export', label: '导出薪资信息' }))) return
      const response = await hr('/reports/salaries', 'get', this.query)
      await exportTemplate('salaryReport', salaryStandardRecords(response.data || []))
    },
    async exportSalaryImportTemplate() {
      if (!(await this.checkModuleAction({ module: 'employees', action: 'export', label: '导出薪资导入表' }))) return
      if (!(await this.checkModuleAction({ module: 'employees', action: 'salary_export', label: '导出薪资信息' }))) return
      try {
        const filters = { workforceType: 'internal' }
        const [employeeResponse, salaryResponse] = await Promise.all([
          hr('/reports/employees', 'get', filters),
          hr('/reports/salaries', 'get', filters)
        ])
        const rows = salaryImportRecords(employeeResponse.data || [], salaryResponse.data || [])
        await exportTemplate('salary', rows, '全员薪资导入表')
      } catch (error) {
        this.$message.error(error.message || '全员薪资导入表导出失败')
      }
    },
    async upload(file) {
      if (file.size > 10 * 1024 * 1024) {
        this.$message.warning('附件不能超过10MB')
        return false
      }
      await hr('/employees/' + this.employee.userId + '/attachments', 'post', await fileBody(file))
      this.setEmployee((await hr('/employees/' + this.employee.userId)).data)
      return false
    },
    async downloadFile(id) {
      const file = (await hr('/files/' + id)).data
      saveAs(new Blob([Uint8Array.from(atob(file.fileContent), c => c.charCodeAt(0))]), file.fileName)
    }
  }
}
</script>
<style src="./hr.css"></style>
<style scoped>
.employment-type-warning {
  margin-top: 4px;
  color: #ad6800;
  font-size: 12px;
  line-height: 1.6;
}
.salary-correction-tip {
  margin-top: 4px;
  color: #ad6800;
  font-size: 12px;
}
</style>
