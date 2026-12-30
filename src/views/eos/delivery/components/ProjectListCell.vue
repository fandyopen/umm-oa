<template>
  <div class="project-cell" :class="'project-cell-' + field">
    <template v-if="field === 'project'">
      <a @click="$emit('open', row)">{{ row.name }}</a>
      <small>{{ row.code }}</small>
      <div>{{ row.customerName }}</div>
      <small>合同：{{ row.contractName || '—' }}</small>
      <a-tag v-if="row.contractStatus || row.contractDeleted" :color="contract.color">合同状态：{{ contract.label }}</a-tag>
    </template>
    <template v-else-if="field === 'roles'">
      <a-tag v-for="role in roles" :key="role" color="cyan">{{ role }}</a-tag>
    </template>
    <template v-else-if="field === 'state'">
      <a-tag :color="state.color">{{ state.label }}</a-tag>
      <a-tag v-if="row.recruitmentStage" :color="stage.color">{{ stage.label }}</a-tag>
      <a-tag v-if="row.executionProgress?.label && row.workflowStatus !== 'running'" :color="row.executionProgress.status === 'done' ? 'green' : 'orange'">{{ row.executionProgress.label }}</a-tag>
      <div class="step-name">当前节点：{{ step.node }}</div>
      <pending-workflow :record="row" />
      <div v-if="step.person">{{ step.person }}</div>
      <div v-if="step.action" class="step-action">下一步：{{ step.action }}</div>
      <small v-if="row.monthlyProgress && !finished(row) && row.status !== 'draft'" class="step-month">月度履约 · {{ row.monthlyProgress.month }} {{ row.monthlyProgress.label }}</small>
    </template>
    <template v-else-if="field === 'owners'">
      <div>销售负责人：{{ row.salesName || '—' }}</div>
      <div>项目负责人：{{ row.managerName || '待指定' }}</div>
      <div v-if="row.handlerUserId || row.handlerName">办事负责人：{{ row.handlerName || '—' }}</div>
      <div v-if="recruiting">交付负责人：{{ row.ownerName || '待分配' }}</div>
    </template>
    <template v-else-if="field === 'progress'">
      <template v-if="recruiting">
        <div>{{ row.jobCount || 0 }} 个职位 · 需求 {{ row.headcount || 0 }} 人</div>
        <small>候选人 {{ row.candidateCount || 0 }} 人</small>
        <small>已入职 {{ row.hired || 0 }} / 保证期通过 {{ row.guaranteed || 0 }}</small>
        <small v-if="row.projectEmployeeCount">{{ row.projectEmployeeCount }} 名项目外包人员</small>
      </template>
      <template v-else>
        <div>{{ row.projectEmployeeCount || 0 }} 名项目外包人员</div>
        <small>交接：{{ handover }}<span v-if="row.confirmedHandoverVersion"> · 执行 V{{ row.confirmedHandoverVersion }}</span></small>
      </template>
    </template>
    <template v-else-if="field === 'recruitmentService'">
      <div>{{ row.serviceTypeLabel || row.serviceType || '—' }}</div>
      <a-tag :color="recruiting ? 'blue' : undefined">招聘：{{ recruiting ? '是' : '否' }}</a-tag>
    </template>
    <template v-else-if="field === 'projectPeriod'">
      <div>开始：{{ row.projectStartDate || '—' }}</div>
      <div>结束：{{ row.projectEndDate || '—' }}</div>
      <div :class="{ danger: row.overdue }">交付期限：{{ row.targetDate || '—' }}</div>
      <small v-if="row.overdue" class="danger">超过交付期限</small>
    </template>
    <template v-else-if="field === 'settlement'">
      <strong>{{ money(row.settlementAmount) }}</strong>
      <small>服务费 {{ money(row.serviceFeeAmount) }}</small>
    </template>
    <template v-else-if="field === 'cash'">
      <div>净回款 {{ money(row.netReceivedAmount) }}</div>
      <small :class="{ danger: Number(row.overdueAmount) > 0 }">待收 {{ money(row.outstandingAmount) }}</small>
    </template>
    <template v-else-if="field === 'profit'">
      <strong :class="{ danger: Number(row.grossMargin) < 0 }">{{ money(row.grossMargin) }}</strong>
      <small>成本 {{ money(row.costAmount) }}</small>
      <small>毛利率 {{ row.grossMarginRate == null ? '—' : Number(row.grossMarginRate).toFixed(2) + '%' }}</small>
      <a-tag v-if="row.costPending" color="orange">{{ row.costStatus }}</a-tag>
    </template>
    <template v-else-if="field === 'projectNetProfit'">
      <a-tooltip :title="row.netProfitFormula || row.netProfitStatus || '待核定账单与提成公式'">
        <strong :class="{ danger: Number(row.projectNetProfit) < 0 }">{{ row.projectNetProfit == null ? '待核定' : money(row.projectNetProfit) }}</strong>
      </a-tooltip>
      <small>{{ row.netProfitStatus }}</small>
      <small v-if="row.netProfitCommissionAmount != null">扣应发提成 {{ money(row.netProfitCommissionAmount) }}</small>
    </template>
    <template v-else-if="field === 'commission'">
      <div>预估（未回款） <commission-balance :row="row" field="estimatedCommission" /></div>
      <small>已回款 <commission-balance :row="row" field="receivedCommission" /></small>
    </template>
    <template v-else-if="field === 'createTime'">{{ formatTime(row.createTime) }}</template>
  </div>
</template>
<script>
import { displayContractStatus } from '../../crm/contract/shared.js'
import { projectLifecycleStatus, statusInfo, recruitmentStageInfo, handoverStatusLabels, finished, formatTime } from '../shared.js'
import { isNonRecruitment, projectStep } from '../projectList.js'

export default {
  name: 'ProjectListCell',
  props: { row: { type: Object, required: true }, field: { type: String, required: true } },
  computed: {
    contract() { return displayContractStatus({ status: this.row.contractStatus, deleted: Number(this.row.contractDeleted) > 0 }) },
    roles() { return this.row.roles || (this.row.myRoles || []).map(role => role.label) },
    state() { return statusInfo(projectLifecycleStatus(this.row)) },
    stage() { return recruitmentStageInfo(this.row.recruitmentStage) },
    step() { return projectStep(this.row) },
    recruiting() { return !isNonRecruitment(this.row) },
    handover() { return handoverStatusLabels[this.row.handoverStatus] || '待填写' }
  },
  methods: {
    formatTime, finished,
    money(value) { return value == null ? '—' : Number(value).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 }) }
  }
}
</script>
<style scoped>
.project-cell { line-height: 1.6; overflow-wrap: anywhere; font-variant-numeric: tabular-nums; }
.project-cell small { display: block; font-size: 12px; color: var(--umm-text-secondary, #86909c); }
.project-cell .ant-tag { margin: 2px 4px 2px 0; white-space: normal; }
.project-cell-project { min-width: 148px; }
.project-cell-state { min-width: 185px; max-width: 260px; font-size: 12px; }
.project-cell-owners { min-width: 148px; }
.project-cell-progress { min-width: 132px; }
.project-cell-recruitmentService { min-width: 105px; }
.project-cell-projectPeriod { white-space: nowrap; font-size: 12px; }
.step-name { margin-top: 4px; font-weight: 600; color: var(--umm-text-primary, #243b53); }
.step-action { color: var(--umm-primary-color, #08796f); margin-top: 3px; }
.step-month { padding-top: 5px; margin-top: 6px; border-top: 1px solid var(--umm-border-color, #e5e6eb); }
.project-cell .danger { color: #e05252; }
</style>
