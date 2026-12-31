<template>
  <div class="handover-sheet">
    <div class="sheet-title">
      <h2>项目信息同步交接表</h2>
      <p>{{ data.partyAName || data.customerName || project.customerName }} · {{ data.contractName || project.contractName }}</p>
    </div>
    <a-descriptions bordered size="small" :column="2">
      <a-descriptions-item v-if="data.salesContact" label="客户对接人">{{ data.salesContact }}</a-descriptions-item>
      <a-descriptions-item v-if="data.customerFiles && data.customerFiles.length" label="客户相关资料">
        <a v-for="file in data.customerFiles" :key="file.url" :href="file.url" target="_blank" rel="noopener noreferrer" class="tw-mr-4">{{ file.name }}</a>
      </a-descriptions-item>
      <a-descriptions-item label="甲方公司">{{ data.partyAName || data.customerName || project.customerName || '—' }}</a-descriptions-item>
      <a-descriptions-item label="乙方主体">{{ data.partyBName || '—' }}</a-descriptions-item>
      <a-descriptions-item label="合作类型"
        ><span class="pre"
          >{{ data.serviceTypeLabel || (project.serviceType === data.serviceType ? project.serviceTypeLabel : data.serviceType) || '—' }}<template v-if="data.businessNature"> {{ data.businessNature }}</template></span
        ></a-descriptions-item
      >
      <a-descriptions-item label="合同期限">{{ data.startDate || '—' }} ～ {{ data.endDate || '—' }}</a-descriptions-item>
      <a-descriptions-item label="岗位名称">{{
        (data.positions || [])
          .map(p => p.name)
          .filter(Boolean)
          .join('、') || '—'
      }}</a-descriptions-item>
      <a-descriptions-item label="社保情况"
        ><span class="pre">{{ data.socialInsurance || '—' }}</span></a-descriptions-item
      >
      <a-descriptions-item label="商保类型">{{ data.commercialInsuranceType || '—' }}</a-descriptions-item>
      <a-descriptions-item label="商保费用">{{ data.commercialInsuranceCost || '—' }}</a-descriptions-item>
      <a-descriptions-item label="项目初始人数"
        ><span v-if="data.positions?.length">{{ initialCount }} 人</span><span v-else>—</span>
        <p v-if="data.initialHeadcountNote" class="pre">{{ data.initialHeadcountNote }}</p></a-descriptions-item
      >
      <a-descriptions-item label="甲方行业">{{ data.industry || '—' }}</a-descriptions-item>
      <a-descriptions-item label="项目收款日期">{{ schedule('collection') }}</a-descriptions-item>
      <a-descriptions-item label="发薪日期">{{ schedule('payroll') }}</a-descriptions-item>
      <a-descriptions-item label="项目人员所在地"
        ><span class="pre">{{ data.location || '—' }}</span></a-descriptions-item
      >
      <a-descriptions-item label="交接人／业务负责人">{{ data.handoverPersonName || '—' }}</a-descriptions-item>
      <slot name="responsibilities">
        <a-descriptions-item label="项目负责人（项目部）">{{ (project.name ? project.managerName : data.projectOperatorName || project.operatorName) || '尚未指定' }}</a-descriptions-item>
        <a-descriptions-item label="执行人">{{ (project.name ? project.handlerName || project.executorName : data.handlerName || project.handlerName || project.executorName) || '待流程指定' }}</a-descriptions-item>
      </slot>
      <a-descriptions-item label="回款周期／结算规则" :span="2"
        ><span class="pre">{{ data.settlementNote || '—' }}</span></a-descriptions-item
      >
      <a-descriptions-item label="开票信息／开票类型" :span="2">
        <p>发票类型：{{ invoiceTypeLabel }}　计税方式：{{ taxMethodLabel }}</p>
        <p v-if="data.invoiceCategory" class="pre">发票类目（客户特殊要求）：{{ data.invoiceCategory }}</p>
        <p v-for="f in invoiceFields.filter(f => data[f[0]])" :key="f[0]" class="pre">{{ f[1] }}：{{ data[f[0]] }}</p>
        <p v-if="data.invoiceNote" class="pre">{{ data.invoiceNote }}</p>
      </a-descriptions-item>
      <a-descriptions-item v-for="f in textFields.filter(f => ['requirements', 'agreements', 'risks'].includes(f[0]))" :key="f[0]" :label="f[1]" :span="2"
        ><span class="pre">{{ data[f[0]] || '—' }}</span></a-descriptions-item
      >
      <a-descriptions-item v-for="f in extraFields.filter(f => data[f[0]])" :key="f[0]" :label="f[1]" :span="2"
        ><span class="pre">{{ data[f[0]] }}</span></a-descriptions-item
      >
    </a-descriptions>
    <a-table v-if="data.positions?.length" :data-source="data.positions" :pagination="false" :row-key="(_, i) => i" size="small" class="positions">
      <a-table-column title="岗位名称" data-index="name" /><a-table-column title="初始人数" data-index="count" /><a-table-column title="人员所在地" data-index="location" /><a-table-column title="岗位说明" data-index="remark" />
    </a-table>
    <p class="version-note">合同依据版本：{{ data.contractVersion ? 'V' + data.contractVersion : '—' }}。交接内容按本版本保存，确认后通过项目变更调整。</p>
  </div>
</template>
<script>
import { handoverTextFields, handoverInvoiceFields, handoverSchedule } from '../handoverFields.js'
export default {
  name: 'ProjectHandoverView',
  props: { data: { type: Object, default: () => ({}) }, project: { type: Object, default: () => ({}) } },
  data: () => ({
    textFields: handoverTextFields,
    invoiceFields: handoverInvoiceFields,
    extraFields: [
      ['housingFund', '公积金补充说明'],
      ['commercialInsurance', '商保补充说明'],
      ['remark', '其他备注'],
      ['changeSummary', '本次变更说明']
    ]
  }),
  computed: {
    initialCount() {
      return (this.data.positions || []).reduce((sum, p) => sum + Number(p.count || 0), 0)
    },
    invoiceTypeLabel() {
      return { special: '增值税专用发票', ordinary: '增值税普通发票' }[this.data.invoiceType || this.data.serviceConfig?.invoiceType] || '未约定'
    },
    taxMethodLabel() {
      return { general: '一般计税', difference: '差额计税', exempt: '免税／其他' }[this.data.taxMethod || this.data.serviceConfig?.taxMethod] || '未约定'
    }
  },
  methods: {
    schedule(key) {
      return handoverSchedule(this.data, key)
    }
  }
}
</script>
<style scoped>
.pre {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.positions {
  margin: 20px 0;
}
.sheet-title {
  text-align: center;
  padding: 16px;
}
.sheet-title h2 {
  margin-bottom: 6px;
}
.sheet-title p,
.version-note {
  color: #7b8190;
}
.version-note {
  margin-top: 16px;
}
.handover-sheet ::v-deep .ant-descriptions-item-label {
  min-width: 130px;
}
</style>
