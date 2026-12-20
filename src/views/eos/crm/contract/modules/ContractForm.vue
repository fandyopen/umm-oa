<template>
  <a-spin :spinning="loading">
    <a-form-model ref="form" :model="form" :rules="formRules" layout="vertical">
      <a-alert v-if="form.effectiveVersion" type="info" show-icon :message="`正在编辑新版本，V${form.effectiveVersion} 继续生效，新版本审批并签署后替换。`" class="tw-mb-4" />
      <a-row :gutter="20" class="contract-form-grid">
        <a-col :xs="24" :md="12"><a-form-model-item label="关联客户" prop="customerId"><a-select v-model="form.customerId" show-search :disabled="!!contractId || !!initial.customerId" :filter-option="false" placeholder="搜索并选择客户" @search="searchCustomers"><a-select-option v-for="item in customers" :key="item.id" :value="item.id">{{ item.name }} · {{ item.ownerUserName || '未分配' }}</a-select-option></a-select></a-form-model-item></a-col>
        <a-col :xs="24" :md="12"><a-form-model-item label="合同名称" prop="name"><a-input v-model="form.name" :max-length="200" placeholder="例如：年度招聘服务合同" /></a-form-model-item></a-col>
        <a-col :xs="24" :md="12"><a-form-model-item label="合同编号"><a-input v-model="form.code" :disabled="!!contractId" :max-length="80" placeholder="留空自动生成唯一编号" /></a-form-model-item></a-col>
        <a-col v-if="form.serviceConfig.recruitmentRequired" :xs="24" :md="12"><a-form-model-item label="招聘服务类型" prop="serviceType"><a-select v-model="form.serviceType" show-search option-filter-prop="children" placeholder="请选择合同分类"><a-select-option v-for="item in services" :key="item.dictValue" :value="item.dictValue" :disabled="item.status && item.status !== '0'">{{ item.dictLabel }}</a-select-option></a-select></a-form-model-item></a-col>
        <a-col :span="24"><div class="form-section-title">服务内容</div></a-col>
        <a-col :xs="24" :md="8"><a-form-model-item label="是否包含招聘交付"><a-radio-group v-model="form.serviceConfig.recruitmentRequired"><a-radio :value="true">需要招聘</a-radio><a-radio :value="false">客户提供人员／不招聘</a-radio></a-radio-group></a-form-model-item></a-col>
        <a-col :xs="24" :md="8"><a-form-model-item label="有无责任"><a-radio-group v-model="form.serviceConfig.responsibility"><a-radio value="full">全责任</a-radio><a-radio value="partial">半责任</a-radio><a-radio value="none">无责任</a-radio></a-radio-group></a-form-model-item></a-col>
        <a-col :xs="24" :md="8"><a-form-model-item label="包含服务内容"><div class="service-checkboxes"><a-checkbox v-model="form.serviceConfig.payrollService">代发工资</a-checkbox><a-checkbox v-model="form.serviceConfig.socialInsuranceService">代缴社保</a-checkbox><a-checkbox v-model="form.serviceConfig.housingFundService">代缴公积金</a-checkbox><a-checkbox v-model="form.serviceConfig.commercialInsuranceService">商业保险</a-checkbox></div></a-form-model-item></a-col>
        <a-col v-if="form.billingMode === 'monthly' && form.serviceConfig.recruitmentRequired" :xs="24" :md="12"><a-form-model-item label="招聘保证期（天）"><a-input-number v-model="form.serviceConfig.guaranteeDays" :min="0" :max="3650" :precision="0" class="tw-w-full" /><div class="muted">用于入职后的保证期跟踪，无保证期约定填0。</div></a-form-model-item></a-col>
        <a-col :span="24"><a-alert class="section-guidance" type="info" show-icon :message="serviceTypeGuidance" /></a-col>
        <a-col :span="24"><div class="form-section-title">结算与收费</div></a-col>
        <a-col :span="24"><a-form-model-item label="结算方式" prop="billingMode"><a-radio-group v-model="form.billingMode" button-style="solid"><a-radio-button value="monthly">按月结算</a-radio-button><a-radio-button value="fixed">固定金额</a-radio-button></a-radio-group></a-form-model-item></a-col>
        <template v-if="form.billingMode === 'monthly'">
          <a-col v-if="selectedFeeRule && selectedFeeRule.management && !selectedFeeRule.percentage" :span="24"><a-form-model-item label="客户计价口径"><a-radio-group v-model="form.serviceConfig.pricingMode"><a-radio value="separate">管理费另收，工资及代缴费用另加</a-radio><a-radio value="bundled">综合含税报价，已包含人工及保险</a-radio></a-radio-group></a-form-model-item></a-col>
          <a-col :xs="24" :md="feeRuleColumnSpan"><a-form-model-item label="服务费规则"><a-select v-model="form.serviceFeeRule" allow-clear placeholder="请选择服务费规则（可选）" @change="serviceFeeRuleChanged"><a-select-option v-for="item in serviceFeeRules" :key="item.dictValue" :value="item.dictValue">{{ item.dictLabel }}</a-select-option></a-select></a-form-model-item></a-col>
          <a-col v-if="selectedFeeRule && selectedFeeRule.management" :xs="24" :md="feeRuleColumnSpan"><a-form-model-item label="管理费计量单位" required><a-select v-model="form.serviceConfig.managementFeeUnit" allow-clear placeholder="请选择管理费计量单位"><a-select-option v-for="item in feeUnits" :key="item.dictValue" :value="item.dictValue">{{ item.dictLabel }}</a-select-option></a-select></a-form-model-item></a-col>
          <a-col v-if="selectedFeeRule && selectedFeeRule.percentage" :xs="24" :md="feeRuleColumnSpan"><a-form-model-item label="代发服务费比例（%）"><a-input-number v-model="form.serviceConfig.serviceFeePercent" :min="0" :max="100" :precision="2" class="tw-w-full" /></a-form-model-item></a-col>
          <a-col :span="24"><a-alert type="info" show-icon class="section-guidance" :message="feeRuleGuidance" /></a-col>
        </template>
        <a-col :span="24"><div class="form-section-title">开票约定</div></a-col>
        <a-col :xs="24" :md="8"><a-form-model-item label="发票类型"><a-select v-model="form.serviceConfig.invoiceType"><a-select-option value="special">增值税专用发票</a-select-option><a-select-option value="ordinary">增值税普通发票</a-select-option></a-select></a-form-model-item></a-col>
        <a-col :xs="24" :md="8"><a-form-model-item label="计税方式"><a-select v-model="form.serviceConfig.taxMethod"><a-select-option value="general">一般计税</a-select-option><a-select-option value="difference">差额计税</a-select-option><a-select-option value="exempt">免税／其他</a-select-option></a-select></a-form-model-item></a-col>
        <a-col :xs="24" :md="8"><a-form-model-item label="约定税率（%）"><a-input-number v-model="form.serviceConfig.taxRate" :min="0" :max="100" :precision="2" class="tw-w-full" /></a-form-model-item></a-col>
        <a-col :span="24"><div class="form-section-title">金额与服务期限</div></a-col>
        <a-col :xs="24" :md="8"><a-form-model-item :label="form.billingMode === 'monthly' ? '预估年金额（元）' : '合同金额（元）'" prop="amount"><a-input-number v-model="form.amount" :min="form.billingMode === 'monthly' ? 0 : 0.01" :precision="2" class="tw-w-full" /></a-form-model-item></a-col>
        <a-col :xs="24" :md="8"><a-form-model-item label="服务开始日期" prop="startDate"><a-date-picker v-model="form.startDate" value-format="YYYY-MM-DD" class="tw-w-full" /></a-form-model-item></a-col>
        <a-col :xs="24" :md="8"><a-form-model-item label="服务结束日期" prop="endDate"><a-date-picker v-model="form.endDate" value-format="YYYY-MM-DD" class="tw-w-full" /></a-form-model-item></a-col>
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
import { serviceFeeRuleDefinition, settlementTemplateForRule } from '../serviceFeeRules.js'

export default {
  name: 'CrmContractForm',
  props: { contractId: { type: Number, default: 0 }, initial: { type: Object, default: () => ({}) } },
  data() {
    return {
      loading: false,
      saving: false,
      customers: [],
      fileList: [],
      services: [],
      serviceFeeRules: [], feeUnits: [],
      uploadUrl: `${import.meta.env.VITE_APP_BASE_API}/common/upload`,
      uploadHeaders: { Authorization: `Bearer ${storage.get(ACCESS_TOKEN)}` },
      form: { customerId: undefined, name: '', code: '', serviceType: undefined, billingMode: 'monthly', serviceFeeRule: undefined, settlementTemplate: 'unit_price_quantity', serviceConfig: { pricingMode: 'separate', recruitmentRequired: false, responsibility:'none', payrollService: true, socialInsuranceService: true, housingFundService: false, commercialInsuranceService: false, invoiceType: 'special', taxMethod: 'general', taxRate: 0, serviceFeePercent: 0, guaranteeDays: 0, billingBasis: '' }, amount: 0, startDate: today(), endDate: '', feeTerms: [newTerm()], attachment: '', remark: '', ...this.initial },
      rules: Object.fromEntries(['customerId', 'name', 'serviceType', 'amount', 'startDate', 'endDate'].map(key => [key, [{ required: true, message: '请完善此项', trigger: 'change' }]]))
    }
  },
  computed: {
    formRules() { return {...this.rules,serviceType:this.form.serviceConfig.recruitmentRequired?this.rules.serviceType:[],amount:this.form.billingMode==='monthly'?[]:[{required:true,message:'请填写合同金额',trigger:'change'}]} },
    selectedFeeRule() { return serviceFeeRuleDefinition(this.form.serviceFeeRule) },
    feeRuleColumnSpan() { const rule=this.selectedFeeRule;return rule?.management && rule?.percentage ? 8 : rule?.management || rule?.percentage ? 12 : 24 },
      serviceTypeGuidance() { return this.form.serviceConfig.recruitmentRequired ? '需要招聘交付：合同生效后建立项目、准备 JD 并分配交付人员；结算单按合同模板汇总实际工作量。' : '不需要招聘交付：项目用于服务履约与月结；录入人员工资、社保或客户确认金额后计算账单。' },
      feeRuleGuidance() { if(this.form.serviceConfig.pricingMode==='bundled')return '客户应付按综合含税单价乘工作量计算，人工保险已含，不重复加收；个人实际工资和缴费另按人录入，用于内部成本。';const rule=this.selectedFeeRule;if(!rule)return '选择服务费规则后，系统自动生成结算明细。历史合同继续保留原结算口径。';return (rule.management?'管理费按单价×本期汇总数量计算。':'')+(rule.percentage?'代发服务费按本期代发计费基数×合同约定比例计算。':'')+(rule.fixed?'结算时逐人或逐项填写客户确认的固定服务费／验收服务费。':'')+'工资、社保等代付款按勾选的服务内容分别录入，结算时自动生成客户应付和提成基数。' },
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
      const [dictResponse, serviceFeeRules, feeUnits] = await Promise.all([getDicts('crm_contract_service_type'), getDicts('ServiceFeeRules'), getDicts('FeeJldw'), this.searchCustomers()])
      this.services = dictResponse.data || []
      if(!this.contractId && !this.form.serviceType)this.form.serviceType=this.services[0]?.dictValue
      this.serviceFeeRules = serviceFeeRules.data || []
      this.feeUnits = feeUnits.data || []
      if (this.contractId) {
        const res = await getContract(this.contractId)
          this.form = { billingMode: 'fixed', ...res.data, serviceConfig: { ...this.initialServiceConfig(res.data.serviceType), ...(res.data.serviceConfig || {}) } }
      }
      if(this.form.serviceType && !this.services.some(item=>item.dictValue===this.form.serviceType))this.services.push({dictValue:this.form.serviceType,dictLabel:this.form.serviceTypeLabel || this.form.serviceType,status:'1'})
      const oldBasis=this.form.serviceConfig.billingBasis
      if(oldBasis && !String(this.form.remark||'').includes(oldBasis))this.form.remark=[this.form.remark,'计费口径说明\n'+oldBasis].filter(Boolean).join('\n')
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
    serviceFeeRuleChanged() { if (!this.selectedFeeRule?.management) this.$set(this.form.serviceConfig,'managementFeeUnit',undefined);if(!this.selectedFeeRule?.management||this.selectedFeeRule?.percentage)this.$set(this.form.serviceConfig,'pricingMode','separate');this.form.settlementTemplate=settlementTemplateForRule(this.form.serviceFeeRule,this.form.settlementTemplate) },
    serviceDefaults() {
      return { recruitmentRequired: false, responsibility:'none',payrollService:false,socialInsuranceService:false,housingFundService:false,commercialInsuranceService:false,invoiceType:'special',taxMethod:'general',taxRate:0,serviceFeePercent:0,guaranteeDays:0,billingBasis:'' }
    },
    initialServiceConfig(code) { return this.serviceDefaults(code) },
    defaultTemplate() { return 'unit_price_quantity' },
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
        if (this.form.billingMode === 'monthly' && this.selectedFeeRule?.management && !this.form.serviceConfig.managementFeeUnit) return this.$message.warning('请选择管理费计量单位')
        if (this.fileList.some(item => item.status === 'uploading' || item.status === 'error')) return this.$message.warning('请等待附件上传完成或移除失败的文件')
        this.form.attachment = JSON.stringify(this.fileList.map(item => ({ name: item.name, url: item.response?.url || item.url, fileName: item.response?.fileName || item.fileName })))
        const payload = { ...this.form, serviceConfig: { ...this.form.serviceConfig, managementFeeUnit: this.form.billingMode === 'monthly' && this.selectedFeeRule?.management ? this.form.serviceConfig.managementFeeUnit : null }, settlementTemplate: this.form.billingMode === 'monthly' ? settlementTemplateForRule(this.form.serviceFeeRule,this.form.settlementTemplate) : null, serviceFeeRule: this.form.billingMode === 'monthly' ? this.form.serviceFeeRule || null : null, feeTerms: this.form.billingMode === 'monthly' ? [] : this.form.feeTerms }
        delete payload.serviceConfig.serviceJdRequired;delete payload.serviceConfig.riskSharing
        if(!payload.serviceConfig.recruitmentRequired)payload.serviceType=''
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
.contract-form-grid { display: flex; flex-wrap: wrap; align-items: flex-start; }
.contract-form-grid::before, .contract-form-grid::after { display: none; }
.form-section-title { font-size: 14px; font-weight: 600; color: #344054; border-bottom: 1px solid #edf0f3; padding-bottom: 8px; margin: 2px 0 16px; }
.section-guidance { margin-bottom: 20px; }
.service-checkboxes { display: flex; flex-wrap: wrap; gap: 8px 14px; }
.service-checkboxes .ant-checkbox-wrapper { margin-left: 0; }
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
