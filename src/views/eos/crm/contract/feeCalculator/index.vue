<template>
  <page-header-wrapper :breadcrumb="$store.getters.breadcrumb">
    <a-card :bordered="false">
      <a-tabs default-active-key="settlement"><a-tab-pane key="settlement" tab="合同结算规则与测算"><settlement-estimate /></a-tab-pane><a-tab-pane key="quick" tab="按服务费单位快速测算">
      <div class="head">
        <div><h2>合同费用测算</h2><p>按合同服务费规则估算岗位服务费、工资与其他保险费，结果可用于核对客户月度账单。</p></div>
        <a-space><a-button @click="reset">重置</a-button><a-button type="primary" icon="plus" @click="addRow">添加岗位</a-button></a-space>
      </div>
      <a-alert type="info" show-icon class="tw-mb-4" message="此页面仅测算，不会创建合同、客户账单、发票或工资记录；确认客户账单后，请到财务与回款管理登记。" />
      <div class="setup">
        <div class="field">
          <label>服务费规则 <span class="optional">非必选</span></label>
          <a-select v-model="ruleValue" allow-clear placeholder="请选择服务费规则" @change="ruleChanged">
            <a-select-option v-for="option in ruleOptions" :key="option.dictValue" :value="option.dictValue">{{ option.dictLabel }}</a-select-option>
          </a-select>
        </div>
        <div v-if="selectedRule && selectedRule.management" class="field"><label>管理费计量单位</label><a-select v-model="managementUnitValue" allow-clear placeholder="请选择管理费计量单位"><a-select-option v-for="unit in unitOptions" :key="unit.dictValue" :value="unit.dictValue">{{ unit.dictLabel }}</a-select-option></a-select></div>
        <div v-if="selectedRule && !selectedRule.management" class="field">
          <label>工资计量单位</label>
          <a-select v-model="wageUnit" allow-clear placeholder="请选择工资计量单位">
            <a-select-option v-for="unit in wageUnits" :key="unit.value" :value="unit.value">{{ unit.label }}</a-select-option>
          </a-select>
        </div>
        <div class="field"><label>服务月份</label><a-month-picker v-model="serviceMonth" value-format="YYYY-MM" class="tw-w-full" placeholder="选择服务月份" /></div>
      </div>
      <a-alert v-if="selectedRule" type="info" show-icon class="tw-mb-4" :message="selectedRule.description" />
      <a-alert v-else type="warning" show-icon class="tw-mb-4" message="请选择服务费规则以测算服务费；未选规则时仍可先计算工资和其他保险费。" />
      <a-alert v-if="selectedRule && selectedRule.management && !selectedRule.unit" type="warning" show-icon class="tw-mb-4" message="请选择管理费计量单位后再核对管理费金额。" />
      <a-alert v-if="selectedRule && !selectedRule.management && selectedRule.percentage && !wageUnit" type="warning" show-icon class="tw-mb-4" message="百分比规则不包含工资单位，请先选择工资计量单位后再核对工资金额。" />

      <a-table :data-source="rows" :columns="columns" row-key="key" :pagination="false" bordered size="small" :scroll="{ x: 1450 }">
        <template slot="job" slot-scope="_, row"><a-input v-model="row.jobName" placeholder="例如：客服专员" /></template>
        <template slot="serviceUnitPrice" slot-scope="_, row"><a-input-number v-model="row.serviceUnitPrice" :min="0" :precision="2" class="tw-w-full" /></template>
        <template slot="headcount" slot-scope="_, row"><a-input-number v-model="row.headcount" :min="0" :precision="0" class="tw-w-full" /></template>
        <template slot="quantity" slot-scope="_, row"><a-input-number v-model="row.quantity" :min="0" :precision="2" class="tw-w-full" /></template>
        <template slot="serviceBase" slot-scope="_, row"><a-input-number v-model="row.serviceBase" :min="0" :precision="2" class="tw-w-full" /></template>
        <template slot="servicePercent" slot-scope="_, row"><a-input-number v-model="row.servicePercent" :min="0" :max="100" :precision="2" class="tw-w-full" /></template>
        <template slot="fixedFeeAmount" slot-scope="_, row"><a-input-number v-model="row.fixedFeeAmount" :min="0" :precision="2" class="tw-w-full" /></template>
        <template slot="wageUnitPrice" slot-scope="_, row"><a-input-number v-model="row.wageUnitPrice" :min="0" :precision="2" class="tw-w-full" /></template>
        <template slot="insurance" slot-scope="_, row"><a-input-number v-model="row.insurancePerPerson" :min="0" :precision="2" class="tw-w-full" /></template>
        <template slot="serviceFee" slot-scope="_, row">{{ money(serviceFee(row)) }}</template>
        <template slot="wage" slot-scope="_, row">{{ money(wageTotal(row)) }}</template>
        <template slot="insuranceTotal" slot-scope="_, row">{{ money(insuranceTotal(row)) }}</template>
        <template slot="invoice" slot-scope="_, row"><strong>{{ money(invoiceAmount(row)) }}</strong></template>
        <template slot="action" slot-scope="_, row"><a-popconfirm title="确定移除此岗位吗？" @confirm="removeRow(row.key)"><a-button type="link" icon="delete">移除</a-button></a-popconfirm></template>
      </a-table>
      <div class="totals">
        <div><span>服务费</span><strong>¥ {{ money(totalServiceFee) }}</strong></div>
        <div><span>工资金额</span><strong>¥ {{ money(totalWages) }}</strong></div>
        <div><span>其他保险费</span><strong>¥ {{ money(totalInsurance) }}</strong></div>
        <div class="grand"><span>预计开票金额</span><strong>¥ {{ money(totalInvoice) }}</strong></div>
      </div>
      <p class="formula">{{ formulaText }}</p>
      <a-alert v-if="selectedRule" type="info" show-icon message="提成计算时只将服务费计入可提成服务收入；工资及其他保险费属于代付/成本部分，不计入服务费提成基数。实际金额以双方确认账单及财务确认到账为准。" />
      </a-tab-pane></a-tabs>
    </a-card>
  </page-header-wrapper>
</template>

<script>
import { getDicts } from '/src/api/system/dict/data.js'
import SettlementEstimate from './SettlementEstimate.vue'
import { serviceFeeRuleDefinition, managementFeeUnit, feeUnitKey } from '../serviceFeeRules.js'

const descriptions = {
  month: '元/人/月：服务费按单人月单价 × 当期有效在岗人数 × 结算月数计算；单月账单通常填 1 个月。适用于长期稳定人员外包、转移外包、劳务派遣等按月收取管理费的场景。',
  day: '元/人/天：服务费按单人日单价 × 人数 × 实际出勤天数计算。适用于短期项目、临时支援和按天用工。',
  hour: '元/人/小时：服务费按单人时单价 × 人数 × 当期核定工时计算。适用于排班浮动、工时制和弹性排班岗位。',
  occasion: '元/人/次：服务费按单人次单价 × 实际服务人次计算。适用于入职、异动、离职手续等单次人事代办服务。',
  percentage: '固定百分比：服务费按约定计提基数 × 约定百分比计算。适用于按薪资基数计提服务费，计提基数应在合同中提前约定，通常为客户薪资总额。'
}

function unitKey(option) {
  const value = String(option?.dictValue || '').toLowerCase()
  const label = String(option?.dictLabel || '').replace(/\s/g, '')
  if (/月|month/.test(label + value)) return 'month'
  if (/天|日|day/.test(label + value)) return 'day'
  if (/小时|时|hour/.test(label + value)) return 'hour'
  if (/次|occasion|times/.test(label + value)) return 'occasion'
  if (/固定百分比|百分比|percentage|percent/.test(label + value)) return 'percentage'
  return ''
}

const blankRow = () => ({ key: Date.now() + '-' + Math.random(), jobName: '', serviceUnitPrice: 0, serviceBase: 0, servicePercent: 0, fixedFeeAmount: 0, headcount: 0, quantity: 0, wageUnitPrice: 0, insurancePerPerson: 0 })

export default {
  name: 'ContractFeeCalculator',
  components: { SettlementEstimate },
  data: () => ({ loading: false, ruleOptions: [], unitOptions: [], ruleValue: undefined, managementUnitValue: undefined, wageUnit: undefined, serviceMonth: undefined, rows: [blankRow()] }),
  computed: {
    wageUnits() { return this.unitOptions.map(item=>({value:item.dictValue,label:item.dictLabel})) },
    selectedRule() {
      const option = this.ruleOptions.find(item => item.dictValue === this.ruleValue)
      if (!option) return null
      const definition = serviceFeeRuleDefinition(option.dictValue)
      const key = definition ? definition.management ? feeUnitKey(managementFeeUnit(option.dictValue,{managementFeeUnit:this.managementUnitValue})) : 'percentage' : unitKey(option)
      const management = definition ? definition.management : !!key && key !== 'percentage'
      const percentage = definition ? definition.percentage : key === 'percentage'
      return {
        ...option,
        management, percentage, fixed: !!definition?.fixed,
        unit: key,
        unitLabel: this.unitOptions.find(item=>feeUnitKey(item.dictValue)===key)?.dictLabel || { month: '元/人/月', day: '元/人/天', hour: '元/人/小时', occasion: '元/人/次' }[key] || '单位未选',
        quantityLabel: { month: '结算月数', day: '实际出勤天数', hour: '人均核定工时', occasion: '实际服务人次' }[key] || '计量数量',
        description: definition?.fixed ? '逐人或逐项填写双方确认的固定服务费，工资及保险等代付费用单独计算。' : (descriptions[key] || option.dictLabel) + (management && percentage ? ' 同时加上代发计费基数×约定百分比，管理费不计入代发基数。' : '')
      }
    },
    columns() {
      const quantityTitle = this.selectedRule?.quantityLabel || '计量数量'
      const purePercentage = !!this.selectedRule && !this.selectedRule.management
      const wageQuantityTitle = purePercentage ? ({ month: '工资月数', day: '工资出勤天数', hour: '工资核定工时', occasion: '工资计次' }[feeUnitKey(this.wageUnit)] || '工资计量数量') : quantityTitle
      const wageUnitLabel = purePercentage
        ? this.wageUnits.find(unit => unit.value === this.wageUnit)?.label || '工资单位未选'
        : this.selectedRule?.unitLabel || '工资单位未选'
      const percentage = this.selectedRule?.percentage
      const management = !this.selectedRule || this.selectedRule.management
      return [
        { title: '岗位名称', key: 'job', fixed: 'left', width: 160, scopedSlots: { customRender: 'job' } },
        ...(this.selectedRule?.fixed ? [{ title: '固定服务费／验收服务费（元）', key: 'fixedFeeAmount', width: 190, scopedSlots: { customRender: 'fixedFeeAmount' } }] : []),
        ...(percentage ? [
          { title: '约定计提基数（元）', key: 'serviceBase', width: 170, scopedSlots: { customRender: 'serviceBase' } },
          { title: '约定百分比（%）', key: 'servicePercent', width: 150, scopedSlots: { customRender: 'servicePercent' } }
        ] : []),
        ...(management ? [
          { title: '服务单价（' + (this.selectedRule?.unitLabel || '单位未选') + '）', key: 'serviceUnitPrice', width: 175, scopedSlots: { customRender: 'serviceUnitPrice' } },
          { title: '服务人数', key: 'headcount', width: 110, scopedSlots: { customRender: 'headcount' } },
          { title: quantityTitle, key: 'quantity', width: 150, scopedSlots: { customRender: 'quantity' } }
        ] : []),
        { title: '工资单价（' + wageUnitLabel + '）', key: 'wageUnitPrice', width: 190, scopedSlots: { customRender: 'wageUnitPrice' } },
        ...(purePercentage ? [
          { title: '工资人数', key: 'headcount', width: 110, scopedSlots: { customRender: 'headcount' } },
          { title: wageQuantityTitle, key: 'quantity', width: 150, scopedSlots: { customRender: 'quantity' } }
        ] : []),
        { title: '其他保险费（元/人/月）', key: 'insurance', width: 180, scopedSlots: { customRender: 'insurance' } },
        { title: '服务费（元）', key: 'serviceFee', width: 130, scopedSlots: { customRender: 'serviceFee' } },
        { title: '工资（元）', key: 'wage', width: 130, scopedSlots: { customRender: 'wage' } },
        { title: '其他保险费（元）', key: 'insuranceTotal', width: 150, scopedSlots: { customRender: 'insuranceTotal' } },
        { title: '开票金额（元）', key: 'invoice', width: 145, scopedSlots: { customRender: 'invoice' } },
        { title: '操作', key: 'action', fixed: 'right', width: 90, scopedSlots: { customRender: 'action' } }
      ]
    },
    totalServiceFee() { return this.sum(this.rows.map(row => this.serviceFee(row))) },
    totalWages() { return this.sum(this.rows.map(row => this.wageTotal(row))) },
    totalInsurance() { return this.sum(this.rows.map(row => this.insuranceTotal(row))) },
    totalInvoice() { return this.totalServiceFee + this.totalWages + this.totalInsurance },
    formulaText() {
      const management = this.selectedRule?.unit === 'occasion' ? '管理费单价 × 实际服务人次' : '管理费单价 × 人数 × 对应计量数量'
      const serviceFormula = this.selectedRule ? '服务费 = ' + [this.selectedRule.management ? management : '', this.selectedRule.percentage ? '代发计费基数 × 约定百分比' : '', this.selectedRule.fixed ? '双方确认的固定服务费' : ''].filter(Boolean).join(' + ') : '服务费待选择规则后计算'
      const wageFormula = (this.selectedRule?.management ? this.selectedRule.unit : feeUnitKey(this.wageUnit)) === 'occasion' ? '工资单价 × 实际服务人次' : '工资单价 × 工资人数 × 工资计量数量'
      return serviceFormula + '；工资 = '+wageFormula+'；其他保险费 = 每人每月保险费 × 人数；预计开票金额 = 服务费 + 工资 + 其他保险费。'
    }
  },
  async created() {
    this.loading = true
    try {
      const [dicts, units] = await Promise.all([getDicts('ServiceFeeRules'),getDicts('FeeJldw')])
      this.ruleOptions = dicts.data || [];this.unitOptions=units.data||[]
    } catch (error) {
      this.$message.error(error.message || '测算选项加载失败')
    } finally { this.loading = false }
  },
  methods: {
    ruleChanged() { if(!this.selectedRule?.management)this.managementUnitValue=undefined;this.wageUnit=undefined },
    money(value) { return Number(value || 0).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 }) },
    sum(values) { return Math.round(values.reduce((total, value) => total + Number(value || 0), 0) * 100) / 100 },
    serviceFee(row) {
      if (!this.selectedRule) return 0
      const quantity = Number(row.quantity || 0)
      const people = this.selectedRule.unit === 'occasion' ? 1 : Number(row.headcount || 0)
      const management = this.selectedRule.management && this.selectedRule.unit ? Math.round(Number(row.serviceUnitPrice || 0) * people * quantity * 100) / 100 : 0
      const percentage = this.selectedRule.percentage ? Math.round(Number(row.serviceBase || 0) * Number(row.servicePercent || 0)) / 100 : 0
      return this.sum([management,percentage,this.selectedRule.fixed?Number(row.fixedFeeAmount||0):0])
    },
    wageTotal(row) {
      if (this.selectedRule && (this.selectedRule.management ? !this.selectedRule.unit : !this.wageUnit)) return 0
      const unit = this.selectedRule?.management ? this.selectedRule.unit : feeUnitKey(this.wageUnit)
      return Math.round(Number(row.wageUnitPrice || 0) * (unit === 'occasion' ? 1 : Number(row.headcount || 0)) * Number(row.quantity || 0) * 100) / 100
    },
    insuranceTotal(row) { return Math.round(Number(row.insurancePerPerson || 0) * Number(row.headcount || 0) * 100) / 100 },
    invoiceAmount(row) { return this.serviceFee(row) + this.wageTotal(row) + this.insuranceTotal(row) },
    addRow() { this.rows.push(blankRow()) },
    removeRow(key) { this.rows = this.rows.filter(row => row.key !== key); if (!this.rows.length) this.addRow() },
    reset() { this.ruleValue = undefined; this.managementUnitValue=undefined;this.wageUnit = undefined; this.serviceMonth = undefined; this.rows = [blankRow()] }
  }
}
</script>

<style scoped>
.head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; margin-bottom: 16px; }
.head h2 { margin: 0 0 6px; } .head p, .formula { color: #667085; margin: 0; }
.setup { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 16px; margin: 18px 0; }
.field { display: flex; flex-direction: column; gap: 7px; } .field label { color: #344054; font-weight: 500; } .optional { color: #98a2b3; font-weight: 400; }
.totals { display: flex; justify-content: flex-end; gap: 26px; flex-wrap: wrap; padding: 18px 0; } .totals div { display: flex; flex-direction: column; gap: 5px; color: #667085; } .totals strong { font-size: 18px; color: #344054; } .totals .grand strong { color: #0eb3a2; font-size: 22px; }
.formula { margin: 0 0 14px; }
@media(max-width: 760px) { .head { flex-direction: column; } .setup { grid-template-columns: 1fr; } }
</style>
