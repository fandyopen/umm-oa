<template>
  <div><pending-workflow :record="todoItem" />
    <handover-workflow-fields v-if="row.standaloneHandover" :row="row" :task="todoItem" @approval-fields-change="$emit('approval-fields-change', $event)" @close="$emit('close')" />
    <template v-if="row.memberImport">
      <a-alert type="info" show-icon :message="'批量邀请 ' + (row.rows || []).length + ' 名成员。以下为申请时校验通过的名单与部门，审批通过后整批创建。'" class="tw-mb-4" />
      <a-table :data-source="row.rows || []" row-key="rowNumber" :pagination="{ pageSize: 8 }" size="small">
        <a-table-column title="文件行号" data-index="rowNumber" />
        <a-table-column title="姓名" data-index="nickName" />
        <a-table-column title="手机号码" data-index="phonenumber" />
        <a-table-column title="邮箱" data-index="email" />
        <a-table-column title="部门ID" data-index="deptId" />
        <a-table-column title="部门" data-index="deptName" />
        <a-table-column title="性别"
          ><template slot-scope="_, member">{{ { 0: '男', 1: '女', 2: '未知' }[member.sex] || member.sex }}</template></a-table-column
        >
        <a-table-column title="备注" data-index="remark" />
      </a-table>
    </template>
    <project-service-form-details v-if="serviceForm" :value="serviceForm" />
    <a-descriptions v-else-if="displayFields.length && !row.standaloneHandover" :title="projectSheet ? '项目申请内容' : '审批申请内容'" bordered :column="1" class="tw-mb-4">
      <a-descriptions-item v-for="(field, index) in displayFields" :key="index" :label="field.label">
        <span style="white-space: pre-wrap; overflow-wrap: anywhere">{{ formatApprovalValue(field.value) }}</span>
      </a-descriptions-item>
    </a-descriptions>
    <project-task-handover v-if="projectSheet" :sheet="projectSheet" :task="todoItem" />
    <a-alert v-if="row.actionCode === 'waiver'" type="info" show-icon class="tw-mb-3" message="此申请获批后才会结案保证期并释放交付提成；退回不会改变候选人状态。" />
    <project-service-followup-form
      v-if="isProjectServiceFollowup"
      :value="row"
      :show-notes="!serviceForm && !row.projectHandover"
      :assignee-path="row.projectHandover?'/space/handover-assignees':'/followup-assignees'"
      :mode="canEditHandler ? 'approval' : 'readonly'"
      :can-edit-handler="canEditHandler"
      :instance-id="todoItem.instanceId"
      :task-id="todoItem.taskId"
      @approval-fields-change="$emit('approval-fields-change', $event)"
    />
    <a-space v-if="row.actionCode === 'waiver' && row.attachmentId" class="tw-mb-4">
      <a-button v-if="row.attachmentContentType === 'application/pdf' || (row.attachmentContentType || '').startsWith('image/')" icon="eye" @click="openWaiverProof">预览客户确认凭据</a-button>
      <a-button icon="download" @click="downloadWaiverProof">下载客户确认凭据</a-button>
    </a-space>
    <template v-if="row.commissionBatch">
      <a-alert type="info" show-icon :message="'提成核算 #' + row.batchId + ' · ' + row.period + '：以下为提交时冻结的差额，审批通过后仍需纳入工资并实际发放。'" />
      <a-table :data-source="row.lines || []" row-key="id" :pagination="false" size="small">
        <a-table-column title="人员" data-index="employeeName" />
        <a-table-column title="贡献"
          ><template slot-scope="_, r">{{ {development:'客户拓展',delivery:'招聘交付',pm:'PM提成',commercial:'商务提成',backoffice:'中后台提成',supervisor:'主管团提',quarter_bonus:'季度奖励',tax_bonus:'税源地奖励',manual:'财务调整'}[r.side] || r.side }}</template></a-table-column
        >
        <a-table-column title="客户" data-index="snapshot.customerName" /><a-table-column title="职位" data-index="snapshot.jobTitle" /><a-table-column title="候选人" data-index="snapshot.talentName" />
        <a-table-column title="净回款" data-index="snapshot.netAllocated" /><a-table-column title="规则" data-index="snapshot.rule.name" /><a-table-column title="累计可核算" data-index="snapshot.eligible" /><a-table-column
          title="以前核算"
          data-index="snapshot.reserved"
        /><a-table-column title="本次差额" data-index="amount" /><a-table-column title="财务修正原因" data-index="snapshot.reason" />
      </a-table>
    </template>
    <hr-approval-detail v-if="row.payrollId || row.salaryId || row.eventId" :row="row" />
    <div v-if="row.applicationForm && row.files && row.files.length" class="tw-mb-4">
      <strong>申请附件</strong>
      <div v-for="file in row.files" :key="file.fileName">
        <a v-if="isApplicationFile(file.fileName)" :href="file.fileName" target="_blank" rel="noopener noreferrer"><a-icon type="paper-clip" /> {{ file.name }}</a>
      </div>
    </div>
    <s-descriptions v-if="!serviceForm && formItems.length && !row.deliveryProject" :title="row.financeRecord ? '财务审批申请' : row.entityType ? '招聘业务审批申请' : projectSheet ? '项目申请内容' : contractApplication ? '合同审批申请' : '业务变更申请'" :formItems="formItems" :formData="normalizedRow" />
    <template v-if="row.financeRecord || row.monthlyStatementReview">
      <a-alert type="info" show-icon :message="row.monthlyStatementReview ? '请核对本次提交的账单明细与附件。全部审批通过后账单生效，才可开票、回款；退回后由财务修改。' : '此处展示提交时冻结的财务单据。审批通过后，开票和退款仍需登记实际办理结果；回款、核销、冲销和成本按单据确认入账。'" class="tw-my-4 tw-mx-0" />
      <div v-for="(file, index) in financeFiles" :key="index">
        <a :href="file.fileName" target="_blank" rel="noopener noreferrer">{{ file.name || '查看财务凭证' }}</a>
      </div>
      <a-button v-if="row.contractId" type="link" icon="file-text" @click="openContract">查看关联合同</a-button>
    </template>
    <template v-if="row.entityType && row.snapshot">
      <a-alert type="info" show-icon message="此处展示提交时冻结的招聘资料和变更内容。全部审批节点通过后执行，退回不改变正式数据。" class="tw-my-4 tw-mx-0" />
      <a-table :columns="recruitColumns" :data-source="recruitSnapshot" row-key="key" :pagination="false" size="small" />
    </template>
    <template v-if="contractApplication">
      <a-alert type="info" show-icon message="审批内容为本次提交时冻结的合同版本；完成当前节点后，按已发布流程流转。" class="tw-my-4 tw-mx-0" />
      <a-table v-if="hasFeeTerms" :columns="feeColumns" :data-source="row.feeTerms" row-key="key" :pagination="false" size="small" />
      <a-button type="link" icon="file-text" @click="openContract">查看关联合同与流程记录</a-button>
    </template>
  </div>
</template>

<script>
import SDescriptions from '/src/components/Descriptions/index.jsx'
import { followupDisplayFields, formatApprovalValue } from '/src/utils/workflowApproval.js'
import HrApprovalDetail from '/src/components/HrApprovalDetail/index.vue'
import ContractDetail from '/src/views/eos/crm/contract/modules/ContractDetail.vue'
import { normalizeContractId } from '/src/api/eos/crm/contracts.js'
import { getRecruitmentFile } from '/src/api/eos/recruitment/index.js'
import ProjectServiceFollowupForm from '/src/views/eos/delivery/components/ProjectServiceFollowupForm.vue'
import ProjectServiceFormDetails from '/src/views/eos/delivery/components/ProjectServiceFormDetails.vue'
import HandoverWorkflowFields from '/src/views/eos/delivery/components/HandoverWorkflowFields.vue'
import { serviceFormSnapshot } from '/src/views/eos/delivery/serviceFormPresentation.js'

const labels = {
  ...Object.fromEntries(followupDisplayFields.map(field => [field.field, field.label])),
  customerId: '客户编号',
  title: '申请事项',
  actionName: '审批动作',
  entityId: '招聘业务编号',
  entityName: '职位 / 候选人',
  reason: '申请原因',
  targetId: '目标档案编号',
  targetName: '保留的候选人档案',
  ownerUserName: '转交后的负责人',
  contractId: '合同编号',
  code: '合同业务编号',
  name: '合同名称',
  customerName: '客户名称',
  versionNo: '提交版本',
  signedDate: '实际签署日期',
  serviceType: '服务类型',
  amount: '合同金额（元）',
  startDate: '开始日期',
  endDate: '结束日期',
  nickName: '成员姓名',
  phonenumber: '手机号',
  email: '邮箱',
  deptId: '目标部门',
  userIds: '成员ID',
  remark: '备注'
}
const financeLabels = {
  title: '申请事项',
  recordId: '财务单据编号',
  recordType: '单据类型',
  customerName: '客户名称',
  contractName: '关联合同',
  receivableTitle: '应收项目',
  termKey: '收费节点',
  amount: '本次金额（元）',
  businessDate: '业务日期',
  invoiceTitle: '发票抬头',
  taxNo: '税号',
  channel: '收付款渠道',
  referenceNo: '业务流水号',
  originalReceiptId: '原合同到账编号',
  originalRecordId: '原财务到账编号',
  category: '成本类别',
  payee: '收款对象',
  reason: '办理原因',
  remark: '备注'
}
const financeTypes = { invoice: '开票申请', receipt: '回款确认', refund: '退款申请', writeoff: '应收核销', reversal: '到账冲销', cost: '直接成本' }

export default {
  name: 'WorkflowActionTodoDetail',
  components: { SDescriptions, HrApprovalDetail, ProjectServiceFollowupForm, ProjectServiceFormDetails, HandoverWorkflowFields, ProjectTaskHandover: () => import('./ProjectTaskHandover.vue') },
  data() {
    return {
      feeColumns: [
        { title: '收费名称', dataIndex: 'title' },
        { title: '触发条件', dataIndex: 'trigger' },
        { title: '收费金额（元）', dataIndex: 'amount' },
        { title: '收费到期', dataIndex: 'dueDate' },
        { title: '保证期（天）', dataIndex: 'guaranteeDays' }
      ]
    }
  },
  props: {
    todoItem: {
      type: Object,
      default: () => ({})
    },
    row: {
      type: Object,
      default: () => ({})
    }
  },
  methods: {
    isApplicationFile(path) { return /^\/profile\/\d{4}\/\d{2}\/\d{2}\/[a-f\d]{32}\.(pdf|png|jpe?g|docx?|xlsx?)$/i.test(path) },
    formatApprovalValue,
    async openWaiverProof() {
      const blob = await getRecruitmentFile('/attachments/' + Number(this.row.attachmentId) + '/file?preview=true')
      const url = URL.createObjectURL(blob)
      window.open(url, '_blank', 'noopener')
      setTimeout(() => URL.revokeObjectURL(url), 60000)
    },
    async downloadWaiverProof() {
      const blob = await getRecruitmentFile('/attachments/' + Number(this.row.attachmentId) + '/file')
      const url = URL.createObjectURL(blob)
      const link = document.createElement('a')
      link.href = url
      link.download = this.row.attachmentName || '客户确认凭据'
      link.click()
      setTimeout(() => URL.revokeObjectURL(url), 1000)
    },
    openContract() {
      const contractId = normalizeContractId(this.row.contractId)
      if (!contractId) return this.$message.warning('合同编号无效，请刷新待办后重试')
      this.$createAntdDrawer({
        drawerProps: { title: '合同详情', width: '86%' },
        content: { template: ContractDetail, props: { contractId, initialTab: this.row.financeRecord ? 'fees' : 'approvals' }, on: { changed: () => this.$emit('changed') } }
      })
    }
  },
  computed: {
    projectSheet() {
      if (this.row.standaloneHandover) return null
      return this.row._workflowHandover || this.row.handoverSnapshot || (this.row.deliveryProjectLaunch ? { missing: true } : null)
    },
    contractApplication() {
      if (!this.row.contractId || this.projectSheet || this.row.standaloneHandover || this.row.deliveryProject || this.row.financeRecord || this.row.monthlyStatementReview || this.serviceForm) return false
      return this.todoItem.formKey ? this.todoItem.formKey.startsWith('business:341201:') : Array.isArray(this.row.feeTerms)
    },
    hasFeeTerms() {
      return this.contractApplication && Array.isArray(this.row.feeTerms) && this.row.feeTerms.length > 0
    },
    serviceForm() { return serviceFormSnapshot(this.row) },
    isProjectServiceFollowup() {
      return this.row.projectHandover === true || this.row.deliveryProjectFollowup === true
        || this.row.actionCode === 'service_followup'
        || this.todoItem.actionCode === 'service_followup'
    },
    canEditHandler() { return (this.todoItem.canApprove === true || this.todoItem.canHandle === true) && Array.isArray(this.todoItem.approvalEditableFields) && this.todoItem.approvalEditableFields.includes('handlerUserId') },
    displayFields() {
      return Array.isArray(this.row._workflowDisplay) ? this.row._workflowDisplay.filter(field => field && typeof field.label === 'string' && field.label.trim()) : []
    },
    financeFiles() {
      try {
        return JSON.parse(this.row.attachment || '[]').filter(file => typeof file.fileName === 'string' && file.fileName.startsWith('/profile/') && !file.fileName.includes('..'))
      } catch (error) {
        return []
      }
    },
    recruitColumns() {
      return [
        { title: '项目', dataIndex: 'name' },
        { title: '申请时原资料', dataIndex: 'before' },
        { title: '申请后内容', dataIndex: 'after' }
      ]
    },
    recruitSnapshot() {
      const fields = {
        title: '职位名称',
        name: '候选人',
        customerName: '所属客户',
        ownerName: '负责人',
        city: '地点',
        industry: '行业',
        experience: '经验要求',
        skills: '技能',
        salaryMin: '月薪下限',
        salaryMax: '月薪上限',
        headcount: '招聘人数',
        requirements: '岗位要求',
        feeTerms: '收费条件',
        targetDate: '目标日期',
        contractId: '关联合同编号',
        experienceYears: '经验年限',
        status: '当前状态'
      }
      const before = this.row.snapshot || {}
      const changes = this.row.fields || {}
      return Object.entries(fields)
        .filter(([key]) => before[key] !== undefined || changes[key] !== undefined)
        .map(([key, name]) => ({ key, name, before: before[key] === null ? '—' : before[key], after: changes[key] === undefined ? '保持原值' : changes[key] === null ? '—' : changes[key] }))
    },
    normalizedRow() {
      const result = {}
      Object.keys(this.row || {}).forEach(key => {
        const value = this.row[key]
        result[key] = this.row._workflowApi && value && typeof value === 'object' ? JSON.stringify(value) : Array.isArray(value) ? value.join('、') : value
      })
      if (this.row.financeRecord) result.recordType = financeTypes[this.row.recordType] || this.row.recordType
      return result
    },
    formItems() {
      if (this.serviceForm) return []
      if (this.displayFields.length) return []
      if (this.row._workflowApi)
        return Object.keys(this.row)
          .filter(key => !key.startsWith('_') && !['id', 'state', 'status', 'title', 'actionName', 'actionCode'].includes(key))
          .map(key => ({ label: labels[key] || key, prop: key, formatter: formatApprovalValue }))
      const fields = this.row.financeRecord ? financeLabels : labels
      return Object.keys(this.row || {})
        .filter(key => fields[key])
        .map(key => ({ label: fields[key], prop: key }))
    }
  }
}
</script>
