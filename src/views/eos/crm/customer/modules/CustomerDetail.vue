<template>
  <a-spin :spinning="loading">
    <div class="customer-hero">
      <div>
        <div class="customer-name">{{ customer.name || '-' }}</div>
        <pending-workflow :record="customer" /><div class="customer-meta">
          <a-tag color="blue">{{ customer.industryLabel || customer.industry || '未设置行业' }}</a-tag>
          <a-tag :color="statusColor">{{ customer.cooperationStatus || '未设置状态' }}</a-tag>
          <span>{{ customer.companyScaleLabel || customer.companyScale || '规模未设置' }}</span>
          <span>{{ customer.region || '地区未设置' }}</span>
        </div>
      </div>
      <div class="customer-owner">
        <span>业务负责人</span>
        <strong>{{ customer.ownerUserName || '未分配' }}</strong>
        <small>{{ customer.ownerDept?.deptName || '' }}</small>
      </div>
    </div>

    <section v-if="customer.id && customer.publicPool !== '1'" class="sale-progress">
      <a-steps v-if="customer.opportunityId" :current="progressIndex" :status="customer.opportunityStage === '输单' ? 'error' : 'process'" size="small">
        <a-step v-for="item in progressStages" :key="item" :title="item" />
      </a-steps>
      <div class="guide-row">
        <div><a-tag :color="stageColors[customer.pipelineStage]">{{ customer.pipelineStage }}</a-tag>{{ guide(customer).hint }}</div>
        <a-button v-if="guide(customer).key !== 'detail'" type="primary" :loading="!!busyRow" @click="runGuide(customer)">{{ guide(customer).label }}</a-button>
      </div>
      <a-descriptions v-if="customer.opportunityId" :column="3" size="small">
        <a-descriptions-item label="商机类型">{{ customer.opportunityTypeNames || customer.potentialCooperation || '—' }}</a-descriptions-item>
        <a-descriptions-item label="跟进节奏">{{ customer.frequencyLabel || '—' }}</a-descriptions-item>
        <a-descriptions-item label="预估签约毛利/月">{{ customer.monthlyProfit === '' || customer.monthlyProfit == null ? '—' : formatMoney(customer.monthlyProfit) }}</a-descriptions-item>
        <a-descriptions-item label="岗位及最新报价" :span="3">{{ positionText(customer.positions) || '—' }}</a-descriptions-item>
        <a-descriptions-item label="社保情况" :span="2">{{ customer.socialInsurance || '—' }}</a-descriptions-item>
        <a-descriptions-item label="开票类型">{{ customer.invoiceTypesLabel || '—' }}</a-descriptions-item>
        <a-descriptions-item v-if="customer.businessRisk" label="业务风险提示" :span="3"><span style="color:#c55220">{{ customer.businessRisk }}</span></a-descriptions-item>
        <a-descriptions-item label="合作意向">{{ customer.cooperationIntent || '未填写' }}</a-descriptions-item>
        <a-descriptions-item label="预估签约时间">{{ customer.expectedCloseDate || '未填写' }}</a-descriptions-item>
        <a-descriptions-item label="预计金额">{{ customer.expectedAmount === '' || customer.expectedAmount == null ? '—' : formatMoney(customer.expectedAmount) }}</a-descriptions-item>
        <a-descriptions-item label="客户需求" :span="2">{{ customer.requirement || '未填写' }}</a-descriptions-item>
      </a-descriptions>
      <a-descriptions size="small" :column="3">
        <a-descriptions-item label="商机来源">{{ customer.customerSourceLabel || customer.customerSource || '—' }}</a-descriptions-item>
        <a-descriptions-item label="来源明细" :span="2">{{ customer.sourceDetailLabel || '—' }} {{ customer.sourceNote }}</a-descriptions-item>
        <a-descriptions-item label="跟进结果">{{ customer.lastFollowupResult || '—' }}</a-descriptions-item>
        <a-descriptions-item label="下步行动及时间" :span="2">{{ customer.nextFollowupPlan || '—' }} {{ customer.nextFollowupTime }}</a-descriptions-item>
        <a-descriptions-item v-if="customer.signStatus" label="签约状态">{{ customer.signStatus }}</a-descriptions-item>
        <a-descriptions-item v-if="customer.signedDate" label="合同签约时间">{{ customer.signedDate }}</a-descriptions-item>
        <a-descriptions-item v-if="customer.pipelineContract" label="商务合同附件"><a @click="openContract(customer.pipelineContract.id)">查看关联合同与附件</a></a-descriptions-item>
        <a-descriptions-item v-if="customer.signedDate" label="签约服务费" :span="3">{{ customer.signedServiceFee || '待确认或无项目查看权限' }}</a-descriptions-item>
      </a-descriptions>
      <a-collapse v-if="customer.opportunityId" :bordered="false">
        <a-collapse-panel key="quotes" :header="'报价历史（' + (customer.quoteHistory || []).length + '）'">
          <p v-for="(change, index) in (customer.quoteHistory || []).slice().reverse()" :key="index">{{ change.time.replace('T',' ') }} · {{ change.by }} · {{ positionText(change.positions) || '已移除报价' }}</p>
        </a-collapse-panel>
        <a-collapse-panel key="files" header="客户相关资料及商务合同草案">
          <sales-files readonly :value="customer.customerFiles" />
          <sales-files readonly :value="customer.contractDrafts" />
        </a-collapse-panel>
      </a-collapse>
    </section>

    <div class="metric-grid">
      <div class="metric-item">
        <span>联系人</span>
        <strong>{{ customer.contactCount || contacts.length }}</strong>
      </div>
      <div class="metric-item">
        <span>合作职位</span>
        <strong>{{ customer.cooperationPositions || 0 }}</strong>
      </div>
      <div class="metric-item">
        <span>推荐 / 入职</span>
        <strong>{{ customer.referralCount || 0 }} / {{ customer.hireCount || 0 }}</strong>
      </div>
      <div class="metric-item">
        <span>合同金额</span>
        <strong>{{ formatMoney(customer.contractAmount) }}</strong>
      </div>
      <div class="metric-item">
        <span>回款金额</span>
        <strong>{{ formatMoney(customer.receivedAmount) }}</strong>
      </div>
      <div class="metric-item">
        <span>最近跟进</span>
        <strong class="metric-date">{{ customer.lastFollowupTime || '暂无' }}</strong>
      </div>
    </div>

    <a-tabs :active-key="activeTab" @change="handleTabChange">
      <a-tab-pane key="overview" tab="基本资料">
        <a-descriptions bordered :column="2" size="small">
          <a-descriptions-item label="客户编号">{{ customer.serial || '-' }}</a-descriptions-item>
          <a-descriptions-item label="客户来源">{{ customer.customerSourceLabel || customer.customerSource || '-' }}</a-descriptions-item>
          <a-descriptions-item label="企业性质">{{ customer.enterpriseNatureLabel || customer.enterpriseNature || '-' }}</a-descriptions-item>
          <a-descriptions-item label="税号">{{ customer.taxNumber || '-' }}</a-descriptions-item>
          <a-descriptions-item label="纳税人类型">{{ customer.taxpayerTypeLabel || customer.taxpayerType || '-' }}</a-descriptions-item>
          <a-descriptions-item label="创建日期">{{ customer.createTime || '-' }}</a-descriptions-item>
          <a-descriptions-item label="合同到期">{{ customer.contractExpireDate || '-' }}</a-descriptions-item>
          <a-descriptions-item label="最近回款">{{ customer.lastPaymentDate || '-' }}</a-descriptions-item>
          <a-descriptions-item label="地址" :span="2">{{ customer.address || '-' }}</a-descriptions-item>
          <a-descriptions-item label="协作人员" :span="2">
            <a-tag v-for="item in collaborators" :key="item.userId">{{ item.nickName || item.userName }}</a-tag>
            <span v-if="!collaborators.length">无</span>
          </a-descriptions-item>
          <a-descriptions-item label="备注" :span="2">{{ customer.remark || '-' }}</a-descriptions-item>
        </a-descriptions>
        <div v-if="accounts.length" class="detail-section">
          <h3>银行账户</h3>
          <a-table :columns="accountColumns" :data-source="accounts" :pagination="false" row-key="id" size="small" />
        </div>
      </a-tab-pane>

      <a-tab-pane key="contacts" tab="联系人">
        <a-table :columns="contactColumns" :data-source="contacts" :pagination="false" row-key="id" size="small">
          <span slot="primaryContact" slot-scope="text">
            <a-tag v-if="text === '1'" color="green">首要联系人</a-tag>
            <span v-else>普通联系人</span>
          </span>
        </a-table>
      </a-tab-pane>

      <a-tab-pane key="followups" tab="跟进时间轴">
        <div class="tab-toolbar">
          <span>共 {{ followups.length }} 条跟进记录</span>
          <a-button v-if="canTrack" type="primary" ghost icon="plus" @click="openFollowup" :loading="!!moduleActionBusy.openFollowup">新增跟进</a-button>
        </div>
        <a-empty v-if="!followups.length" description="还没有跟进记录" />
        <a-timeline v-else class="followup-timeline">
          <a-timeline-item v-for="item in followups" :key="item.id" :color="item.method === '拜访' ? 'green' : 'blue'">
            <template #dot>
              <a-icon :type="methodIcon(item.method)" />
            </template>
            <div class="timeline-head">
              <strong>{{ item.followupTime }}</strong>
              <a-tag>{{ item.method }}</a-tag>
              <a-button v-if="canTrack" type="link" size="small" icon="delete" @click="removeFollowup(item)" />
            </div>
            <div class="timeline-content">{{ item.content }}</div>
            <div v-if="item.nextPlan" class="timeline-next">下一步：{{ item.nextPlan }}</div>
            <div v-if="item.nextFollowupTime" class="timeline-next">计划跟进：{{ item.nextFollowupTime }}</div>
          </a-timeline-item>
        </a-timeline>
      </a-tab-pane>

      <a-tab-pane v-if="canViewModule('opportunity') && customer.publicPool !== '1'" key="opportunities" tab="商机推进">
        <a-spin :spinning="relatedLoading.opportunities">
          <a-empty v-if="!opportunities.length" :description="customer.salesPending || '还没有商机推进记录'" />
          <a-collapse v-else :key="String(customer.opportunityId)" :default-active-key="[String(focusBusinessId || customer.opportunityId)]">
            <a-collapse-panel v-for="sale in opportunities" :key="String(sale.id)"
              :header="(Number(sale.id) === Number(customer.opportunityId) ? '当前商机' : '历史商机') + ' · ' + sale.name + ' · ' + (sale.stage || sale.businessState) + ' · ' + (sale.code || '#' + sale.id)">
              <p>{{ sale.requirement || sale.potentialCooperation || '未填写需求' }}</p>
              <a-timeline>
                <a-timeline-item v-for="(item,index) in sale.sealBusinessStages" :key="index">
                  <strong>{{ item.state }}</strong>　{{ item.recordTime }}
                  <div>{{ item.remark }}</div>
                  <a v-for="file in attachments(item)" :key="file.url" class="tw-mr-2" @click="previewDoc(file.name,file.url)">{{ file.name }}</a>
                </a-timeline-item>
              </a-timeline>
            </a-collapse-panel>
          </a-collapse>
        </a-spin>
      </a-tab-pane>
      <a-tab-pane v-if="projectContracts.length" key="projects" tab="关联项目">
        <div v-for="contract in projectContracts" :key="contract.id" class="guide-row">
          <strong>{{ contract.name }}</strong>
          <a-button type="link" @click="runGuide({ id: customer.id, pipelineContract: contract }, 'projects')">查看关联项目（{{ contract.projectCount }}）</a-button>
        </div>
      </a-tab-pane>
      <a-tab-pane v-if="canViewModule('commission')" key="commission" tab="业绩与提成">
        <a-button type="primary" @click="viewCommission">查看该客户的提成核算</a-button>
      </a-tab-pane>
      <a-tab-pane v-if="showModuleAction('contract')" key="contracts" :tab="`关联合同（${contractsTotal}）`">
        <div class="tab-toolbar">
          <span>合同、收费与回款统一关联当前客户</span>
          <div>
            <a-button type="link" @click="viewContracts">查看全部合同</a-button
            ><a-button v-if="canContractAdd && customer.publicPool !== '1'" type="primary" icon="plus" @click="createContract" :loading="!!moduleActionBusy.createContract">新建合同</a-button>
          </div>
        </div>
        <a-alert v-if="customer.contractManaged" type="info" message="客户合同金额、回款和到期日期由已签署生效的合同自动汇总。" class="tw-mb-4" />
        <a-table :loading="relatedLoading.contracts" :columns="contractColumns" :data-source="contracts" :pagination="false" row-key="id" size="small"
          ><span slot="contractName" slot-scope="text, record"
            ><a @click="openContract(record.id)">{{ text }}</a></span
          ><span slot="contractStatus" slot-scope="text, record"
            ><a-tag :color="contractColors[text]">{{ contractStatuses[text] }}</a-tag><pending-workflow :record="record" /></span
          ><span slot="money" slot-scope="text">{{ formatMoney(text) }}</span></a-table
        >
      </a-tab-pane>
      <a-tab-pane v-if="showModuleAction('risk')" key="risks" :tab="`客户风险（${risks.length}）`">
        <a-table :loading="relatedLoading.risks" :columns="riskColumns" :data-source="risks" :pagination="false" row-key="taskId" size="small"
          ><span slot="riskLevel" slot-scope="value"
            ><a-tag :color="value === 'high' ? 'red' : 'orange'">{{ value === 'high' ? '高风险' : '中风险' }}</a-tag></span
          ><span slot="riskAction" slot-scope="_, record"
            ><a-button type="link" @click="record.contractId ? openContract(record.contractId) : (activeTab = 'followups')">{{ record.contractId ? '处理关联合同' : '跟进客户' }}</a-button></span
          ></a-table
        >
      </a-tab-pane>
      <a-tab-pane v-if="showModuleAction('jobs')" key="recruitJobs" tab="合作职位">
        <div class="tab-toolbar"><span>职位名额与实际入职自动汇总至客户档案</span><a-button type="primary" @click="viewRecruitJobs">进入职位管理</a-button></div>
        <a-table :loading="relatedLoading.recruitJobs" :columns="recruitJobColumns" :data-source="recruitJobs" :pagination="false" row-key="id" size="small"
          ><span slot="recruitJob" slot-scope="text, row"
            ><a @click="viewRecruitJobs(row.id)">{{ text }}</a><pending-workflow :record="row" /></span
          ></a-table
        >
      </a-tab-pane>
      <a-tab-pane v-if="showModuleAction('applications')" key="recruitApplications" tab="招聘进展">
        <div class="tab-toolbar"><span>推荐、面试、Offer、入职和保证期由招聘流程统一维护</span><a-button @click="viewRecruitApplications">进入招聘流程</a-button></div>
        <a-table :loading="relatedLoading.recruitApplications" :columns="recruitApplicationColumns" :data-source="recruitApplications" :pagination="false" row-key="id" size="small"
          ><span slot="recruitApplication" slot-scope="text, row"
            ><a @click="viewRecruitApplications(row.id)">{{ text }}</a></span
          ><span slot="recruitStage" slot-scope="text, row">{{ recruitStages[text] || text }}<pending-workflow :record="row" /></span></a-table
        >
      </a-tab-pane>
    </a-tabs>
  </a-spin>
</template>

<script>
import { withModuleContexts } from '/src/utils/moduleContext.js'
import { crmModules } from '/src/views/eos/crm/moduleContexts.js'
import { pipelineActions } from '../pipelineActions.js'
import { stages } from '../pipeline.js'
import { previewDoc } from '/src/components/Office/office.js'
import { listBusiness } from '/src/api/eos/business/business.js'
import { deleteFollowup, getCustomer, listFollowups, listCustomerRisks } from '/src/api/eos/crm/index.js'
import { listContracts, normalizeContractId } from '/src/api/eos/crm/contracts.js'
import { statuses, statusColors } from '../../contract/shared.js'
import ContractDetail from '../../contract/modules/ContractDetail.vue'
import ContractForm from '../../contract/modules/ContractForm.vue'
import FollowupForm from './FollowupForm.vue'
import SalesFiles from './SalesFiles.vue'
import { positionText } from '../quote.js'
import { recruitmentModules, stages as recruitStages } from '/src/views/eos/recruitment/shared.js'
import { recruitmentRequest } from '/src/api/eos/recruitment/index.js'

export default {
  components: { SalesFiles },
  mixins: [
    withModuleContexts(
      { customer: crmModules.customer, contract: crmModules.contract, risk: crmModules.risk, opportunity: crmModules.opportunity,
        commission: crmModules.commission, handovers: { component: 'eos/delivery/handovers/index', label: '项目交接' }, jobs: recruitmentModules.jobs, applications: recruitmentModules.applications },
      {
        createContract: { module: 'contract', action: 'add', label: '新建合同' },
        openContract: { module: 'contract', action: 'view', label: '查看合同详情' },
        viewContracts: { module: 'contract', action: 'view', label: '查看全部合同' },
        viewRecruitJobs: { module: 'jobs', action: 'view', label: '查看客户职位' },
        viewRecruitApplications: { module: 'applications', action: 'view', label: '查看客户招聘进展' },
        openFollowup: { module: 'customer', action: 'track', label: '新增跟进' },
        removeFollowup: { module: 'customer', action: 'track', label: '删除跟进' },
        handleTabChange: function (key) {
          return {
            contracts: { module: 'contract', label: '查看关联合同' },
            risks: { module: 'risk', label: '查看客户风险' },
            recruitJobs: { module: 'jobs', label: '查看客户职位' },
            recruitApplications: { module: 'applications', label: '查看客户招聘进展' }
          }[key]
        }
      }
    ),
    pipelineActions
  ],
  name: 'CustomerDetail',
  props: {
    formId: { type: Number, required: true },
    focusBusinessId: { type: Number, default: 0 },
    initialTab: { type: String, default: 'overview' }
  },
  data() {
    return {
      loading: false,
      relatedLoading: { contracts: false, risks: false, opportunities: false, recruitJobs: false, recruitApplications: false },
      recruitJobs: [],
      recruitApplications: [],
      recruitStages,
      recruitJobColumns: [
        { title: '职位', dataIndex: 'title', scopedSlots: { customRender: 'recruitJob' } },
        { title: '负责人', dataIndex: 'ownerName' },
        { title: '需求人数', dataIndex: 'headcount' },
        { title: '已入职', dataIndex: 'hired' },
        { title: '剩余名额', dataIndex: 'vacancies' }
      ],
      recruitApplicationColumns: [
        { title: '候选人', dataIndex: 'talentName', scopedSlots: { customRender: 'recruitApplication' } },
        { title: '职位', dataIndex: 'jobTitle' },
        { title: '顾问', dataIndex: 'consultantName' },
        { title: '阶段', dataIndex: 'stage', scopedSlots: { customRender: 'recruitStage' } },
        { title: '实际入职', dataIndex: 'actualEntryDate' },
        { title: '保证期结束', dataIndex: 'guaranteeEnd' }
      ],
      activeTab: this.initialTab,
      contracts: [],
      contractsTotal: 0,
      risks: [],
      contractStatuses: statuses,
      contractColors: statusColors,
      contractColumns: [
        { title: '合同', dataIndex: 'name', scopedSlots: { customRender: 'contractName' } },
        { title: '状态', dataIndex: 'status', scopedSlots: { customRender: 'contractStatus' } },
        { title: '生效合同金额', dataIndex: 'effectiveAmount', scopedSlots: { customRender: 'money' } },
        { title: '已回款', dataIndex: 'receivedAmount', scopedSlots: { customRender: 'money' } },
        { title: '生效到期日', dataIndex: 'effectiveEndDate' }
      ],
      riskColumns: [
        { title: '等级', dataIndex: 'level', scopedSlots: { customRender: 'riskLevel' } },
        { title: '类型', dataIndex: 'title' },
        { title: '关联合同', dataIndex: 'contractName' },
        { title: '风险原因', dataIndex: 'reason' },
        { title: '负责人', dataIndex: 'ownerUserName' },
        { title: '操作', scopedSlots: { customRender: 'riskAction' } }
      ],
      customer: {},
      contacts: [],
      accounts: [],
      collaborators: [],
      followups: [],
      opportunities: [],
      contactColumns: [
        { title: '姓名', dataIndex: 'name' },
        { title: '职位', dataIndex: 'position' },
        { title: '电话', dataIndex: 'phone' },
        { title: '微信', dataIndex: 'wechat' },
        { title: '邮箱', dataIndex: 'email' },
        { title: '决策权限', dataIndex: 'decisionRole' },
        { title: '类型', dataIndex: 'primaryContact', scopedSlots: { customRender: 'primaryContact' } }
      ],
      accountColumns: [
        { title: '银行账号', dataIndex: 'account' },
        { title: '账号名称', dataIndex: 'accountName' },
        { title: '开户银行', dataIndex: 'bank' }
      ]
    }
  },
  computed: {
    progressStages() { return ['待跟进', ...stages, this.customer.opportunityStage === '输单' ? '输单' : '赢单'] },
    progressIndex() {
      if (this.customer.pipelineStage === '已签约') return this.progressStages.length
      return Math.max(0, this.progressStages.indexOf(this.customer.pipelineStage === '待跟进' ? '待跟进' : this.customer.opportunityStage))
    },
    projectContracts() { return this.contracts.filter(row => row.canViewProjects && row.projectCount > 0) },
    canTrack() {
      return this.customer.publicPool !== '1' && this.showModuleAction('customer', 'track')
    },
    canContractAdd() {
      return this.showModuleAction('contract', 'add')
    },
    statusColor() {
      return {
        合作中: 'green',
        重点客户: 'purple',
        潜在客户: 'blue',
        已流失: 'red',
        暂停合作: 'orange'
      }[this.customer.cooperationStatus]
    }
  },
  mounted() {
    this.loadCustomer()
  },
  methods: {
    positionText,
    previewDoc,
    attachments(item) {
      try {
        const files = typeof item.attachment === 'string' ? JSON.parse(item.attachment) : item.attachment
        return Array.isArray(files) ? files.filter(file => file?.url && file?.name) : []
      } catch { return [] }
    },
    refreshPipeline() {
      this.$emit('changed')
      return this.loadCustomer()
    },
    async viewCommission() {
      if (!(await this.checkModuleAction({ module: 'commission', label: '查看客户提成' }))) return
      this.$router.push({ path: '/finance/commission', query: { customerId: String(this.formId) } })
      this.$emit('close')
    },
    viewRecruitJobs(id) {
      this.$router.push({ name: 'RecruitmentJobs', query: { customerId: this.formId, ...(Number.isSafeInteger(id) ? { recordId: id } : {}) } })
      this.$emit('close')
    },
    viewRecruitApplications(id) {
      this.$router.push({ name: 'RecruitmentPipeline', query: { customerId: this.formId, ...(Number.isSafeInteger(id) ? { recordId: id } : {}) } })
      this.$emit('close')
    },
    async handleTabChange(key) {
      this.activeTab = key
      if (['contracts', 'risks', 'recruitJobs', 'recruitApplications'].includes(key)) await this.loadRelatedData(key)
    },
    openContract(id) {
      const contractId = normalizeContractId(id)
      if (!contractId) return this.$message.warning('合同编号无效，请刷新客户详情后重试')
      this.$createAntdDrawer({
        stopPropagation: true,
        drawerProps: { title: '合同详情', width: '86%', maskClosable: true },
        content: { template: ContractDetail, props: { moduleMeta: this.moduleContexts.contract, contractId }, on: { changed: () => this.refreshPipeline() } }
      })
    },
    createContract() {
      this.$createAntdModal({
        modalProps: { title: `新建合同 · ${this.customer.name}`, width: 920, maskClosable: false, footer: null },
        onOk: ({ payload }) => {
          if (!normalizeContractId(payload?.id)) {
            this.$message.error('保存结果缺少有效合同编号，请刷新列表核对')
            return false
          }
          this.refreshPipeline()
          this.openContract(payload.id)
        },
        content: { template: ContractForm, props: { initial: { customerId: this.formId, customerName: this.customer.name, opportunityId: this.customer.opportunityId || undefined, amount: Number(this.customer.expectedAmount || 0) } } }
      })
    },
    viewContracts() {
      this.$router.push({ path: '/crm/contracts/list', query: { customerId: this.formId } })
      this.$emit('close')
    },
    async loadCustomer() {
      this.loading = true
      await Promise.all([getCustomer(this.formId), listFollowups(this.formId)])
        .then(([customerResponse, followupResponse]) => {
          this.customer = customerResponse.data || {}
          this.contacts = this.customer.sealMerchantUsers || []
          this.accounts = this.customer.sealMerchantAccounts || []
          this.collaborators = this.customer.collaborators || []
          this.followups = followupResponse.data || []
        })
        .finally(() => {
          this.loading = false
        })
      await Promise.all(['contracts', 'risks', 'opportunities', 'recruitJobs', 'recruitApplications'].map(key => this.loadRelatedData(key)))
    },
    async loadRelatedData(key) {
      if (this.relatedLoading[key]) return
      this.relatedLoading[key] = true
      const module = { contracts: 'contract', risks: 'risk', opportunities: 'opportunity', recruitJobs: 'jobs', recruitApplications: 'applications' }[key]
      try {
        await this.ensureModuleContexts([module]).catch(() => {})
        if (!this.canViewModule(module)) return
        if (key === 'contracts') {
          const response = await listContracts({ customerId: this.formId, pageNum: 1, pageSize: 200 })
          this.contracts = response.rows || []
          this.contractsTotal = response.total || 0
        } else if (key === 'risks') {
          this.risks = (await listCustomerRisks({ customerId: this.formId })).rows || []
        } else if (key === 'recruitJobs') {
          this.recruitJobs = (await recruitmentRequest('/jobs', 'get', { customerId: this.formId, pageSize: 200 })).rows || []
        } else if (key === 'recruitApplications') {
          this.recruitApplications = (await recruitmentRequest('/applications', 'get', { customerId: this.formId, pageSize: 200 })).rows || []
        } else if (this.customer.publicPool !== '1') {
          this.opportunities = (await listBusiness({ customerId: this.formId, pageNum: 1, pageSize: 200 })).rows || []
        }
      } finally {
        this.relatedLoading[key] = false
      }
    },
    openFollowup() {
      this.$createAntdModal({
        modalProps: {
          title: `新增跟进 · ${this.customer.name}`,
          width: 620,
          maskClosable: true,
          footer: null
        },
        onOk: () => {
          this.$emit?.('changed')
          return this.loadCustomer()
        },
        content: {
          template: FollowupForm,
          props: { record: this.customer, customerId: this.formId, customerName: this.customer.name, moduleMeta: this.moduleContexts.customer }
        }
      })
    },
    removeFollowup(item) {
      this.$antdconfirm({
        title: '删除跟进记录',
        content: '确认删除这条跟进记录吗？',
        onOk: () =>
          deleteFollowup(item.id).then(() => {
            this.$message.success('已删除')
            this.refreshPipeline()
          })
      })
    },
    methodIcon(method) {
      return (
        {
          电话: 'phone',
          微信: 'wechat',
          邮件: 'mail',
          拜访: 'environment',
          会议: 'team'
        }[method] || 'message'
      )
    },
    formatMoney(value) {
      const number = Number(value || 0)
      return `￥${number.toLocaleString('zh-CN', {
        minimumFractionDigits: 2,
        maximumFractionDigits: 2
      })}`
    }
  }
}
</script>

<style lang="less" scoped>
.sale-progress {
  margin: 16px 0;
  background: #f5f9ff;
  border: 1px solid #e1ebfa;
  border-radius: 8px;
  padding: 16px;
}
.guide-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 14px 0;
}
.customer-hero {
  display: flex;
  gap: 20px;
  align-items: flex-start;
  justify-content: space-between;
  padding: 4px 0 18px;
  border-bottom: 1px solid #edf0f3;
}

.customer-name {
  color: #17212b;
  font-weight: 650;
  font-size: 24px;
}

.customer-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 7px 12px;
  align-items: center;
  margin-top: 8px;
  color: #667085;
}

.customer-owner {
  min-width: 140px;
  padding-left: 16px;
  text-align: right;
  border-left: 1px solid #edf0f3;

  span,
  small {
    display: block;
    color: #8a96a3;
    font-size: 12px;
  }

  strong {
    display: block;
    margin: 3px 0;
    color: #344054;
    font-size: 17px;
  }
}

.metric-grid {
  display: grid;
  grid-template-columns: repeat(6, minmax(0, 1fr));
  gap: 10px;
  margin: 16px 0;
}

.metric-item {
  min-width: 0;
  padding: 11px 12px;
  background: #f8fafb;
  border: 1px solid #e8edf1;
  border-radius: 5px;

  span {
    display: block;
    margin-bottom: 4px;
    color: #7b8794;
    font-size: 11px;
  }

  strong {
    display: block;
    overflow: hidden;
    color: #17212b;
    font-size: 18px;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  .metric-date {
    font-weight: 500;
    font-size: 13px;
  }
}

.detail-section {
  margin-top: 18px;

  h3 {
    margin-bottom: 8px;
    font-size: 15px;
  }
}

.tab-toolbar {
  display: flex;
  gap: 12px;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 16px;
  color: #667085;
}

.followup-timeline {
  max-width: 900px;
  padding-top: 8px;
}

.timeline-head {
  display: flex;
  gap: 8px;
  align-items: center;
}

.timeline-content {
  margin-top: 6px;
  color: #344054;
  white-space: pre-wrap;
}

.timeline-next {
  margin-top: 5px;
  color: #667085;
  font-size: 12px;
}

@media (max-width: 1100px) {
  .metric-grid {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}

@media (max-width: 650px) {
  .customer-hero {
    flex-direction: column;
  }

  .customer-owner {
    padding: 10px 0 0;
    text-align: left;
    border-top: 1px solid #edf0f3;
    border-left: 0;
  }

  .metric-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
