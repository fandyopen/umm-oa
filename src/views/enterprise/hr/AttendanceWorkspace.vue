<template>
  <div>
    <div class="hr-heading">
      <div>
        <h2>{{ selfMode ? '我的考勤' : '员工考勤表' }}</h2>
        <p>{{ selfMode ? '按月份查看本人已确认的考勤。' : '每月每类考勤只保留一份。月度汇总确认后用于工资核算。' }}</p>
      </div>
      <a-space v-if="!selfMode"
        ><a-button v-if="kind !== 'leave' && showModuleAction('attendance', 'generate')" type="primary" icon="calendar" @click="openGenerate" :disabled="loading">{{ detail ? '重新生成考勤' : '生成正常考勤' }}</a-button><hr-template-downloads /><a-dropdown
          ><a-button icon="download">下载考勤模板<a-icon type="down" /></a-button
          ><a-menu slot="overlay" @click="downloadTemplate"
            ><a-menu-item key="monthly">月度汇总模板</a-menu-item><a-menu-item key="daily">每日考勤模板</a-menu-item><a-menu-item key="leave">请假记录模板</a-menu-item></a-menu
          ></a-dropdown
        ><a-button v-if="showModuleAction('attendance', 'import')" icon="upload" @click="openImport" :disabled="loading">导入 / 覆盖考勤</a-button></a-space
      >
    </div>
    <payroll-progress v-if="!selfMode && kind === 'monthly' && !loading" :progress="progress" :scope="period + ' · 月度汇总'">
      <a-button v-if="detail && detail.status === 'confirmed' && showModuleAction('payroll')" type="primary" size="small" @click="goPayroll">前往工资管理<a-icon type="right" /></a-button>
    </payroll-progress>
    <div class="hr-toolbar">
      <a-month-picker v-model="period" format="YYYY-MM" value-format="YYYY-MM" :allow-clear="false" placeholder="考勤月份" @change="load" /><a-select v-model="kind" class="tw-w-40" @change="load"
        ><a-select-option value="monthly">月度汇总</a-select-option><a-select-option value="daily">每日考勤</a-select-option><a-select-option value="leave">请假记录</a-select-option></a-select
      >
      <template v-if="detail">
        <a-tag :color="detail.status === 'confirmed' ? 'green' : 'orange'">{{ detail.status === 'confirmed' ? '已确认' : '待确认' }}</a-tag>
        <span class="hr-note">{{ memberCount }} 人<span v-if="kind !== 'monthly'"> · {{ detail.rows.length }} 条记录</span></span>
      </template>
      <span v-else-if="!loading" class="hr-note">{{ selfMode ? '暂无已确认考勤' : '暂无考勤' }}</span>
      <a-button icon="reload" :loading="loading" @click="load">刷新</a-button>
    </div>
    <template v-if="detail"
      ><div v-if="!selfMode || kind === 'daily'" class="hr-toolbar">
        <business-record-delete v-if="!selfMode" kind="attendance" :record="detail" @deleted="attendanceDeleted" />
        <a-button v-if="!selfMode && detail.status === 'draft' && showModuleAction('attendance', 'confirm')" type="primary" @click="confirm">确认本期考勤</a-button
        ><a-button v-if="!selfMode && showModuleAction('attendance', 'export')" icon="export" @click="exportRows">导出考勤报表</a-button
        ><a-radio-group v-if="kind === 'daily'" v-model="dailyView" button-style="solid"><a-radio-button value="calendar">员工考勤日历</a-radio-button><a-radio-button value="table">明细表</a-radio-button></a-radio-group>
      </div>
      <a-alert v-if="!selfMode && kind !== 'monthly' && detail.status === 'draft'" type="info" show-icon message="请核对并确认，确认后员工可查看本人记录。工资核算会读取本月的月度汇总。" class="tw-mb-4" />
      <a-alert v-if="!selfMode && kind !== 'monthly' && detail.status === 'confirmed'" type="success" show-icon message="该项考勤已确认。生成内部工资时，系统自动读取本月已确认的月度汇总。" class="tw-mb-4" />
      <a-table
        v-if="kind !== 'daily' || dailyView === 'table'"
        :loading="loading"
        :columns="columns"
        :data-source="detail.rows"
        :row-key="(_, index) => index"
        :pagination="{ pageSize: 15 }"
        size="middle"
        ><template slot="editAttendance" slot-scope="text, record"><a-button type="link" @click="openEdit(record)">修改</a-button></template></a-table
      >
      <a-table v-else :columns="calendarColumns" :data-source="calendarRows" row-key="userId" :scroll="{ x: 180 + dayCount * 86 + (dayCount + 1) * 32 }" :pagination="{ pageSize: 15 }" size="small"
        ><template slot="calendarDay" slot-scope="value"
          ><span :class="['calendar-cell', !value ? 'empty' : hasIssue(value) ? 'warn' : '']" @click="value && showDay(value)"
            ><template v-if="value">{{ value.scheduledHours ? value.actualHours + 'h出勤' : '休息' }}<br />{{ value.result || (hasIssue(value) ? '有异常' : '已记录') }}</template
            ><template v-else>无记录</template></span
          ></template
        ></a-table
      > </template
    ><a-empty v-else-if="!loading" :description="selfMode ? '暂无已确认的考勤数据' : '暂无考勤数据，可生成正常考勤或导入考勤文件'" />
    <hr-excel-import
      v-if="importVisible"
      :visible="importVisible"
      :type="importContext.kind"
      :extra="importContext"
      :notice="importNotice"
      :preview-api="preview"
      :commit-api="commit"
      @close="importVisible = false"
      @done="reloadImported"
    />
    <a-modal :visible="generateVisible" :title="generateForm.baseBatchId ? '重新生成考勤' : '生成正常考勤'" :ok-text="generateForm.baseBatchId ? '确认覆盖' : '生成考勤'" :confirm-loading="saving" @ok="generate" @cancel="generateVisible = false">
      <p>{{ generateForm.period }} · {{ statusNames[generateForm.kind] }}，根据当前有权限查看的在职成员生成。</p>
      <a-form-model layout="vertical">
        <a-form-model-item label="每周工作日"><a-checkbox-group v-model="generateForm.workdays" :options="weekdayOptions" /></a-form-model-item>
        <a-form-model-item label="每日标准工时"><a-input-number v-model="generateForm.hoursPerDay" :min="0.5" :max="24" :step="0.5" /></a-form-model-item>
      </a-form-model>
      <a-alert v-if="generateForm.baseBatchId" type="warning" show-icon class="tw-mb-4" message="将覆盖本月该类型的全部考勤，手工调整和导入的记录也会被替换。请先导出需要保留的数据，生成后重新核对并确认。" />
      <a-alert type="info" show-icon message="默认周一至周五正常出勤，异常和加班为0；应出勤天数按任职日期计算，月薪折算仍参考整月排班。法定节假日、调休和实际异常请生成后调整。" />
    </a-modal>
    <a-modal :visible="editVisible" title="修改考勤" :confirm-loading="saving" @ok="saveEdit" @cancel="editVisible = false">
      <p>{{ editForm.employeeNo }} · {{ editForm.employeeName }} · {{ editForm.workDate || editForm.period }}</p>
      <a-alert v-if="editConfirmed" type="info" show-icon message="修改后本表将恢复待确认。月度汇总重新确认后，已有工资草稿需重新核算。" class="tw-mb-4" />
      <a-form-model layout="vertical" class="hr-form-grid">
        <a-form-model-item v-for="field in editFields" :key="field.key" :label="field.label">
          <a-input-number v-if="field.type === 'number'" v-model="editForm[field.key]" :min="0" :precision="['lateCount', 'earlyCount', 'missingCount'].includes(field.key) ? 0 : 2" class="tw-w-full" />
          <a-date-picker v-else-if="field.type === 'date'" v-model="editForm[field.key]" value-format="YYYY-MM-DD" class="tw-w-full" />
          <a-input v-else v-model="editForm[field.key]" :max-length="200" />
        </a-form-model-item>
      </a-form-model>
    </a-modal>
    <a-modal :visible="!!day" title="当日考勤详情" :footer="null" @cancel="day = null"
      ><a-descriptions v-if="day" bordered :column="1"
        ><a-descriptions-item v-for="field in dayFields" :key="field.key" :label="field.label">{{ day[field.key] === undefined ? '—' : day[field.key] }}</a-descriptions-item></a-descriptions
      ></a-modal
    >
  </div>
</template>
<script>
import { withModuleContexts } from '/src/utils/moduleContext.js'
import { hr } from '/src/api/enterprise/hr.js'
import PayrollProgress from './PayrollProgress.vue'
import { payrollProgress } from './payrollProgress.js'
import HrTemplateDownloads from '/src/components/HrTemplateDownloads/index.vue'
import HrExcelImport from '/src/components/HrExcelImport/index.vue'
import { getTemplateSchema, loadTemplateCatalog, exportTemplate } from './templates.js'
import { statusNames } from './hrShared.js'
import { saveAs } from 'file-saver'
export default {
  name: 'AttendanceWorkspace',
  components: { HrExcelImport, HrTemplateDownloads, PayrollProgress },
  props: { selfMode: Boolean },
  mixins: [withModuleContexts({ attendance: { component: 'enterprise/hr/attendance', label: '考勤管理' }, payroll: { component: 'enterprise/hr/payroll', label: '工资管理' } })],
  data: () => ({
    period: new Date().toLocaleDateString('sv-SE').slice(0, 7),
    kind: 'monthly',
    batches: [],
    batchId: undefined,
    detail: null,
    monthlyPayroll: null,
    loading: false,
    importVisible: false,
    importContext: {},
    loadRequest: 0,
    dailyView: 'calendar',
    day: null,
    statusNames,
    generateVisible: false,
    generateForm: { period: '', kind: 'monthly', workdays: [1, 2, 3, 4, 5], hoursPerDay: 8 },
    weekdayOptions: ['周一', '周二', '周三', '周四', '周五', '周六', '周日'].map((label, i) => ({ label, value: i + 1 })),
    editVisible: false,
    editForm: {},
    editKind: 'monthly',
    editBatchId: null,
    editRevision: null,
    editConfirmed: false,
    saving: false
  }),
  computed: {
    memberCount() {
      return new Set(this.detail.rows.map(row => row.userId)).size
    },
    progress() {
      if (this.detail?.status === 'confirmed' && !this.monthlyPayroll) {
        return { ...payrollProgress({ period: this.period, attendance: this.detail }), title: '月度考勤已确认', hint: '请人事在工资管理中核对本月工资进度。' }
      }
      return payrollProgress({ period: this.period, attendance: this.detail, batch: this.monthlyPayroll })
    },
    canEdit() {
      return !this.selfMode && this.detail && ['draft', 'confirmed'].includes(this.detail.status) && this.showModuleAction('attendance', 'edit')
    },
    importNotice() {
      const key = { monthly: '员工编号', daily: '员工编号和日期', leave: '员工编号和审批实例编号' }[this.importContext.kind]
      return this.importContext.baseBatchId ? '按' + key + '更新匹配记录，新增未匹配的记录，保留表中其他记录。修改后需重新确认。' : '导入后请核对并确认本月考勤。'
    },
    editFields() {
      return getTemplateSchema(this.editKind).fields.filter(f => !['employeeNo', 'employeeName', 'dingtalkUserId', 'period', 'workDate', 'leaveId'].includes(f.key))
    },
    columns() {
      return [
        { title: '员工编号', dataIndex: 'employeeNo', width: 130, fixed: 'left' },
        { title: '姓名', dataIndex: 'employeeName', width: 100, fixed: 'left' },
        { title: '部门', dataIndex: 'deptName', width: 140 },
        ...(this.kind === 'monthly' ? [{ title: '任职日期', dataIndex: 'employmentPeriod', width: 170 }] : []),
        ...getTemplateSchema(this.kind)
          .fields.filter(f => !['employeeNo', 'employeeName', 'dingtalkUserId', 'period'].includes(f.key))
          .map(f => ({ title: f.label, dataIndex: f.key, width: 130 })),
        ...(this.canEdit ? [{ title: '操作', key: 'editAttendance', width: 90, fixed: 'right', scopedSlots: { customRender: 'editAttendance' } }] : [])
      ]
    },
    dayFields() {
      return getTemplateSchema('daily').fields
    },
    dayCount() {
      if (!this.period) return 0
      const [year, month] = this.period.split('-').map(Number)
      return new Date(year, month, 0).getDate()
    },
    calendarColumns() {
      return [
        { title: '员工', dataIndex: 'employeeName', width: 180, fixed: 'left' },
        ...Array.from({ length: this.dayCount }, (_, i) => ({ title: String(i + 1) + '日', dataIndex: 'day' + (i + 1), width: 86, scopedSlots: { customRender: 'calendarDay' } }))
      ]
    },
    calendarRows() {
      const rows = new Map()
      for (const r of this.detail?.rows || []) {
        if (!rows.has(r.userId)) rows.set(r.userId, { userId: r.userId, employeeName: r.employeeName + ' · ' + r.employeeNo })
        rows.get(r.userId)['day' + Number(r.workDate.slice(8, 10))] = r
      }
      return [...rows.values()]
    }
  },
  mounted() {
    loadTemplateCatalog().catch(error => this.$message.error(error.message || '模板字段加载失败'))
    this.applyAttendanceLocation()
  },
  activated() {
    if (!this.selfMode && !this.loading && this.kind === 'monthly') this.load()
  },
  watch: {
    '$route.fullPath'() {
      if (!this.selfMode && this.$route.path === '/hr/attendance') this.applyAttendanceLocation()
    }
  },
  methods: {
    applyAttendanceLocation() {
      const period = this.$route.query.period
      if (!this.selfMode && /^\d{4}-\d{2}$/.test(String(period || ''))) {
        this.period = period
        this.kind = 'monthly'
      }
      this.load()
    },
    async attendanceDeleted() { this.detail = null; this.batchId = undefined; await this.load() },
    async load() {
      const request = ++this.loadRequest
      if (!this.period) {
        this.loading = false
        this.batches = []
        this.batchId = undefined
        this.detail = null
        return
      }
      this.loading = true
      this.batchId = undefined
      this.detail = null
      this.monthlyPayroll = null
      const { period, kind } = this
      try {
        const response = await hr(this.selfMode ? '/self/attendance' : '/attendance', 'get', { period, kind })
        if (request !== this.loadRequest) return
        this.batches = (response.data || []).filter(b => b.period === period && b.kind === kind && ['draft', 'confirmed'].includes(b.status))
        this.batchId = this.batches[0]?.id
        if (this.batchId) await this.loadDetail(request)
        else this.detail = null
      } finally {
        if (request === this.loadRequest) this.loading = false
      }
    },
    async loadDetail(request) {
      if (!this.batchId) return
      const { period, batchId, kind } = this
      this.monthlyPayroll = null
      const response = await hr((this.selfMode ? '/self' : '') + '/attendance/' + batchId)
      if (request !== this.loadRequest || batchId !== this.batchId) return
      this.detail = response.data
      if (this.selfMode || kind !== 'monthly' || this.detail.status !== 'confirmed') return
      try {
        await this.ensureModuleContexts(['payroll'])
        if (!this.canViewModule('payroll')) return
        const { data } = await hr('/payroll', 'get', { period, batchType: 'regular' }, true)
        if (request === this.loadRequest && batchId === this.batchId) {
          this.monthlyPayroll = (data || []).find(row => row.attendanceId === batchId || row.attendanceChanged) || null
        }
      } catch {
        // The confirmed attendance remains available even if payroll cannot be read.
      }
    },
    async openImport() {
      if (!this.period) return this.$message.warning('请选择月份')
      if (!(await this.checkModuleAction({ module: 'attendance', action: 'import', label: '导入考勤' }))) return
      this.importContext = { period: this.period, kind: this.kind, baseBatchId: this.detail?.id || 0, revision: this.detail?.revision }
      this.importVisible = true
    },
    preview(payload) {
      return hr('/attendance/preview', 'post', payload)
    },
    async commit(payload) {
      return hr('/attendance', 'post', payload)
    },
    async reloadImported() {
      this.period = this.importContext.period
      this.kind = this.importContext.kind
      await this.load()
    },
    async openGenerate() {
      if (!this.period) return this.$message.warning('请选择月份')
      if (!(await this.checkModuleAction({ module: 'attendance', action: 'generate', label: '生成正常考勤' }))) return
      this.generateForm = { period: this.period, kind: this.kind, baseBatchId: this.detail?.id || 0, revision: this.detail?.revision, workdays: [1, 2, 3, 4, 5], hoursPerDay: 8 }
      this.generateVisible = true
    },
    async generate() {
      if (this.saving) return
      if (!this.generateForm.workdays.length || !this.generateForm.hoursPerDay) return this.$message.warning('请选择工作日并填写每日工时')
      this.saving = true
      try {
        const response = await hr('/attendance/generate', 'post', this.generateForm)
        this.period = response.data.period
        this.kind = response.data.kind
        this.generateVisible = false
        await this.load()
        this.$message.success(response.data.status === 'confirmed' ? '内容未变化，考勤仍为已确认' : '正常考勤已生成，请核对后确认')
      } finally {
        this.saving = false
      }
    },
    async openEdit(row) {
      if (!(await this.checkModuleAction({ module: 'attendance', action: 'edit', label: '修改考勤' }))) return
      this.editForm = { ...row }
      this.editKind = this.detail.kind
      this.editBatchId = this.detail.id
      this.editRevision = this.detail.revision
      this.editConfirmed = this.detail.status === 'confirmed'
      this.editVisible = true
    },
    async saveEdit() {
      if (this.saving) return
      this.saving = true
      try {
        const response = await hr('/attendance/' + this.editBatchId, 'put', { revision: this.editRevision, rows: [this.editForm] })
        this.period = response.data.period
        this.kind = response.data.kind
        this.editVisible = false
        await this.load()
        this.$message.success(response.data.status === 'confirmed' ? '内容未变化，考勤仍为已确认' : '考勤修改已保存，请核对后确认')
      } finally {
        this.saving = false
      }
    },
    confirm() {
      const batchId = this.batchId
      const revision = this.detail.revision
      this.$antdconfirm({
        title: '确认 ' + this.period + ' 的' + statusNames[this.kind] + '？',
        content: this.kind === 'monthly' ? '确认后用于本月工资核算。若上次核算后调整过考勤，请重新核算工资草稿。' : '确认后员工可以查看本人记录。工资核算只读取已确认的月度汇总。',
        onOk: async () => {
          await hr('/attendance/' + batchId + '/confirm', 'post', { revision })
          await this.load()
          this.$message.success('考勤已确认')
        }
      })
    },
    async goPayroll() {
      if (!(await this.checkModuleAction({ module: 'payroll', label: '工资管理' }))) return
      const query = { period: this.detail.period, attendanceId: String(this.detail.id) }
      if (this.monthlyPayroll) query.payrollId = String(this.monthlyPayroll.id)
      return this.$router.push({ path: '/hr/payroll', query })
    },
    async downloadTemplate({ key }) {
      try {
        await exportTemplate(key)
      } catch (error) {
        this.$message.error(error.message || '模板下载失败')
      }
    },
    async exportRows() {
      if (!(await this.checkModuleAction({ module: 'attendance', action: 'export', label: '导出考勤' }))) return
      const report = (await hr('/reports/attendance/' + this.batchId)).data
      await exportTemplate(this.kind, report.rows, '员工考勤表-' + this.period + '-' + statusNames[this.kind])
    },
    async downloadSource() {
      const file = (await hr('/files/' + this.detail.fileId)).data
      saveAs(new Blob([Uint8Array.from(atob(file.fileContent), c => c.charCodeAt(0))]), file.fileName)
    },
    hasIssue(r) {
      return ['personalLeaveHours', 'sickLeaveHours', 'absentHours', 'lateCount', 'earlyCount', 'missingCount'].some(k => Number(r[k]) > 0)
    },
    showDay(r) {
      if (this.canEdit) return this.openEdit(r)
      this.day = r
    }
  }
}
</script>
<style src="./hr.css"></style>
