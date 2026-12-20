<template>
  <div>
    <a-descriptions bordered size="small" :column="2"
      ><a-descriptions-item label="客户">{{ project.customerName }}</a-descriptions-item
      ><a-descriptions-item label="关联合同">{{ project.contractName }}</a-descriptions-item
      ><a-descriptions-item label="项目期限">{{ data.startDate }} ～ {{ data.endDate }}</a-descriptions-item
      ><a-descriptions-item label="项目服务类型">{{ data.serviceTypeLabel || (project.serviceType === data.serviceType ? project.serviceTypeLabel : data.serviceType) }}</a-descriptions-item
      ><a-descriptions-item label="服务地点">{{ data.location || '—' }}</a-descriptions-item
      ><a-descriptions-item label="客户行业">{{ data.industry || '—' }}</a-descriptions-item
      ><a-descriptions-item label="收款日">{{ schedule('collection') }}</a-descriptions-item
      ><a-descriptions-item label="发薪日">{{ schedule('payroll') }}</a-descriptions-item
      ><a-descriptions-item label="服务内容" :span="2"
        ><a-tag v-for="f in services" :key="f">{{ f }}</a-tag
        ><span v-if="!services.length">未勾选</span></a-descriptions-item
      ><a-descriptions-item label="责任约定">{{ { full: '全责任', partial: '半责任', none: '无责任' }[data.serviceConfig?.responsibility] || '无责任' }}</a-descriptions-item
      ><a-descriptions-item label="合同依据版本">V{{ data.contractVersion }}</a-descriptions-item
      ><a-descriptions-item v-for="[field, label] in fields" :key="field" :label="label" :span="2"
        ><span class="pre">{{ data[field] || '—' }}</span></a-descriptions-item
      ></a-descriptions
    ><a-table v-if="data.positions?.length" :data-source="data.positions" :pagination="false" :row-key="(_, i) => i" size="small" class="positions"
      ><a-table-column title="服务岗位" data-index="name" /><a-table-column title="初始人数" data-index="count" /><a-table-column title="服务地点" data-index="location" /><a-table-column title="备注" data-index="remark"
    /></a-table>
  </div>
</template>
<script>
export default {
  name: 'ProjectHandoverView',
  props: { data: { type: Object, default: () => ({}) }, project: { type: Object, default: () => ({}) } },
  data: () => ({
    fields: [
      ['socialInsurance', '社保购买说明'],
      ['housingFund', '公积金购买说明'],
      ['commercialInsurance', '商保购买说明'],
      ['settlementNote', '回款周期／结算约定'],
      ['invoiceNote', '开票约定补充'],
      ['requirements', '需求摘要'],
      ['agreements', '关键约定'],
      ['risks', '风险提示'],
      ['remark', '备注'],
      ['changeSummary', '本次变更说明']
    ]
  }),
  computed: {
    services() {
      return [
        ['payrollService', '代发工资'],
        ['socialInsuranceService', '代缴社保'],
        ['housingFundService', '代缴公积金'],
        ['commercialInsuranceService', '商业保险']
      ]
        .filter(([f]) => this.data.serviceConfig?.[f] === true)
        .map(([, label]) => label)
    }
  },
  methods: {
    schedule(key) {
      return this.data[key + 'Day'] ? `${this.data[key + 'MonthOffset'] ? '次月' : '当月'}每月 ${this.data[key + 'Day']} 日` : '未约定'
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
</style>
