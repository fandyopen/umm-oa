<template>
  <div class="project-service-settings" :class="{ compact }">
    <a-divider v-if="!compact" orientation="left">项目服务与计费</a-divider>
    <a-alert v-if="!compact" type="info" show-icon class="notice" message="服务内容和服务费规则只作用于本项目，同一合同下其他项目独立配置。已提交的交接、工资及账单保留原快照。" />
    <a-form-model-item label="是否包含招聘交付" class="wide">
      <a-radio-group :value="config.recruitmentRequired" :disabled="recruitmentLocked" @change="e=>setConfig('recruitmentRequired',e.target.value)"><a-radio :value="true">需要招聘</a-radio><a-radio :value="false">客户提供人员／不招聘</a-radio></a-radio-group>
      <div v-if="!compact" class="hint">招聘项目准备 JD、分配交付人员；非招聘项目通过项目交接安排办事负责人。</div>
    </a-form-model-item>
    <a-form-model-item v-if="config.recruitmentRequired" label="新入职人员劳动关系" class="wide"><a-radio-group :value="config.employmentEmployer || 'client'" @change="e=>setConfig('employmentEmployer',e.target.value)"><a-radio value="client">客户聘用</a-radio><a-radio value="company">本公司聘用（项目外包员工）</a-radio></a-radio-group><div v-if="!compact" class="hint">客户聘用只登记项目招聘成果；本公司聘用在实际入职后办理外包建档。已有入职记录保留原劳动关系。</div></a-form-model-item>
    <a-form-model-item label="包含服务内容" class="wide"><div class="services"><a-checkbox v-for="item in serviceFields" :key="item[0]" :checked="config[item[0]]" @change="e=>setConfig(item[0],e.target.checked)">{{ item[1] }}</a-checkbox></div></a-form-model-item>
    <a-form-model-item v-if="config.recruitmentRequired && billingMode==='monthly'" label="招聘保证期（天）"><a-input-number :value="config.guaranteeDays" :min="0" :max="3650" :precision="0" @change="v=>setConfig('guaranteeDays',v)" /><div v-if="!compact" class="hint">用于本项目新入职记录的保证期，无保证期填0；已入职记录不变。固定金额合同仍沿用对应收费条款的保证期。</div></a-form-model-item>
    <a-form-model-item label="服务费规则">
      <a-select :value="value.serviceFeeRule || undefined" allow-clear placeholder="选择项目服务费规则（可选）" @change="setRule">
        <a-select-option v-if="value.serviceFeeRule && !rules.some(r=>r.value===value.serviceFeeRule)" :value="value.serviceFeeRule" disabled>{{ value.serviceFeeRule }}（历史规则）</a-select-option>
        <a-select-option v-for="item in rules" :key="item.value" :value="item.value">{{ item.label }}</a-select-option>
      </a-select>
    </a-form-model-item>
    <a-form-model-item v-if="rule && rule.management" label="管理费计量单位" required><a-select :value="config.managementFeeUnit" allow-clear placeholder="选择元/人/月、天、时或次" @change="v=>setConfig('managementFeeUnit',v)"><a-select-option v-for="item in feeUnits" :key="item.value" :value="item.value">{{ item.label }}</a-select-option></a-select></a-form-model-item>
    <a-form-model-item v-if="rule && rule.management" label="签约服务单价"><a-input-number :value="config.signedUnitPrice" :min="0" :precision="2" placeholder="选填" @change="v=>setConfig('signedUnitPrice',v)" /> {{ (feeUnits.find(item => item.value === config.managementFeeUnit) || {}).label }}</a-form-model-item>
    <a-form-model-item v-if="rule && rule.percentage" label="代发服务费比例（%）"><a-input-number :value="config.serviceFeePercent" :min="0" :max="100" :precision="2" @change="v=>setConfig('serviceFeePercent',v)" /></a-form-model-item>
    <a-form-model-item v-if="rule && rule.management && !rule.percentage" label="客户计价口径" class="wide"><a-radio-group :value="config.pricingMode" @change="e=>setConfig('pricingMode',e.target.value)"><a-radio value="separate">管理费另收，代付费用另加</a-radio><a-radio value="bundled">综合含税报价，已含人工保险</a-radio></a-radio-group></a-form-model-item>
    <p v-if="!rules.length" class="hint">{{ dictionaryError ? '字典加载失败，请刷新重试。' : '暂无启用的服务费规则，可在系统数据字典 ServiceFeeRules 中维护。' }}</p>
    <p v-if="compact" class="hint">服务与计费仅对本项目生效。票种、计税方式和税率在开票时核对。</p>
    <p v-else class="hint">服务费规则使用数据字典编码，改名不影响计算。实际票种、计税方式和税率在开票环节核对。</p>
  </div>
</template>
<script>
import { getDicts } from '/src/api/system/dict/data.js'
import { serviceFeeRuleDefinition } from '../../crm/contract/serviceFeeRules.js'
export default {
  name: 'ProjectServiceSettings',
  props: { value: { type: Object, required: true }, options: { type: Object, default: () => ({}) }, compact: Boolean, recruitmentLocked: Boolean, billingMode: { type: String, default: 'monthly' } },
  data: () => ({ dictionaryRules: [], dictionaryUnits: [], dictionaryError: false, serviceFields: [['payrollService', '代发工资'], ['socialInsuranceService', '代缴社保'], ['housingFundService', '代缴公积金'], ['commercialInsuranceService', '商业保险']] }),
  computed: {
    config() { return { recruitmentRequired: false, payrollService: false, socialInsuranceService: false, housingFundService: false, commercialInsuranceService: false, serviceFeePercent: 0, guaranteeDays: 0, pricingMode: 'separate', ...(this.value.serviceConfig || {}) } },
    rules() { return (this.options.serviceFeeRules || this.dictionaryRules).map(this.normalizeOption) },
    feeUnits() { return (this.options.feeUnits || this.dictionaryUnits).map(this.normalizeOption) },
    rule() { return serviceFeeRuleDefinition(this.value.serviceFeeRule) }
  },
  async mounted() {
    if (this.options.serviceFeeRules && this.options.feeUnits) return
    try {
      const [rules, units] = await Promise.all([getDicts('ServiceFeeRules'), getDicts('FeeJldw')])
      this.dictionaryRules = rules.data || []; this.dictionaryUnits = units.data || []
    } catch (_) { this.dictionaryError = true; this.$message.error('项目服务费字典加载失败，请刷新重试') }
  },
  methods: {
    normalizeOption(item) { return { value: item.value ?? item.dictValue, label: item.label ?? item.dictLabel } },
    setConfig(key, value) { this.$emit('input', { ...this.value, serviceConfig: { ...this.config, [key]: value } }) },
    setRule(value) {
      const rule = serviceFeeRuleDefinition(value)
      const config = { ...this.config }
      if (!rule?.management) delete config.managementFeeUnit
      if (!rule?.percentage) config.serviceFeePercent = 0
      if (!rule?.management || rule?.percentage) config.pricingMode = 'separate'
      this.$emit('input', { ...this.value, serviceFeeRule: value || '', serviceConfig: config })
    }
  }
}
</script>
<style scoped>
.compact { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px 16px; }
.compact .wide, .compact .hint { grid-column: 1 / -1; }
.compact .services { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); }
.compact .services .ant-checkbox-wrapper { margin-left: 0; }
.compact .ant-input-number { width: 100%; }
.compact .hint { margin: 0; }
@media (max-width: 560px) { .compact { grid-template-columns: minmax(0, 1fr); } }
.notice { margin-bottom: 16px; }
.services { display: flex; flex-wrap: wrap; gap: 8px 14px; }
.hint { color: #8590a2; font-size: 12px; line-height: 1.7; margin: 6px 0; }
</style>
