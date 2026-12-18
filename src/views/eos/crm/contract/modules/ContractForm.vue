<template>
  <a-spin :spinning="loading">
    <a-form-model ref="form" :model="form" :rules="rules" layout="vertical">
      <a-alert v-if="form.effectiveVersion" type="info" show-icon :message="`正在编辑新版本，V${form.effectiveVersion} 继续生效，新版本审批并签署后替换。`" class="tw-mb-4" />
      <a-row :gutter="20">
        <a-col :xs="24" :md="12">
          <a-form-model-item label="关联客户" prop="customerId">
            <a-select v-model="form.customerId" show-search :disabled="!!contractId || !!initial.customerId" :filter-option="false" placeholder="搜索并选择客户" @search="searchCustomers">
              <a-select-option v-for="item in customers" :key="item.id" :value="item.id">{{ item.name }} · {{ item.ownerUserName || '未分配' }}</a-select-option>
            </a-select>
          </a-form-model-item>
        </a-col>
        <a-col :xs="24" :md="12"
          ><a-form-model-item label="合同名称" prop="name"><a-input v-model="form.name" :max-length="200" placeholder="例如：年度招聘服务合同" /></a-form-model-item
        ></a-col>
        <a-col :xs="24" :md="12"
          ><a-form-model-item label="合同编号"><a-input v-model="form.code" :disabled="!!contractId" :max-length="80" placeholder="留空自动生成唯一编号" /></a-form-model-item
        ></a-col>
        <a-col :xs="24" :md="12"
          ><a-form-model-item label="服务类型" prop="serviceType"
            ><a-select
v-model="form.serviceType"
              @change="serviceTypeChanged"><a-select-opt-group v-for="group in serviceGroups" :key="group.name" :label="group.name"><a-select-option v-for="item in group.items" :key="item.dictValue" :value="item.dictValue">{{ item.dictLabel }}{{ item.dictValue === 'recruitment_outsourcing' ? '（历史兼容）' : '' }}</a-select-option></a-select-opt-group></a-select
            ></a-form-model-item
          ></a-col
        >
        <a-col :xs="24" :md="12">
          <a-form-model-item label="结算方式" prop="billingMode">
            <a-radio-group v-model="form.billingMode" button-style="solid">
              <a-radio-button value="monthly">按月结算</a-radio-button>
              <a-radio-button value="fixed">固定金额</a-radio-button>
            </a-radio-group>
          </a-form-model-item>
        </a-col>
        <a-col :span="24"><a-alert type="info" show-icon :message="serviceTypeGuidance" /></a-col>
        <a-col :xs="24" :md="12"><a-form-model-item label="是否包含招聘交付"><a-radio-group v-model="form.serviceConfig.recruitmentRequired"><a-radio :value="true">需要招聘</a-radio><a-radio :value="false">客户提供人员／不招聘</a-radio></a-radio-group><div class="muted">用于项目创建后的履约分流；不需要招聘的合同也可建立项目和月结单。</div></a-form-model-item></a-col>
        <a-col v-if="!form.serviceConfig.recruitmentRequired" :xs="24" :md="12"><a-form-model-item label="是否需要服务事项审批"><a-radio-group v-model="form.serviceConfig.serviceJdRequired"><a-radio :value="true">需要审批并指定办事负责人</a-radio><a-radio :value="false">不需要，直接按合同结算</a-radio></a-radio-group></a-form-model-item></a-col>
        <a-col v-if="form.billingMode === 'monthly' && form.serviceConfig.recruitmentRequired" :xs="24" :md="12"><a-form-model-item label="招聘保证期（天）"><a-input-number v-model="form.serviceConfig.guaranteeDays" :min="0" :max="3650" :precision="0" class="tw-w-full" /><div class="muted">独立于月度收费账单，用于入职后的保证期跟踪；无保证期约定填0。合同签署后按本次约定执行。</div></a-form-model-item></a-col>
        <a-col :xs="24" :md="12"><a-form-model-item label="服务费基数与含税口径"><a-input v-model="form.serviceConfig.billingBasis" :max-length="500" placeholder="例如：实发工资为基数，客户结算单价含税；税费由财务核定" /></a-form-model-item></a-col>
        <a-col :xs="24" :md="12"><a-form-model-item label="风险承担约定"><a-select v-model="form.serviceConfig.riskSharing"><a-select-option value="full">全风险</a-select-option><a-select-option value="partial">半风险</a-select-option><a-select-option value="none">不适用／另行约定</a-select-option></a-select></a-form-model-item></a-col>
        <a-col :xs="24" :md="12"><a-form-model-item label="包含服务内容"><a-checkbox v-model="form.serviceConfig.payrollService">代发工资</a-checkbox><a-checkbox v-model="form.serviceConfig.socialInsuranceService">代缴社保</a-checkbox><a-checkbox v-model="form.serviceConfig.housingFundService">代缴公积金</a-checkbox><a-checkbox v-model="form.serviceConfig.commercialInsuranceService">商业保险</a-checkbox></a-form-model-item></a-col>
        <a-col :xs="24" :md="12"><a-form-model-item label="开票约定"><a-select v-model="form.serviceConfig.invoiceType" class="half"><a-select-option value="special">增值税专用发票</a-select-option><a-select-option value="ordinary">增值税普通发票</a-select-option></a-select><a-select v-model="form.serviceConfig.taxMethod" class="half"><a-select-option value="general">一般计税</a-select-option><a-select-option value="difference">差额计税</a-select-option><a-select-option value="exempt">免税／其他</a-select-option></a-select><a-input-number v-model="form.serviceConfig.taxRate" :min="0" :max="100" :precision="2" placeholder="合同约定税率（%）" class="half" /></a-form-model-item></a-col>
        <a-col v-if="form.settlementTemplate === 'payroll_service_fee_percentage' && form.billingMode === 'monthly'" :xs="24" :md="12"><a-form-model-item label="服务费比例（%）"><a-input-number v-model="form.serviceConfig.serviceFeePercent" :min="0" :max="100" :precision="2" class="tw-w-full" /><div class="muted">合同约定的服务费比例；系统按所选模板中的计算基数测算，不会把代付金额计为提成收入。</div></a-form-model-item></a-col>
        <a-col v-if="form.billingMode === 'monthly'" :xs="24" :md="12">
          <a-form-model-item label="服务费规则">
            <a-select v-model="form.serviceFeeRule" allow-clear placeholder="请选择服务费规则（可选）">
              <a-select-option v-for="item in serviceFeeRules" :key="item.dictValue" :value="item.dictValue">{{ item.dictLabel }}</a-select-option>
            </a-select>
          </a-form-model-item>
        </a-col>
        <a-col v-if="form.billingMode === 'monthly'" :xs="24" :md="12"><a-form-model-item label="月度结算模板"><a-select v-model="form.settlementTemplate" placeholder="按合同约定选择结算表样式"><a-select-option v-for="item in settlementTemplates" :key="item.dictValue" :value="item.dictValue">{{ item.dictLabel }}</a-select-option></a-select><div class="muted">模板用于指导月结单录入和计算；每月仍以客户确认的实际明细为准。</div></a-form-model-item></a-col>
        <a-col v-if="form.billingMode === 'monthly'" :span="24"><a-alert type="info" show-icon :message="templateGuidance" /></a-col>
        <a-col :xs="24" :md="8"
          ><a-form-model-item :label="form.billingMode === 'monthly' ? '预估年金额（元）' : '合同金额（元）'" prop="amount"><a-input-number v-model="form.amount" :min="0.01" :precision="2" class="tw-w-full" /></a-form-model-item
        ></a-col>
        <a-col :xs="24" :md="8"
          ><a-form-model-item label="服务开始日期" prop="startDate"><a-date-picker v-model="form.startDate" value-format="YYYY-MM-DD" class="tw-w-full" /></a-form-model-item
        ></a-col>
        <a-col :xs="24" :md="8"
          ><a-form-model-item label="服务结束日期" prop="endDate"><a-date-picker v-model="form.endDate" value-format="YYYY-MM-DD" class="tw-w-full" /></a-form-model-item
        ></a-col>
      </a-row>
      <div v-if="form.billingMode === 'fixed'" class="section-head">
        <h3>收费条款</h3>
        <a-button icon="plus" @click="form.feeTerms.push(newTerm())">添加收费节点</a-button>
      </div>
      <p v-if="form.billingMode === 'monthly'" class="muted">预估年金额仅用于合同估算，不会生成应收。合同生效后，财务按每个服务月份登记实际结算金额，再办理开票和回款。</p>
      <p v-else class="muted">明确每次收费的触发条件和日期；提交审批前，收费合计须与合同金额一致。</p>
      <div v-if="form.billingMode === 'fixed'" v-for="(term, index) in form.feeTerms" :key="term.key" class="fee-editor">
        <div class="section-head">
          <strong>收费节点 {{ index + 1 }}</strong
          ><a-button type="link" icon="delete" @click="form.feeTerms.splice(index, 1)">删除</a-button>
        </div>
        <a-row :gutter="12">
          <a-col :xs="24" :md="12"
            ><a-form-model-item label="收费名称"><a-input v-model="term.title" :max-length="200" placeholder="例如：首期服务费" /></a-form-model-item
          ></a-col>
          <a-col :xs="24" :md="12"
            ><a-form-model-item label="收费触发条件"><a-input v-model="term.trigger" :max-length="500" placeholder="例如：候选人入职后30日" /></a-form-model-item
          ></a-col>
          <a-col :xs="24" :md="8"
            ><a-form-model-item label="计费方式"
              ><a-select v-model="term.chargeMode" @change="calculate(term)"><a-select-option value="fixed">固定金额</a-select-option><a-select-option value="rate">基数 × 比例</a-select-option></a-select></a-form-model-item
            ></a-col
          >
          <template v-if="term.chargeMode === 'rate'">
            <a-col :xs="24" :md="8"
              ><a-form-model-item label="计费基数（元）"><a-input-number v-model="term.baseAmount" :min="0" :precision="2" class="tw-w-full" @change="calculate(term)" /></a-form-model-item
            ></a-col>
            <a-col :xs="24" :md="8"
              ><a-form-model-item label="收费比例（%）"><a-input-number v-model="term.rate" :min="0.01" :max="100" :precision="2" class="tw-w-full" @change="calculate(term)" /></a-form-model-item
            ></a-col>
          </template>
          <a-col :xs="24" :md="8"
            ><a-form-model-item label="收费金额（元）"><a-input-number v-model="term.amount" :disabled="term.chargeMode === 'rate'" :min="0.01" :precision="2" class="tw-w-full" /></a-form-model-item
          ></a-col>
          <a-col :xs="24" :md="8"
            ><a-form-model-item label="收费到期日"><a-date-picker v-model="term.dueDate" value-format="YYYY-MM-DD" class="tw-w-full" /></a-form-model-item
          ></a-col>
          <a-col :xs="24" :md="8"
            ><a-form-model-item label="保证期（天）"><a-input-number v-model="term.guaranteeDays" :min="0" :max="3650" :precision="0" class="tw-w-full" /></a-form-model-item
          ></a-col>
          <a-col :span="24"
            ><a-form-model-item label="保证与收费说明"><a-input v-model="term.remark" :max-length="1000" placeholder="例如：保证期内离职免费补荐一次" /></a-form-model-item
          ></a-col>
        </a-row>
      </div>
      <a-alert v-if="form.billingMode === 'fixed'" :type="balanced ? 'success' : 'warning'" show-icon :message="`收费合计 ${money(feeTotal)} / 合同金额 ${money(form.amount)}${balanced ? '，金额一致' : '，保存后仍可完善，提交前需一致'}`" class="tw-mb-5" />
      <a-form-model-item label="合同附件">
        <a-upload :action="uploadUrl" :headers="uploadHeaders" :file-list="fileList" @change="onUpload" @remove="removeFile"><a-button icon="upload">上传合同文件</a-button></a-upload>
      </a-form-model-item>
      <a-form-model-item label="合同备注 / 本次变更说明"><a-textarea v-model="form.remark" :max-length="2000" :rows="3" /></a-form-model-item>
      <div class="form-footer">
        <a-button :disabled="saving" @click="$emit('close')">取消</a-button><a-button type="primary" :loading="saving" :disabled="loading" @click="save">{{ contractId ? '保存修改' : '创建合同' }}</a-button>
      </div>
    </a-form-model>
  </a-spin>
</template>

<script>
import storage from 'store'
import { ACCESS_TOKEN } from '/src/store/mutation-types'
import { getDicts } from '/src/api/system/dict/data.js'
import { listContractCustomers, getContract, createContract, updateContract, normalizeContractId } from '/src/api/eos/crm/contracts.js'
import { newTerm, money, today } from '../shared.js'

export default {
  name: 'CrmContractForm',
  props: { contractId: { type: Number, default: 0 }, initial: { type: Object, default: () => ({}) } },
  data() {
    return {
      loading: false,
      saving: false,
      customers: [],
      fileList: [],
      services: [], settlementTemplates: [],
      serviceFeeRules: [],
      uploadUrl: `${import.meta.env.VITE_APP_BASE_API}/common/upload`,
      uploadHeaders: { Authorization: `Bearer ${storage.get(ACCESS_TOKEN)}` },
      form: { customerId: undefined, name: '', code: '', serviceType: 'full_risk_transfer', billingMode: 'monthly', serviceFeeRule: undefined, settlementTemplate: 'payroll_service_fee_percentage', serviceConfig: { recruitmentRequired: false, serviceJdRequired:true, payrollService: true, socialInsuranceService: true, housingFundService: false, commercialInsuranceService: false, riskSharing: 'full', invoiceType: 'special', taxMethod: 'general', taxRate: 0, serviceFeePercent: 0, guaranteeDays: 0, billingBasis: '' }, amount: 0, startDate: today(), endDate: '', feeTerms: [newTerm()], attachment: '', remark: '', ...this.initial },
      rules: Object.fromEntries(['customerId', 'name', 'serviceType', 'amount', 'startDate', 'endDate'].map(key => [key, [{ required: true, message: '请完善此项', trigger: 'change' }]]))
    }
  },
  computed: {
      serviceGroups() { const codes=[['风险转移与存量人员代管',['full_risk_transfer','partial_risk_transfer','full_risk_dispatch_existing','partial_risk_dispatch_existing']],['人力资源服务',['payroll_only','social_insurance_only','payroll_and_social']]];return [...codes.map(([name,values])=>({name,items:this.services.filter(s=>values.includes(s.dictValue))})),{name:'招聘及人员交付',items:this.services.filter(s=>!codes.some(([,values])=>values.includes(s.dictValue)))}] },
      serviceTypeGuidance() { return this.form.serviceConfig.recruitmentRequired ? '需要招聘交付：合同生效后建立项目、准备 JD 并分配交付人员；结算单按合同模板汇总实际工作量。' : '不需要招聘交付：项目用于服务履约与月结；录入人员工资、社保或客户确认金额后计算账单。' },
      templateGuidance() { return ({ payroll_service_fee_percentage: '适用于代发工资／风险转移：导入或录入代付明细，按合同约定基数和比例计算服务费。', unit_price_quantity: '适用于按小时、天、人数等计价：单价 × 实际工作量；录入工资和保险成本后估算项目毛利。', person_acceptance_amount: '适用于人员费用或验收金额：逐人／逐项录入客户确认金额和直接成本。' })[this.form.settlementTemplate] || '请选择与合同结算条款一致的模板。' },
    feeTotal() {
      return this.form.feeTerms.reduce((sum, term) => sum + Math.round(Number(term.amount || 0) * 100), 0) / 100
    },
    balanced() {
      return Math.round(this.feeTotal * 100) === Math.round(Number(this.form.amount) * 100)
    }
  },
  async mounted() {
    this.loading = true
    try {
      const [dictResponse, serviceFeeRules, templates] = await Promise.all([getDicts('crm_contract_service_type'), getDicts('ServiceFeeRules'), getDicts('crm_monthly_settlement_template'), this.searchCustomers()])
      this.services = dictResponse.data || []
      this.serviceFeeRules = serviceFeeRules.data || []
        this.settlementTemplates = templates.data || []
      if (this.contractId) {
        const res = await getContract(this.contractId)
          this.form = { billingMode: 'fixed', ...res.data, serviceConfig: { ...this.initialServiceConfig(res.data.serviceType), ...(res.data.serviceConfig || {}) } }
      }
      if (this.form.billingMode !== 'monthly') this.form.serviceFeeRule = undefined
      if (!this.form.settlementTemplate) this.form.settlementTemplate = this.defaultTemplate(this.form.serviceType)
      if (this.form.customerId && !this.customers.some(item => item.id === this.form.customerId))
        this.customers.push({ id: this.form.customerId, name: this.form.customerName || this.initial.customerName, ownerUserName: this.form.ownerUserName })
      try {
        this.fileList = JSON.parse(this.form.attachment || '[]').map((item, index) => ({ ...item, uid: `existing-${index}`, status: 'done' }))
      } catch (_) {
        this.fileList = []
      }
    } finally {
      this.loading = false
    }
  },
  methods: {
    serviceDefaults(code) {
      const noRecruit = ['full_risk_transfer','partial_risk_transfer','full_risk_dispatch_existing','partial_risk_dispatch_existing','payroll_only','social_insurance_only','payroll_and_social'].includes(code)
      const risk = code.startsWith('full_risk') ? 'full' : code.startsWith('partial_risk') ? 'partial' : 'none'
      return { recruitmentRequired: !noRecruit, serviceJdRequired:['full_risk_transfer','partial_risk_transfer','full_risk_dispatch_existing','partial_risk_dispatch_existing'].includes(code), payrollService: !['social_insurance_only','pure_recruitment_agency'].includes(code), socialInsuranceService: !['payroll_only','pure_recruitment_agency'].includes(code), housingFundService: false, commercialInsuranceService: false, riskSharing: risk, invoiceType: 'special', taxMethod: ['full_risk_dispatch_existing','partial_risk_dispatch_existing','labor_dispatch_recruitment'].includes(code) ? 'difference' : 'general', taxRate: 0, serviceFeePercent: 0, guaranteeDays: 0, billingBasis: '' }
    },
    initialServiceConfig(code) { return this.serviceDefaults(code) },
    defaultTemplate(code) { return ['pure_recruitment_agency','recruitment_outsourcing'].includes(code) ? 'person_acceptance_amount' : ['labor_outsourcing','position_outsourcing','business_outsourcing','flexible_employment'].includes(code) ? 'unit_price_quantity' : 'payroll_service_fee_percentage' },
    serviceTypeChanged(code) { this.form.serviceConfig = this.serviceDefaults(code); if (this.form.billingMode === 'monthly') this.form.settlementTemplate = this.defaultTemplate(code) },
    money,
    newTerm,
    async searchCustomers(name = '') {
      const res = await listContractCustomers({ name })
      this.customers = res.data || []
    },
    calculate(term) {
      if (term.chargeMode === 'rate') term.amount = Math.round(Number(term.baseAmount || 0) * Number(term.rate || 0)) / 100
    },
    onUpload(info) {
      this.fileList = info.fileList
      if (info.file.status === 'done') {
        if (info.file.response?.code !== 200) {
          this.fileList = this.fileList.filter(item => item.uid !== info.file.uid)
          this.$message.error(info.file.response?.msg || '上传失败')
        }
      } else if (info.file.status === 'error') {
        this.$message.error('附件上传失败，请重试')
      }
    },
    removeFile(file) {
      this.fileList = this.fileList.filter(item => item.uid !== file.uid)
      return true
    },
    async save() {
      if (this.loading || this.saving) return false
      this.saving = true
      try {
        const valid = await new Promise(resolve => this.$refs.form.validate(resolve))
        if (!valid) return false
        if (this.fileList.some(item => item.status === 'uploading' || item.status === 'error')) return this.$message.warning('请等待附件上传完成或移除失败的文件')
        this.form.attachment = JSON.stringify(this.fileList.map(item => ({ name: item.name, url: item.response?.url || item.url, fileName: item.response?.fileName || item.fileName })))
        const payload = { ...this.form, serviceFeeRule: this.form.billingMode === 'monthly' ? this.form.serviceFeeRule || null : null, feeTerms: this.form.billingMode === 'monthly' ? [] : this.form.feeTerms }
        const res = this.contractId ? await updateContract(this.contractId, payload) : await createContract(payload)
        if (!normalizeContractId(res.data?.id)) return this.$message.error('保存结果未返回有效合同编号，请刷新合同列表核对，避免重复提交')
        this.$message.success(this.contractId ? '合同修改已保存' : '合同已创建，可继续完善并提交审批')
        this.$emit('ok', res.data)
        return true
      } finally {
        this.saving = false
      }
    }
  }
}
</script>

<style lang="less" scoped>
.half { width: 48%; margin-right: 2%; margin-bottom: 8px; }
.section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  h3 {
    margin: 0;
  }
}
.muted {
  color: #667085;
  margin: 6px 0 16px;
}
.fee-editor {
  border: 1px solid #e5e9ee;
  border-radius: 6px;
  background: #fafbfc;
  padding: 14px 18px 0;
  margin-bottom: 14px;
}
.form-footer {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  padding-top: 16px;
  border-top: 1px solid #edf0f3;
}
</style>
