<template>
  <div class="service-form-details">
    <a-descriptions title="客户账单资料" bordered size="small" :column="{ xs: 1, sm: 2 }">
      <a-descriptions-item v-for="field in view.overview" :key="field.key" :label="field.label">{{ field.value }}</a-descriptions-item>
    </a-descriptions>
    <h4>本期费用明细</h4>
    <a-table :columns="feeColumns" :data-source="view.feeRows" :scroll="{ x: feeWidth }" :pagination="{ pageSize: 10 }" row-key="key" size="small" bordered />
    <a-alert v-if="view.calculationError" type="warning" show-icon class="notice" :message="view.calculationError" />
    <template v-if="view.payrollRows.length">
      <h4>本期人员及工资</h4>
      <a-table :columns="payrollColumns" :data-source="view.payrollRows" :scroll="{ x: payrollColumns.length * 150 }" :pagination="{ pageSize: 10 }" row-key="key" size="small" bordered />
    </template>
    <a-descriptions v-if="view.notes.length" title="服务说明" bordered size="small" :column="1" class="notice">
      <a-descriptions-item v-for="field in view.notes" :key="field.key" :label="field.label"><span class="note-text">{{ field.value }}</span></a-descriptions-item>
    </a-descriptions>
    <a-descriptions title="金额汇总" bordered size="small" :column="{ xs: 1, sm: 2 }" class="notice amount-summary">
      <a-descriptions-item v-for="field in view.summary" :key="field.key" :label="field.label"><strong v-if="field.key==='amount'">{{ field.value }}</strong><span v-else>{{ field.value }}</span></a-descriptions-item>
    </a-descriptions>
    <p class="summary-note">{{ view.summaryNote }}</p>
  </div>
</template>
<script>
import { serviceFormView } from '../serviceFormPresentation.js'
export default {
  name: 'ProjectServiceFormDetails',
  props: { value: { type: Object, required: true } },
  computed: {
    view() { return serviceFormView(this.value) },
    feeColumns() { return this.view.feeFields.map(field => ({ key: field.key, dataIndex: field.key, title: field.label, width: field.key === 'name' ? 180 : 130 })) },
    feeWidth() { return this.feeColumns.reduce((sum, field) => sum + field.width, 0) },
    payrollColumns() { return this.view.payrollFields.map(field => ({ key: field.key, dataIndex: field.key, title: field.label, width:150 })) }
  }
}
</script>
<style scoped>
.service-form-details{min-width:0}.service-form-details h4{margin:20px 0 12px}.notice{margin:20px 0}.summary-note{color:#8590a2;font-size:12px;margin-top:8px}.note-text{white-space:pre-wrap;overflow-wrap:anywhere}.service-form-details ::v-deep .ant-table-tbody>tr>td{overflow-wrap:anywhere}
</style>
