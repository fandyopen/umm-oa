<template>
  <section>
    <h2>合同费用结算</h2>
    <a-alert type="info" show-icon class="space" message="销售测算与财务月结单共用三类结算模板。测算不会产生应收；财务使用实际数据核对后，才保存正式账单。" />
    <a-row :gutter="16">
      <a-col :md="12" :xs="24"
        ><a-form-model-item label="选择合同规则（可选）"
          ><a-select v-model="contractId" show-search option-filter-prop="children" allow-clear placeholder="可先自由测算，也可带入合同约定" class="full" @change="applyContract"
            ><a-select-option v-for="c in contracts" :key="c.id" :value="c.id">{{ c.customerName }} · {{ c.name }} · {{ c.signed ? '生效' : '草稿' }}V{{ c.basisVersion }}</a-select-option></a-select
          ></a-form-model-item
        ></a-col
      >
      <a-col :md="12" :xs="24"
        ><a-form-model-item label="结算模板"
          ><a-select v-model="template" class="full" @change="resetLines"
            ><a-select-option v-for="(option, code) in schemas" :key="code" :value="code">{{ option.name }}</a-select-option></a-select
          ></a-form-model-item
        ></a-col
      >
      <a-col v-if="template === 'payroll_service_fee_percentage'" :md="8" :xs="24"
        ><a-form-model-item label="预计服务费比例（%）"><a-input-number v-model="config.serviceFeePercent" :min="0" :max="100" :precision="2" class="full" /></a-form-model-item
      ></a-col>
      <a-col :md="8" :xs="24"
        ><a-form-model-item label="其他加收金额（元）"><a-input-number v-model="details.additionalAmount" :min="0" :precision="2" class="full" /></a-form-model-item
      ></a-col>
      <a-col :md="8" :xs="24"
        ><a-form-model-item label="补充直接成本（元）"><a-input-number v-model="details.additionalCost" :min="0" :precision="2" class="full" /></a-form-model-item
      ></a-col>
      <a-col :md="8" :xs="24"
        ><a-form-model-item label="本期预计税费（元）"><a-input-number v-model="details.taxAmount" :min="0" :precision="2" class="full" /></a-form-model-item
      ></a-col>
    </a-row>
    <p v-if="config.billingBasis" class="muted">合同计费口径：{{ config.billingBasis }}</p>
    <p class="muted">{{ schema.hint }} 税费由财务按实际口径核定；成本和税费未填完整时，毛利只能用于预估。</p>
    <a-space class="space"
      ><a-button icon="plus" @click="addLine">添加测算明细</a-button><a-button icon="download" @click="downloadTemplate">下载明细模板</a-button
      ><a-upload :before-upload="importLines" :show-upload-list="false" accept=".xlsx,.xls"><a-button icon="upload">导入明细</a-button></a-upload></a-space
    >
    <a-table :data-source="details.lines" :columns="columns" row-key="key" size="small" :pagination="false" :scroll="{ x: 1400 }">
      <template v-for="field in schema.fields" :slot="field[0]" slot-scope="_, row">
        <a-select v-if="field[0] === 'unit'" :key="field[0]" v-model="row.unit" class="full"
          ><a-select-option value="hour">小时</a-select-option><a-select-option value="day">人天</a-select-option><a-select-option value="person_month">人月</a-select-option
          ><a-select-option value="piece">次／件</a-select-option></a-select
        >
        <a-input v-else-if="textFields.includes(field[0])" :key="field[0]" v-model="row[field[0]]" />
        <a-input-number v-else :key="field[0]" v-model="row[field[0]]" :min="0" :precision="2" class="full" />
      </template>
      <template slot="action" slot-scope="_, row"><a @click="removeLine(row.key)">移除</a></template>
    </a-table>
    <a-row :gutter="16" class="totals"
      ><a-col v-for="item in totals" :key="item.key" :xs="12" :md="6"
        ><span>{{ item.label }}</span
        ><strong>¥ {{ money(result[item.key]) }}</strong></a-col
      ></a-row
    >
    <a-alert v-if="result.grossMargin < 0" type="warning" show-icon message="预计毛利为负，请核对报价、代付金额、成本及税费。" />
    <p class="muted">合同规则发生修改时，本页只用于比较方案；正式项目结算继续使用合同签署生效版本，不能用本页临时费率覆盖。正式月结入口：财务与回款管理 → 客户账单。</p>
  </section>
</template>
<script>
import { listContractSettlementOptions } from '/src/api/eos/crm/contracts.js'
import { downloadFixedTemplate } from '/src/api/system/templates.js'
import { settlementTemplateSchemas, calculateSettlement, newSettlementLine, readSettlementRows } from '../../finance/settlementTemplates.js'
import * as XLSX from 'xlsx'

export default {
  name: 'SettlementEstimate',
  data: () => ({
    contracts: [],
    contractId: undefined,
    template: 'payroll_service_fee_percentage',
    config: { serviceFeePercent: 0 },
    details: { lines: [newSettlementLine()], additionalAmount: 0, additionalCost: 0, taxAmount: 0 },
    schemas: settlementTemplateSchemas,
    textFields: ['name', 'idNo', 'bankAccount', 'bankName', 'phone'],
    totals: [
      { key: 'serviceFeeAmount', label: '预计服务费／差价' },
      { key: 'amount', label: '预计开票金额' },
      { key: 'directCostAmount', label: '预计直接成本' },
      { key: 'grossMargin', label: '预计项目毛利' }
    ]
  }),
  computed: {
    schema() {
      return this.schemas[this.template]
    },
    columns() {
      return [...this.schema.fields.map(([key, title]) => ({ title, key, width: 170, scopedSlots: { customRender: key } })), { title: '操作', key: 'action', width: 80, fixed: 'right', scopedSlots: { customRender: 'action' } }]
    },
    result() {
      return calculateSettlement(this.template, this.details, this.config)
    }
  },
  async mounted() {
    try {
      this.contracts = (await listContractSettlementOptions()).data || []
    } catch (error) {
      this.$message.warning('合同规则未能加载，仍可进行自由测算：' + (error.message || ''))
    }
  },
  methods: {
    money(value) {
      return Number(value || 0).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
    },
    applyContract() {
      const contract = this.contracts.find(c => c.id === this.contractId)
      if (!contract) return
      this.template =
        contract.settlementTemplate ||
        (contract.billingMode === 'fixed' || ['pure_recruitment_agency', 'recruitment_outsourcing'].includes(contract.serviceType)
          ? 'person_acceptance_amount'
          : ['labor_outsourcing', 'position_outsourcing', 'business_outsourcing', 'flexible_employment'].includes(contract.serviceType)
          ? 'unit_price_quantity'
          : 'payroll_service_fee_percentage')
      this.config = { serviceFeePercent: 0, ...(contract.serviceConfig || {}) }
      this.resetLines()
    },
    resetLines() {
      this.details = { lines: [newSettlementLine()], additionalAmount: 0, additionalCost: 0, taxAmount: 0 }
    },
    addLine() {
      this.details.lines.push(newSettlementLine())
    },
    removeLine(key) {
      this.details.lines = this.details.lines.filter(r => r.key !== key)
      if (!this.details.lines.length) this.addLine()
    },
    async downloadTemplate() {
      await downloadFixedTemplate('finance/' + this.template, this.schema.name + '明细模板')
    },
    async importLines(file) {
      try {
        const book = XLSX.read(await file.arrayBuffer(), { type: 'array' })
        const lines = readSettlementRows(XLSX.utils.sheet_to_json(book.Sheets[book.SheetNames[0]], { defval: '' }), this.template)
        if (!lines.length || lines.length > 2000) throw new Error('请导入1至2000行有效明细')
        this.details.lines = lines
        this.$message.success('测算明细已导入')
      } catch (error) {
        this.$message.error(error.message || '导入失败')
      }
      return false
    }
  }
}
</script>
<style scoped>
.space {
  margin-bottom: 16px;
}
.full {
  width: 100%;
}
.muted {
  color: #7b8190;
  line-height: 1.8;
  margin: 12px 0;
}
.totals {
  margin: 20px 0;
}
.totals span,
.totals strong {
  display: block;
}
.totals strong {
  color: #0eb3a2;
  font-size: 20px;
  margin-top: 6px;
}
</style>
