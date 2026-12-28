<template>
  <a-drawer :title="entry.flowName" width="min(640px, 100vw)" :visible="true" :mask-closable="false" @close="close">
    <div class="application">
      <a-alert show-icon type="info" :message="message" :description="hint" />
      <a-descriptions :column="2" size="small" class="person">
        <a-descriptions-item label="申请人">{{ applicant }}</a-descriptions-item>
        <a-descriptions-item label="部门">{{ department }}</a-descriptions-item>
      </a-descriptions>
      <a-spin :spinning="loading">
        <a-alert v-if="error" show-icon type="error" :message="error" />
        <template v-else-if="entry.kind === 'form'">
          <dynamic-form v-if="schema" ref="dynamic" :form-data="schema" />
        </template>
        <a-form-model v-else-if="entry.kind === 'contract'" layout="vertical">
          <a-form-model-item label="待签署合同" required>
            <a-select
              v-model="contractId" show-search allow-clear :filter-option="false" :loading="searching"
              placeholder="输入合同名称或编号搜索" :not-found-content="searching ? '正在查询…' : '没有可签署的合同'" @search="searchContracts">
              <a-select-option v-for="item in contracts" :key="item.id" :value="item.id">{{ item.name }} · {{ item.customerName }} {{ item.code }}</a-select-option>
            </a-select>
            <small>仅列出你有权操作、已审批通过且未提交签署的合同。</small>
          </a-form-model-item>
          <a-form-model-item label="实际签署日期" required>
            <a-date-picker v-model="signedDate" value-format="YYYY-MM-DD" :disabled-date="future" />
          </a-form-model-item>
          <a-checkbox v-model="signed">我已核实合同和签署日期，确认双方已完成签署。</a-checkbox>
        </a-form-model>
        <a-form-model v-else layout="vertical">
          <a-form-model-item v-if="entry.actionCode === 'offer_issue'" label="关联 Offer 薪酬申请">
            <a-select v-model="salaryRequestId" show-search option-filter-prop="children" allow-clear placeholder="可选，选择本人已通过的申请">
              <a-select-option v-for="item in salaryOptions" :key="item.id" :value="item.id">#{{ item.id }} {{ item.title }}</a-select-option>
            </a-select>
          </a-form-model-item>
          <a-form-model-item label="申请事由" required>
            <a-input v-model="reason" placeholder="简要说明本次申请的目的" :max-length="120" />
          </a-form-model-item>
          <a-form-model-item label="详细说明">
            <a-textarea v-model="details" :rows="6" :max-length="3000" :placeholder="placeholder" />
          </a-form-model-item>
          <a-form-model-item label="附件">
            <a-upload :before-upload="attach" :file-list="files" :remove="remove" accept=".pdf,.doc,.docx,.xls,.xlsx,.png,.jpg,.jpeg">
              <a-button icon="upload" :loading="uploading" :disabled="files.length >= 5 || saving">上传附件</a-button>
            </a-upload>
            <small>可上传 PDF、Word、Excel、PNG 或 JPG，最多 5 个。</small>
          </a-form-model-item>
        </a-form-model>
      </a-spin>
    </div>
    <div class="footer">
      <a-button :disabled="saving || uploading" @click="close">取消</a-button>
      <a-button type="primary" :loading="saving" :disabled="!!error || loading || uploading || searching" @click="submit">提交申请</a-button>
    </div>
  </a-drawer>
</template>

<script>
import moment from 'moment'
import { commonUpload } from '/src/api/system/user.js'
import { executeWorkflowAction } from '/src/api/workflow/action.js'
import { getSalaryApplications } from '/src/api/system/workflow.js'
import { listContracts } from '/src/api/eos/crm/contracts.js'
import { getFormDetail, dataCreate, subumitProcess } from '/src/api/processDesign/index.js'
const placeholders = {
  seal: '请说明印章类型、文件名称、份数、用途和使用日期',
  purchase: '请列出物品名称、数量、预算和需求日期',
  training: '请说明课程、培训日期、地点和预计费用',
  regular: '请填写入职时间、拟转正日期、试用期表现和工作总结',
  offer_salary: '请填写候选人、应聘岗位、拟定薪酬和定薪依据',
  offer_issue: '请填写候选人、岗位和计划入职日期',
  expense: '请说明费用类型、发生日期、报销金额及明细，并上传凭证',
  advance: '请填写申请金额、用途和预计归还日期'
}
export default {
  name: 'ApplicationForm',
  components: { DynamicForm: () => import('/src/views/lowCode/previewForm/jsxPreviewCommit.vue') },
  props: { entry: { type: Object, required: true }, applicant: { type: String, required: true }, department: { type: String, required: true } },
  data: () => ({
    loading: false, saving: false, uploading: false, searching: false, error: '', reason: '', details: '', files: [], schema: null,
    contracts: [], contractId: undefined, signedDate: null, signed: false, salaryOptions: [], salaryRequestId: undefined,
    searchId: 0, previousBody: '', submissionKey: ''
  }),
  computed: {
    message() { return this.entry.mode === '自动通过' ? '提交后系统自动通过，记录保存在「我的发起」。' : '提交后按流程处理，可在「我的发起」查看进度。' },
    hint() {
      if (this.entry.kind === 'contract') return '签署申请通过后合同即生效，并更新应收和客户合作数据。'
      if (this.entry.kind === 'form') return this.entry.description
      return '此表单用于登记申请。通过后仍需办理相应业务，不会自动付款、用印、发放 Offer 或变更员工档案。'
    },
    placeholder() { return placeholders[this.entry.actionCode] || '补充本次申请的详细情况' }
  },
  async created() {
    this.loading = true
    try {
      if (this.entry.kind === 'form') {
        const res = await getFormDetail({ tenantAppId: this.entry.tenantAppId, formId: this.entry.formId })
        if (!res.formData?.fields) throw new Error('请联系管理员完善申请表单')
        this.schema = res.formData
      } else if (this.entry.kind === 'contract') await this.searchContracts('')
      else if (this.entry.actionCode === 'offer_issue') this.salaryOptions = (await getSalaryApplications()).data || []
    } catch (error) { this.error = error.message || '表单加载失败，请重新打开' }
    finally { this.loading = false }
  },
  methods: {
    close() { if (!this.saving && !this.uploading) this.$emit('close') },
    future(date) { return date && date.isAfter(moment(), 'day') },
    async searchContracts(keyword) {
      const id = ++this.searchId
      this.searching = true
      try {
        const res = await listContracts({ status: 'approved', keyword, pageNum: 1, pageSize: 100 })
        if (id !== this.searchId) return
        this.contracts = (res.rows || []).filter(c => c.status === 'approved' && !c.signingPending && !c.deleted && !c.lifecyclePending && c.canEditCustomer !== false)
      } finally { if (id === this.searchId) this.searching = false }
    },
    attach(file) {
      if (this.uploading || this.files.length >= 5) return false
      if (!/\.(pdf|docx?|xlsx?|png|jpe?g)$/i.test(file.name)) { this.$message.warning('附件格式不支持'); return false }
      this.upload(file)
      return false
    },
    async upload(file) {
      const body = new FormData()
      body.append('file', file)
      this.uploading = true
      try {
        const result = await commonUpload(body)
        this.files.push({ uid: file.uid, name: file.name, fileName: result.fileName, status: 'done' })
      } finally { this.uploading = false }
    },
    remove(file) { if (this.saving) return false; this.files = this.files.filter(item => file.uid !== item.uid) },
    submit() {
      if (this.entry.kind === 'form') return this.$refs.dynamic?.submitForm(fields => this.send(fields))
      if (this.entry.kind === 'contract') {
        const contract = this.contracts.find(row => row.id === this.contractId)
        if (!contract || !this.signedDate || !this.signed) return this.$message.warning('请选择合同和签署日期，并确认双方已签署')
        return this.send({ contractId: contract.id, revision: contract.revision, signedDate: this.signedDate, title: '签署申请 · ' + contract.name })
      }
      if (!this.reason.trim()) return this.$message.warning('请填写申请事由')
      return this.send({ reason: this.reason.trim(), details: this.details.trim(), salaryRequestId: this.salaryRequestId, files: this.files.map(({ name, fileName }) => ({ name, fileName })) })
    },
    async send(payload) {
      if (this.saving) return
      this.saving = true
      try {
        const { moduleId, actionCode, formId, tenantAppId } = this.entry
        let res
        if (this.entry.kind === 'form') {
          const created = await dataCreate({ formId, tenantAppId, fields: payload })
          res = await subumitProcess({ formId, tenantAppId, dataId: created.data })
        } else {
          const fingerprint = JSON.stringify(payload)
          if (this.previousBody !== fingerprint) {
            this.previousBody = fingerprint
            this.submissionKey = 'apply-' + Date.now() + '-' + Math.random().toString(36).slice(2)
          }
          res = await executeWorkflowAction({ moduleId, actionCode, payload, submissionKey: this.submissionKey, fromCenter: true })
        }
        this.$message.success(res.data?.status === 'completed' ? '申请已自动通过，可在「我的发起」查看' : '申请已提交，可在「我的发起」查看进度')
        this.$emit('submitted')
      } finally { this.saving = false }
    }
  }
}
</script>

<style scoped>
.application { padding-bottom: 68px; }
.person { margin: 24px 0 12px; }
small { display: block; color: #708093; line-height: 1.6; margin-top: 5px; }
.footer { position: absolute; bottom: 0; right: 0; width: 100%; display: flex; justify-content: flex-end; gap: 10px; padding: 14px 24px; background: white; border-top: 1px solid #e9edf2; }
</style>
