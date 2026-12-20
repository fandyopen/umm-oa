<template>
  <a-spin :spinning="loading">
    <div class="detail-head">
      <div>
        <h2>{{ contract.name || '合同详情' }}<a-tooltip v-if="contract.canEditCustomer && showModuleAction('contract','edit')" title="修改合同名称"><a-button type="link" size="small" icon="edit" aria-label="修改合同名称" @click="renameVisible=true" /></a-tooltip></h2>
        <div class="detail-meta">
          <a-tag :color="displayContractStatus(contract).color">{{ displayContractStatus(contract).label }}</a-tag
          ><span>{{ contract.code }}</span
          ><a v-if="showModuleAction('customer')" @click="openCustomer">{{ contract.customerName }}</a
          ><span v-else>{{ contract.customerName }}</span
          ><span>负责人：{{ contract.ownerUserName || '未分配' }}</span>
        </div>
      </div>
      <div class="contract-total">
        <span>{{ contract.billingMode === 'monthly' ? '预估年金额' : '合同金额' }}</span><strong>{{ money(contract.amount) }}</strong>
      </div>
    </div>
    <a-alert
      v-if="contract.effectiveVersion && !['active', 'completed', 'terminated'].includes(contract.status)"
      type="info"
      show-icon
      :message="`V${contract.effectiveVersion} 继续生效，应收与风险按原签署版本计算。当前 V${contract.versionNo}：${statuses[contract.status]}。`"
    />
    <a-alert v-if="contract.deleted" type="info" show-icon message="合同已删除，当前仅查看历史；回款、招聘与提成记录仍保留。" class="tw-mt-3" />
    <a-alert v-if="contract.lifecyclePending" type="info" show-icon message="合同作废或终止正在审批，通过后生效；可在审批记录查看，或撤回当前审批。" class="tw-mt-3" />
    <a-alert v-if="contract.status === 'terminated'" type="warning" show-icon message="合同已终止。请处理剩余应收、退款和招聘保证期，全部处理后点击“合同结案”，结案后可删除。" class="tw-mt-3" />
    <a-alert v-if="contract.approvalComment" :type="contract.status === 'rejected' ? 'warning' : 'info'" :message="`合同审批意见：${contract.approvalComment}`" class="tw-mt-3" />
    <a-alert
      v-if="contract.signingPending"
      type="info"
      show-icon
      :message="'签署审批中：' + (contract.signingWorkflow.taskName || '等待审批')"
      description="审批通过后合同才生效；审批期间不能重复签署或创建新版本。"
      class="tw-mt-3"
    />
    <a-alert v-else-if="contract.signingWorkflow && contract.signingWorkflow.status === 'rejected'" type="warning" show-icon message="签署申请已退回，合同尚未生效。请在审批记录查看意见，处理后重新提交签署申请。" class="tw-mt-3" />
    <div class="detail-actions">
      <contract-approval-button :record="contract" type="primary" size="default" @changed="approvalChanged" />
      <a-button key="edit-contract" v-if="editable && showModuleAction('contract', 'edit')" icon="edit" @click="openForm({ contractId })" :loading="!!moduleActionBusy.openForm">编辑草稿</a-button>
      <a-tooltip v-if="editable && showModuleAction('contract', 'submit')" title="流程配置：合同列表 / 提交审批，动作编码 submit"
        ><a-button type="primary" @click="startAction('submit')" v-hasModuleAction="moduleActionBinding('contract', 'submit')" :loading="!!moduleActionBusy.startAction">提交审批</a-button></a-tooltip
      >
      <a-button
        v-if="canMutate && contract.status === 'approved' && !contract.signingPending && showModuleAction('contract', 'sign')"
        key="sign-contract"
        type="primary"
        @click="startAction('sign')"
        v-hasModuleAction="moduleActionBinding('contract', 'sign')"
        :loading="!!moduleActionBusy.startAction"
        >{{ contract.signApprovalEnabled ? '提交签署审批' : '登记签署并生效' }}</a-button
      >
      <a-button
        v-if="canMutate && !contract.signingPending && ['active', 'approved'].includes(contract.status) && showModuleAction('version', 'edit')"
        key="revise-contract"
        @click="confirmAction('revision', '创建新版本', '新版本需要重新审批和签署，原生效版本继续履约。')"
        :loading="!!moduleActionBusy.confirmAction"
        >创建新版本</a-button
      >
      <a-button key="renew-contract" v-if="canMutate && contract.effectiveVersion && showModuleAction('contract', 'add')" icon="reload" @click="renew" :loading="!!moduleActionBusy.openForm">发起续约</a-button>
      <a-button
        v-if="canMutate && ['active', 'terminated'].includes(contract.status) && showModuleAction('contract', 'edit')"
        key="finish-contract"
        @click="confirmAction('finish', '合同结案', '收费全部结清后可结案，结案后停止履约提醒。')"
        :loading="!!moduleActionBusy.confirmAction"
        >合同结案</a-button
      >
      <a-button key="void-contract" v-if="contract.canVoid && showModuleAction('contract', 'void')" type="danger" @click="openLifecycle('void')">作废合同</a-button>
      <a-button key="terminate-contract" v-if="contract.canTerminate && showModuleAction('contract', 'terminate')" type="danger" @click="openLifecycle('terminate')">终止合同</a-button>
      <a-button key="withdraw-contract" v-if="contract.canWithdraw && showModuleAction('contract', 'withdraw')" v-hasModuleAction="moduleActionBinding('contract', 'withdraw')" @click="openLifecycle('withdraw')">撤回审批</a-button>
      <a-button key="remove-contract" v-if="contract.canDelete && showModuleAction('contract', 'remove')" type="danger" @click="openLifecycle('remove')">删除合同</a-button>
    </div>
    <a-tabs v-model="activeTab" class="tw-mt-4">
      <a-tab-pane key="overview" tab="基本信息">
        <a-descriptions bordered size="small" :column="2">
          <a-descriptions-item v-if="serviceSummary.recruitmentRequired" label="招聘服务类型">{{ serviceSummary.typeLabel }}</a-descriptions-item>
          <a-descriptions-item label="是否招聘"><a-tag v-if="serviceSummary.recruitmentRequired != null" :color="serviceSummary.recruitmentRequired ? 'blue' : undefined">{{ serviceSummary.recruitmentRequired ? '是' : '否' }}</a-tag><span v-else>—</span></a-descriptions-item>
          <a-descriptions-item label="服务内容" :span="2"><div class="service-content-tags"><a-tag v-for="service in serviceSummary.services" :key="service" color="cyan">{{ service }}</a-tag><span v-if="!serviceSummary.services.length">未勾选</span></div><small v-if="contract.effectiveVersion && contract.versionNo !== contract.effectiveVersion" class="service-version-note">按生效版本 V{{ contract.effectiveVersion }} 展示，当前修改内容签署后生效。</small></a-descriptions-item>
          <a-descriptions-item label="有无责任">{{ serviceSummary.responsibilityLabel }}</a-descriptions-item>
          <a-descriptions-item label="结算方式">{{ contract.billingMode === 'monthly' ? '按月结算' : '固定金额' }}</a-descriptions-item>
          <a-descriptions-item v-if="contract.billingMode === 'monthly' && (contract.effectiveVersion ? contract.effectiveServiceFeeRule : contract.serviceFeeRule)" label="服务费规则">{{ contract.effectiveVersion ? contract.effectiveServiceFeeRuleLabel || contract.effectiveServiceFeeRule : contract.serviceFeeRuleLabel || contract.serviceFeeRule }}</a-descriptions-item>
          <a-descriptions-item v-if="contract.billingMode === 'monthly' && contract.managementFeeUnitLabel" label="管理费计量单位">{{ contract.managementFeeUnitLabel }}</a-descriptions-item>
          <a-descriptions-item v-if="contract.billingMode === 'monthly'" label="客户计价口径">{{ (contract.effectiveServiceConfig || contract.serviceConfig || {}).pricingMode==='bundled'?'综合含税报价，人工保险已包含':'管理费另收，工资及代缴另加' }}</a-descriptions-item>
          <a-descriptions-item label="服务期限">{{ contract.startDate }} 至 {{ contract.endDate }}</a-descriptions-item
          ><a-descriptions-item label="当前 / 生效版本">V{{ contract.versionNo }} / {{ contract.effectiveVersion ? `V${contract.effectiveVersion}` : '尚未生效' }}</a-descriptions-item>
          <a-descriptions-item label="生效合同额 / 已收">{{ money(contract.effectiveAmount) }} / {{ money(contract.receivedAmount) }}</a-descriptions-item
          ><a-descriptions-item label="待回款">{{ money(contract.outstandingAmount) }}</a-descriptions-item>
          <a-descriptions-item label="收费到期日" :span="2">
            <div v-for="term in displayTerms" :key="term.key">{{ term.title }}：{{ term.dueDate || '未设置' }}</div>
            <span v-if="!displayTerms.length">未设置收费节点</span>
            <a v-if="displayTerms.length" @click="activeTab = 'terms'">查看收费与回款</a>
          </a-descriptions-item>
          <a-descriptions-item v-if="contract.parentContractId" label="续约来源">原合同 #{{ contract.parentContractId }}</a-descriptions-item
          ><a-descriptions-item v-if="contract.opportunityId" label="关联商机">#{{ contract.opportunityId }}</a-descriptions-item>
          <a-descriptions-item label="备注" :span="2">{{ contract.remark || '无' }}</a-descriptions-item>
          <a-descriptions-item label="合同附件" :span="2"
            ><a v-for="(file, index) in attachments" :key="index" :href="file.url" target="_blank" rel="noopener noreferrer" class="tw-mr-4">{{ file.name || '合同附件' }}</a
            ><span v-if="!attachments.length">暂无附件</span></a-descriptions-item
          >
        </a-descriptions>
        <a-descriptions v-for="stage in approvalStages" :key="stage.key" :title="stage.title" bordered size="small" :column="2" class="tw-mt-4">
          <a-descriptions-item label="审批状态">{{ workflowStatus(stage.flow.status) }}</a-descriptions-item>
          <a-descriptions-item label="发起人">{{ stage.flow.submitUserName || stage.flow.submitUserAccount || '—' }}</a-descriptions-item>
          <a-descriptions-item label="发起时间">{{ formatTime(stage.flow.submitTime) }}</a-descriptions-item>
          <a-descriptions-item :label="stage.flow.status === 'running' ? '当前审批人' : '最终审批人'">{{ stage.flow.approvalUserName || '—' }}</a-descriptions-item>
          <a-descriptions-item label="当前节点" :span="2">{{ stage.flow.status === 'running' ? stage.flow.taskName || '等待审批' : workflowStatus(stage.flow.status) }}</a-descriptions-item>
        </a-descriptions>
      </a-tab-pane>
      <a-tab-pane key="terms" tab="收费与回款">
        <h3>{{ contract.effectiveVersion ? `生效收费条款 · V${contract.effectiveVersion}` : '草稿收费条款' }}</h3>
        <a-table :columns="feeColumns" :data-source="displayTerms" :pagination="false" row-key="key" size="small">
          <span slot="money" slot-scope="value">{{ money(value) }}</span>
          <span slot="feeAction" slot-scope="_, record"
            ><span v-if="Number(record.outstandingAmount) <= 0">已收齐</span><span v-else-if="record.pendingReceiptCount">已有回款申请 #{{ record.pendingReceiptId }}（{{ { draft: '草稿待提交', rejected: '退回待处理', approving: '审批中', approved: '待确认' }[record.pendingReceiptStatus] || '待处理' }}）</span><a-button v-else-if="canMutate && contract.effectiveVersion && contract.status !== 'completed' && Number(record.receiptAvailable) > 0 && showModuleAction('fee', 'receive')" type="link" @click="startReceipt(record)"
              >登记回款</a-button
            ></span
          >
        </a-table>
        <template v-if="contract.effectiveVersion && ['draft', 'pending', 'rejected', 'approved'].includes(contract.status)"
          ><h3 class="tw-mt-[22px]">待生效版本收费条款 · V{{ contract.versionNo }}</h3>
          <a-table :columns="feeColumns.slice(0, 5)" :data-source="contract.feeTerms" :pagination="false" row-key="key" size="small"
            ><span slot="money" slot-scope="value">{{ money(value) }}</span></a-table
          ></template
        >
        <h3 class="tw-mt-[22px]">回款流水</h3>
        <a-table :columns="receiptColumns" :data-source="contract.receipts || []" :pagination="{ pageSize: 8 }" row-key="id" size="small"
          ><span slot="money" slot-scope="value">{{ money(value) }}</span></a-table
        >
      </a-tab-pane>
      <a-tab-pane key="commission" tab="提成与业绩"><contract-commission v-if="activeTab === 'commission'" :contract-id="contractId" /></a-tab-pane>
      <a-tab-pane key="approvals" tab="审批记录">
        <a-alert type="info" show-icon message="当前节点审批人可点击“去审批”办理，也可进入统一待办；此处按提交版本追溯审批进度与意见。" class="tw-mb-4" />
        <a-table :columns="versionColumns" :data-source="contract.versions || []" :pagination="false" row-key="id" size="small"
          ><span slot="version" slot-scope="value">V{{ value }} <a-tag v-if="value === contract.effectiveVersion" color="green">当前生效</a-tag></span
          ><span slot="approvalStatus" slot-scope="_, record">{{ workflowStatus(approvalFlow(record).status) }}</span
          ><span slot="workflow" slot-scope="value"><a v-if="value && value.instanceId" @click="workflowPreview = value">查看流程记录</a><span v-else>—</span></span></a-table
        >
        <h3 class="tw-mt-[22px]">签署审批记录</h3>
        <a-table :columns="signingColumns" :data-source="signingHistory" :pagination="false" row-key="requestId" size="small">
          <span slot="signingStatus" slot-scope="value">{{ workflowStatus(value) }}</span>
          <span slot="time" slot-scope="value">{{ formatTime(value) }}</span>
          <span slot="workflow" slot-scope="_, record"><a @click="workflowPreview = record">查看流程记录</a></span>
        </a-table>
        <h3 class="tw-mt-[22px]">作废与终止审批记录</h3>
        <a-table :data-source="contract.lifecycleHistory || []" :pagination="false" row-key="requestId" size="small">
          <a-table-column title="操作" data-index="actionCode"><template slot-scope="value">{{ value === 'void' ? '作废合同' : '终止合同' }}</template></a-table-column>
          <a-table-column title="状态" data-index="status"><template slot-scope="value">{{ { running: '审批中', approved: '已通过', rejected: '已退回', withdrawn: '已撤回' }[value] || value }}</template></a-table-column>
          <a-table-column title="当前节点" data-index="taskName" />
          <a-table-column title="审批流程"><template slot-scope="record"><a @click="workflowPreview = record">查看流程记录</a></template></a-table-column>
        </a-table>
      </a-tab-pane>
      <a-tab-pane key="versions" tab="版本记录">
        <a-table :columns="snapshotColumns" :data-source="contract.versions || []" :pagination="false" row-key="id" size="small"
          ><span slot="version" slot-scope="value">V{{ value }} <a-tag v-if="value === contract.effectiveVersion" color="green">当前生效</a-tag></span
          ><span slot="status" slot-scope="value"
            ><a-tag :color="statusColors[value]">{{ statuses[value] }}</a-tag></span
          ></a-table
        >
        <div class="compare-controls">
          <strong>版本对比</strong
          ><a-select v-model="compareBefore" placeholder="选择原版本" class="tw-w-40"
            ><a-select-option v-for="item in contract.versions || []" :key="item.versionNo" :value="item.versionNo">V{{ item.versionNo }}</a-select-option></a-select
          ><span>与</span
          ><a-select v-model="compareAfter" placeholder="选择新版本" class="tw-w-40"
            ><a-select-option v-for="item in contract.versions || []" :key="item.versionNo" :value="item.versionNo">V{{ item.versionNo }}</a-select-option></a-select
          >
        </div>
        <a-alert v-if="(contract.versions || []).length < 2" type="info" message="每次提交审批保存完整快照，累计两个提交版本后可对比。" />
        <a-table v-else :columns="compareColumns" :data-source="differences" :pagination="false" row-key="field" size="small" :locale="{ emptyText: '所选版本无内容差异' }"
          ><span slot="compare" slot-scope="value" style="white-space: pre-wrap; word-break: break-word">{{ value }}</span></a-table
        >
      </a-tab-pane>
      <a-tab-pane key="operations" tab="操作记录">
        <a-table :data-source="contract.operationHistory || []" :pagination="{ pageSize: 8 }" row-key="id" size="small">
          <a-table-column title="操作" data-index="action"><template slot-scope="value">{{ operationLabels[value] || value }}</template></a-table-column>
          <a-table-column title="原因" data-index="reason" />
          <a-table-column title="操作人" data-index="operatorName" />
          <a-table-column title="时间" data-index="createTime" />
        </a-table>
      </a-tab-pane>
      <a-tab-pane key="reminders" tab="提醒记录">
        <a-alert type="info" message="风险统一在客户风险提醒跟进；完成回款、签署续约或结案后，依据业务条件解除提醒。" class="tw-mb-4" />
        <a-button v-if="showModuleAction('risk')" type="link" @click="openRisks">前往风险提醒处理</a-button>
        <h3>当前合同风险</h3>
        <a-table :columns="reminderColumns" :data-source="contract.reminders || []" :pagination="false" row-key="taskId" size="small" />
        <h3 class="tw-mt-[22px]">处理记录</h3>
        <a-table :columns="logColumns" :data-source="contract.reminderLogs || []" :pagination="{ pageSize: 8 }" row-key="id" size="small" />
      </a-tab-pane>
    </a-tabs>
    <contract-lifecycle-dialog :record="contract" :action="lifecycleAction" @close="lifecycleAction = ''" @success="lifecycleChanged" />
    <contract-name-dialog v-if="renameVisible" :record="contract" :module-meta="moduleContexts.contract" @close="renameVisible=false" @success="renameChanged" />
    <a-modal :visible="!!operation" :title="operationTitle" :confirm-loading="saving || !!moduleActionBusy.runAction" @cancel="operation = ''" @ok="runAction">
      <template v-if="operation === 'submit'"
        ><a-alert type="info" show-icon message="按已发布的审批流程发起" description="审批人及节点由流程设计决定。提交后冻结合同、收费条款和本次流程配置，全部节点通过后才能登记签署。" />
        <p class="tw-mt-3">配置位置：模块管理 → 合同列表 → 提交审批（动作编码：<code>submit</code>）。请先在按钮修改页开启流程设计，再启用审批并发布流程。</p></template
      >
      <template v-else-if="operation === 'sign'"
        ><p>{{ contract.signApprovalEnabled ? '登记实际签署日期并提交审批；全部节点通过后合同才生效，并更新应收与客户合作数据。' : '确认合同已完成线下签署，签署后建立应收并更新客户合作数据。' }}</p>
        <a-date-picker v-model="actionForm.signedDate" value-format="YYYY-MM-DD"
      /></template>
      <template v-else-if="operation === 'receipts'"
        ><p>{{ actionForm.termTitle }} · 待收 {{ money(actionForm.maxAmount) }}</p>
        <a-form layout="vertical"
          ><a-form-item label="本次回款（元）"><a-input-number v-model="actionForm.amount" :min="0.01" :max="actionForm.maxAmount" :precision="2" class="tw-w-full" /></a-form-item
          ><a-form-item label="实际回款日期"><a-date-picker v-model="actionForm.receiptDate" value-format="YYYY-MM-DD" class="tw-w-full" /></a-form-item
          ><a-form-item label="回款说明"><a-textarea v-model="actionForm.remark" :max-length="1000" /></a-form-item></a-form
      ></template>
    </a-modal>
    <a-modal :visible="!!workflowPreview" title="审批流程记录" :footer="null" width="850px" @cancel="workflowPreview = null">
      <p>发起人：{{ workflowPreview && (workflowPreview.submitUserName || workflowPreview.submitUserAccount) || '—' }}　发起时间：{{ formatTime(workflowPreview && workflowPreview.submitTime) }}</p>
      <p>流程实例：{{ workflowPreview && workflowPreview.instanceId }}</p>
      <a-table :columns="workflowColumns" :data-source="workflowPreview ? workflowPreview.history || [] : []" :pagination="false" row-key="taskId" size="small"
        ><span slot="taskStatus" slot-scope="value"
          ><a-tag :color="value === 'done' ? 'green' : 'blue'">{{ { done: '已办理', cancelled: '已撤回', todo: '待审批' }[value] || value }}</a-tag></span
        ></a-table
      >
    </a-modal>
  </a-spin>
</template>

<script>
import { withModuleContexts } from '/src/utils/moduleContext.js'
import { crmModules } from '/src/views/eos/crm/moduleContexts.js'
import moment from 'moment'
import { getContract, contractAction, normalizeContractId } from '/src/api/eos/crm/contracts.js'
import { statuses, statusColors, displayContractStatus, workflowStatus, contractServiceSummary, money, today } from '../shared.js'
import ContractForm from './ContractForm.vue'
import ContractLifecycleDialog from './ContractLifecycleDialog.vue'
import ContractApprovalButton from './ContractApprovalButton.vue'
import ContractNameDialog from './ContractNameDialog.vue'
import ContractCommission from '../../finance/ContractCommission.vue'

export default {
  mixins: [
    withModuleContexts(
      { contract: crmModules.contract, customer: crmModules.customer, fee: crmModules.fee, version: crmModules.version, risk: crmModules.risk },
      {
        openForm: function (props) {
          return { module: 'contract', action: props.contractId ? 'edit' : 'add', label: props.contractId ? '编辑草稿' : '发起续约' }
        },
        startAction: function (action) {
          return { module: 'contract', action, label: action === 'submit' ? '提交审批' : '登记签署' }
        },
        startReceipt: { module: 'fee', action: 'receive', label: '登记回款' },
        confirmAction: function (action, label) {
          return { module: action === 'revision' ? 'version' : 'contract', action: 'edit', label }
        },
        runAction: function () {
          return { module: this.operation === 'receipts' ? 'fee' : 'contract', action: this.operation === 'receipts' ? 'receive' : this.operation, label: this.operationTitle || '提交合同操作' }
        },
        openCustomer: { module: 'customer', action: 'view', label: '查看客户详情' },
        openRisks: { module: 'risk', action: 'view', label: '查看风险提醒' },
        openLifecycle: function (action) { return { module: 'contract', action, label: '合同操作' } }
      }
    )
  ],
  name: 'CrmContractDetail',
  components: { ContractLifecycleDialog, ContractApprovalButton, ContractCommission, ContractNameDialog },
  props: { contractId: { type: Number, required: true }, initialTab: { type: String, default: 'overview' }, initialTermKey: { type: String, default: '' } },
  data() {
    return {
      loading: false,
      saving: false,
      contract: {},
      activeTab: this.initialTab,
      operation: '',
      actionForm: {},
      workflowPreview: null,
      lifecycleAction: '',
      renameVisible: false,
      operationLabels: { rename: '修改合同名称', void: '作废合同', terminate: '终止合同', withdraw: '撤回审批', archive: '删除合同（保留历史）', delete: '彻底删除草稿', void_submit: '提交作废审批', terminate_submit: '提交终止审批', void_rejected: '作废审批退回', terminate_rejected: '终止审批退回' },
      compareBefore: undefined,
      compareAfter: undefined,
      statuses,
      statusColors,
      feeColumns: [
        { title: '收费名称', dataIndex: 'title' },
        { title: '触发条件', dataIndex: 'trigger' },
        { title: '收费金额', dataIndex: 'amount', scopedSlots: { customRender: 'money' } },
        { title: '收费到期日', dataIndex: 'dueDate' },
        { title: '保证期（天）', dataIndex: 'guaranteeDays' },
        { title: '已收', dataIndex: 'receivedAmount', scopedSlots: { customRender: 'money' } },
        { title: '待收', dataIndex: 'outstandingAmount', scopedSlots: { customRender: 'money' } },
        { title: '操作', scopedSlots: { customRender: 'feeAction' } }
      ],
      receiptColumns: [
        { title: '回款日期', dataIndex: 'receiptDate' },
        { title: '金额', dataIndex: 'amount', scopedSlots: { customRender: 'money' } },
        { title: '说明', dataIndex: 'remark' },
        { title: '登记人', dataIndex: 'createBy' }
      ],
      snapshotColumns: [
        { title: '版本', dataIndex: 'versionNo', scopedSlots: { customRender: 'version' } },
        { title: '状态', dataIndex: 'status', scopedSlots: { customRender: 'status' } },
        { title: '提交人', dataIndex: 'submitUserName' },
        { title: '提交时间', dataIndex: 'submitTime' },
        { title: '签署日期', dataIndex: 'signedDate' }
      ],
      versionColumns: [
        { title: '版本', dataIndex: 'versionNo', scopedSlots: { customRender: 'version' } },
        { title: '审批结果', dataIndex: 'status', scopedSlots: { customRender: 'approvalStatus' } },
        { title: '提交人', dataIndex: 'submitUserName' },
        { title: '提交时间', dataIndex: 'submitTime' },
        { title: '当前 / 最终审批人', dataIndex: 'approvalUserName' },
        { title: '审批时间', dataIndex: 'approvalTime' },
        { title: '意见', dataIndex: 'approvalComment' },
        { title: '审批流程', dataIndex: 'workflow', scopedSlots: { customRender: 'workflow' } },
        { title: '签署日期', dataIndex: 'signedDate' }
      ],
      workflowColumns: [
        { title: '审批节点', dataIndex: 'taskName' },
        { title: '审批人', dataIndex: 'assigneeName' },
        { title: '任务状态', dataIndex: 'status', scopedSlots: { customRender: 'taskStatus' } },
        { title: '审批意见', dataIndex: 'comment' },
        { title: '办理时间', dataIndex: 'completeTime' }
      ],
      compareColumns: [
        { title: '变更项目', dataIndex: 'field', width: 120 },
        { title: '原版本', dataIndex: 'before', scopedSlots: { customRender: 'compare' } },
        { title: '新版本', dataIndex: 'after', scopedSlots: { customRender: 'compare' } }
      ],
      signingColumns: [
        { title: '版本', dataIndex: 'versionNo' },
        { title: '审批状态', dataIndex: 'status', scopedSlots: { customRender: 'signingStatus' } },
        { title: '发起人', dataIndex: 'submitUserName' },
        { title: '发起时间', dataIndex: 'submitTime', scopedSlots: { customRender: 'time' } },
        { title: '当前 / 最终审批人', dataIndex: 'approvalUserName' },
        { title: '当前节点', dataIndex: 'taskName' },
        { title: '审批流程', scopedSlots: { customRender: 'workflow' } }
      ],
      logColumns: [
        { title: '处理时间', dataIndex: 'createTime' },
        { title: '处理内容', dataIndex: 'content' },
        { title: '处理人', dataIndex: 'createBy' }
      ],
      reminderColumns: [
        { title: '提醒类型', dataIndex: 'title' },
        { title: '提醒原因', dataIndex: 'reason' },
        { title: '负责人', dataIndex: 'ownerUserName' }
      ]
    }
  },
  computed: {
    serviceSummary() { return contractServiceSummary(this.contract) },
    approvalStages() {
      const version = (this.contract.versions || []).find(item => item.versionNo === this.contract.versionNo) || {}
      return [
        { key: 'contract', title: '合同审批', flow: this.approvalFlow(version) },
        { key: 'sign', title: '签署审批', flow: this.contract.signingWorkflow || {} }
      ]
    },
    signingHistory() {
      return (this.contract.versions || []).flatMap(version => (version.signingHistory || []).map(workflow => ({ ...workflow, versionNo: version.versionNo })))
    },
    editable() {
      return this.canMutate && ['draft', 'rejected'].includes(this.contract.status)
    },
    canMutate() { return this.contract.canEditCustomer && !this.contract.deleted && !this.contract.lifecyclePending },
    displayTerms() {
      return this.contract.effectiveVersion ? this.contract.effectiveFeeTerms || [] : this.contract.feeTerms || []
    },
    operationTitle() {
      return { submit: '提交合同审批', sign: '签署生效', receipts: '登记回款' }[this.operation] || ''
    },
    attachments() {
      try {
        return JSON.parse(this.contract.attachment || '[]').filter(file => ['https://', 'http://', '/profile/'].some(prefix => String(file.url || '').startsWith(prefix)))
      } catch (_) {
        return []
      }
    },
    differences() {
      const versions = this.contract.versions || []
      const before = versions.find(item => item.versionNo === this.compareBefore)?.snapshot || {}
      const after = versions.find(item => item.versionNo === this.compareAfter)?.snapshot || {}
      const fields = { name: '合同名称', serviceType: '服务类型', amount: '合同金额', startDate: '开始日期', endDate: '结束日期', remark: '备注', attachment: '附件', feeTerms: '收费条款' }
      const format = (key, value) =>
        key === 'feeTerms'
          ? (value || [])
              .map(
                term =>
                  `${term.title}：${money(term.amount)}；${term.chargeMode === 'rate' ? `基数 ${money(term.baseAmount)} × ${term.rate}%` : '固定金额'}；${term.trigger}；到期 ${term.dueDate}；保证 ${term.guaranteeDays} 天；${
                    term.remark || ''
                  }`
              )
              .join('； ')
          : key === 'amount'
          ? money(value)
          : key === 'serviceType'
          ? String(after.serviceTypeLabel || before.serviceTypeLabel || value || '—')
          : String(value || '—')
      return Object.keys(fields)
        .filter(key => JSON.stringify(before[key]) !== JSON.stringify(after[key]))
        .map(key => ({ field: fields[key], before: format(key, before[key]), after: format(key, after[key]) }))
        .concat(JSON.stringify(before.serviceConfig?.responsibility)!==JSON.stringify(after.serviceConfig?.responsibility)
          ? [{field:'有无责任',before:contractServiceSummary({serviceConfig:before.serviceConfig}).responsibilityLabel,after:contractServiceSummary({serviceConfig:after.serviceConfig}).responsibilityLabel}]:[])
    }
  },
  async mounted() {
    await this.load()
    if (this.initialTermKey) {
      const term = this.displayTerms.find(item => item.key === this.initialTermKey)
      if (term) this.startReceipt(term)
    }
  },
  methods: {
    requiresRecruitment() {
      return this.serviceSummary.recruitmentRequired === true
    },
    money,
    async approvalChanged() {
      await this.load()
      this.$emit('changed')
    },
    displayContractStatus,
    workflowStatus,
    formatTime(value) {
      return value ? moment(value).format('YYYY-MM-DD HH:mm:ss') : '—'
    },
    approvalFlow(version) {
      const workflow = version.workflow || {}
      return {
        ...workflow,
        status: workflow.status || (version.submitTime ? (['pending', 'rejected', 'withdrawn'].includes(version.status) ? version.status : 'approved') : ''),
        submitUserName: workflow.submitUserName || version.submitUserName,
        submitTime: workflow.submitTime || version.submitTime,
        approvalUserName: workflow.approvalUserName || version.approvalUserName
      }
    },
    openLifecycle(action) { this.lifecycleAction = action },
    renameChanged(record) { this.contract=record;this.$emit('changed') },
    async lifecycleChanged({ deleted }) {
      this.$emit('changed')
      if (deleted) this.$emit('close')
      else await this.load()
    },
    async load() {
      if (!normalizeContractId(this.contractId)) return this.$message.error('合同编号无效，请关闭详情并刷新列表后重试')
      this.loading = true
      try {
        const res = await getContract(this.contractId)
        this.contract = res.data
        const versions = this.contract.versions || []
        this.compareAfter = versions[0]?.versionNo
        this.compareBefore = versions[1]?.versionNo
        this.$emit('loaded', this.contract)
      } finally {
        this.loading = false
      }
    },
    openCustomer() {
      this.$router.push({ path: '/crm/customers', query: { customerId: this.contract.customerId } })
      this.$emit('close')
    },
    openRisks() {
      this.$router.push({ path: '/crm/risks', query: { customerId: this.contract.customerId, contractId: this.contractId } })
      this.$emit('close')
    },
    renew() {
      const last = this.contract.versions?.find(item => item.versionNo === this.contract.effectiveVersion)?.snapshot || this.contract
      this.openForm({
        initial: {
          customerId: this.contract.customerId,
          customerName: this.contract.customerName,
          parentContractId: this.contractId,
          name: `${this.contract.name}（续约）`,
          serviceType: last.serviceType,
          amount: last.amount,
          startDate: moment(last.endDate).add(1, 'day').format('YYYY-MM-DD'),
          endDate: moment(last.endDate).add(1, 'year').format('YYYY-MM-DD'),
          feeTerms: (last.feeTerms || []).map(term => ({ ...term, dueDate: moment(term.dueDate).add(1, 'year').format('YYYY-MM-DD') }))
        }
      })
    },
    openForm(props) {
      this.$createAntdModal({
        modalProps: { title: props.contractId ? '编辑合同草稿' : '续约合同', width: 920, maskClosable: false, footer: null },
        onOk: () => {
          this.load()
          this.$emit('changed')
        },
        content: { template: ContractForm, props }
      })
    },
    async startAction(action) {
      this.actionForm = { revision: this.contract.revision, signedDate: today() }
      this.operation = action
    },
    startReceipt(term) {
      if (term.pendingReceiptCount || Number(term.receiptAvailable) <= 0) return this.$message.warning('该节点已有待处理申请或已收齐，请刷新后核对')
      this.actionForm = { termKey: term.key, termTitle: term.title, maxAmount: Number(term.receiptAvailable), amount: Number(term.receiptAvailable), receiptDate: today(), remark: '' }
      this.operation = 'receipts'
    },
    confirmAction(action, title, content) {
      this.$antdconfirm({
        title,
        content,
        onOk: async () => {
          await contractAction(this.contractId, action, { revision: this.contract.revision })
          this.$message.success('操作成功')
          await this.load()
          this.$emit('changed')
        }
      })
    },
    async runAction() {
      if (this.saving) return
      this.saving = true
      try {
        const operation = this.operation
        const contractId = normalizeContractId(this.contractId)
        if (!contractId) throw new Error('合同编号无效，请刷新合同列表后重试')
        const result = ['submit', 'sign'].includes(operation)
          ? await this.submitConfiguredAction(operation, { ...this.actionForm, contractId, title: (operation === 'sign' ? '签署审批：' : '合同审批：') + this.contract.name + ' - ' + this.contract.customerName }, this.operationTitle)
          : await contractAction(this.contractId, operation, this.actionForm)
        if (!result) return
        this.operation = ''
        const successMessage = result.data?.status === 'pendingApproval' ? (operation === 'sign' ? '签署申请已提交，审批通过后生效' : '合同已提交审批，请等待审批人处理') : operation === 'receipts' ? '回款申请草稿已创建，请到财务与回款管理-回款登记提交审批' : '操作成功'
        this.$message.success(successMessage)
        await this.load()
        this.$emit('changed')
      } finally {
        this.saving = false
      }
    }
  }
}
</script>

<style lang="less" scoped>
.service-content-tags { display: flex; flex-wrap: wrap; gap: 6px; .ant-tag { margin: 0; white-space: normal; } }
.service-version-note { display: block; color: #86909c; margin-top: 6px; }
.detail-head {
  display: flex;
  justify-content: space-between;
  gap: 20px;
  padding-bottom: 20px;
  h2 {
    margin: 0 0 10px;
    font-size: 22px;
    font-weight: 600;
    color: #17212b;
  }
}
.detail-meta,
.detail-actions,
.compare-controls {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
}
.detail-meta {
  color: #667085;
  font-size: 13px;
}
.detail-actions {
  padding: 18px 0;
}
.contract-total {
  text-align: right;
  span {
    display: block;
    color: #667085;
  }
  strong {
    display: block;
    font-size: 24px;
    color: #1769aa;
    margin-top: 4px;
  }
}
.compare-controls {
  margin: 22px 0 14px;
}
@media (max-width: 700px) {
  .detail-head {
    flex-direction: column;
  }
  .contract-total {
    text-align: left;
  }
}
</style>
