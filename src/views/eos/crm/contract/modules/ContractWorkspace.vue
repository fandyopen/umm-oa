<template>
  <page-header-wrapper :breadcrumb="$store.getters.breadcrumb">
    <a-card :bordered="false">
      <div class="workspace-head">
        <div>
          <h2>合同列表</h2>
          <p>以客户为中心管理合同，从起草、审批、签署到履约、回款与续约。</p>
        </div>
        <a-button v-if="showModuleAction('contract', 'add')" type="primary" icon="plus" @click="create" v-hasModuleAction="moduleActionBinding('contract', 'add')" :loading="!!moduleActionBusy.openForm">新建合同</a-button>
      </div>
      <div class="lifecycle">
        <span>客户建档</span><a-icon type="right" /><span>合同起草</span><a-icon type="right" /><span>审批签署</span><a-icon type="right" /><span>收费回款</span><a-icon type="right" /><span>到期续约</span>
      </div>
      <a-alert class="workspace-guide" type="info" show-icon message="当前节点审批人可点击“去审批”或进入统一待办办理；收费、回款和版本在合同详情查看；到期与逾期风险统一进入风险提醒。" />
      <div class="workspace-metrics">
        <div v-for="item in metrics" :key="item.label" class="workspace-metric">
          <span>{{ item.label }}</span
          ><strong>{{ item.value }}</strong>
        </div>
      </div>
      <div class="workspace-filters">
        <a-input-search v-model="query.keyword" placeholder="搜索合同名称、编号或客户" allow-clear class="tw-w-[290px]" @search="refresh" />
        <a-select v-model="query.customerId" allow-clear show-search :filter-option="false" placeholder="全部客户" class="tw-w-[220px]" @search="searchCustomers" @change="refresh"
          ><a-select-option v-for="item in customers" :key="item.id" :value="item.id">{{ item.name }}</a-select-option></a-select
        >
        <a-select v-model="query.ownerUserId" allow-clear show-search option-filter-prop="children" placeholder="全部负责人" aria-label="负责人" class="tw-w-[170px]" @change="ownerChanged"><a-select-option v-for="person in people" :key="person.id" :value="person.id">{{ person.name }}</a-select-option></a-select>
        <a-select v-if="query.ownerUserId" v-model="query.contractRelation" aria-label="人员关联范围" class="tw-w-[190px]" @change="refresh"><a-select-option value="owner">仅当前负责</a-select-option><a-select-option value="owner_or_creator">负责或创建</a-select-option><a-select-option v-if="query.contractRelation==='portfolio'" value="portfolio">看板关联范围（含创建）</a-select-option></a-select>
        <a-select v-model="query.status" allow-clear placeholder="全部合同状态" class="tw-w-[150px]" @change="refresh"
          ><a-select-option v-for="(label, key) in statuses" :key="key">{{ label }}</a-select-option></a-select
        >
        <a-button icon="reload" @click="reset">重置</a-button>
        <a-checkbox v-model="query.includeDeleted" @change="refresh">包含已删除</a-checkbox>
      </div>
      <a-table :loading="loading" :columns="columns" :data-source="rows" row-key="id" :pagination="pagination" size="middle" @change="changePage">
        <span slot="contract" slot-scope="text, record"
          ><a @click="openDetail(record.id)">{{ text }}</a><a-tooltip v-if="record.canEditCustomer && showModuleAction('contract','edit')" title="修改合同名称"><a-button type="link" size="small" icon="edit" aria-label="修改合同名称" @click.stop="openRename(record)" /></a-tooltip
          ><small class="subline">{{ record.code }}</small></span
        >
        <span slot="customer" slot-scope="text, record"
          ><a v-if="showModuleAction('customer')" @click="openCustomer(record.customerId)">{{ text }}</a
          ><span v-else>{{ text }}</span></span
        >
        <span slot="money" slot-scope="value">{{ money(value) }}</span>
        <span slot="projects" slot-scope="value, record"><a-button v-if="record.canViewProjects && Number(value)>0" type="link" size="small" :aria-label="`查看${record.name}的关联项目`" @click="openProjects(record)">{{ value }} 个项目</a-button><a-tag v-else-if="record.canViewProjects" color="orange">未关联</a-tag><span v-else class="subline">无查看权限</span></span>
        <span slot="serviceType" slot-scope="_, record"><span v-if="contractServiceSummary(record).recruitmentRequired">{{ contractServiceSummary(record).typeLabel }}<br /></span>{{ contractServiceSummary(record).responsibilityLabel }}</span>
        <span slot="recruitment" slot-scope="_, record"><a-tag v-if="contractServiceSummary(record).recruitmentRequired != null" :color="contractServiceSummary(record).recruitmentRequired ? 'blue' : undefined">{{ contractServiceSummary(record).recruitmentRequired ? '是' : '否' }}</a-tag><span v-else>—</span></span>
        <div slot="services" slot-scope="_, record" class="service-content-tags"><a-tag v-for="service in contractServiceSummary(record).services" :key="service" color="cyan">{{ service }}</a-tag><span v-if="!contractServiceSummary(record).services.length" class="subline">未勾选</span></div>
        <div slot="feeDueDates" slot-scope="text, record">
          <div v-for="term in feeTerms(record)" :key="term.key" class="fee-date">
            <a-tooltip>
              <template slot="title">
                <div>收费名称：{{ term.title || '未命名收费项' }}</div>
                <div>应收金额：{{ money(term.amount) }}</div>
              </template>
              <a @click="openDetail(record.id, 'terms')">{{ term.dueDate || '未设置' }}</a>
            </a-tooltip>
          </div>
          <span v-if="!feeTerms(record).length">—</span>
        </div>
        <span slot="status" slot-scope="value, record"
          ><a-tag :color="displayContractStatus(record).color">{{ displayContractStatus(record).label }}</a-tag
          ><pending-workflow :record="record" /><small v-if="record.effectiveVersion && !['active', 'completed', 'terminated'].includes(value)" class="subline">V{{ record.effectiveVersion }} 继续生效</small></span
        >
        <span slot="action" slot-scope="_, record" class="contract-row-actions">
          <business-record-delete kind="contract" :record="record" @deleted="load" />
          <contract-approval-button :record="record" @changed="load" />
          <a-button type="link" size="small" @click="openDetail(record.id, detailTab)">查看详情</a-button>
          <a-tooltip v-if="record.handoverCreatePermission" :title="record.handoverBlockedReason || '下一步：填写交接资料并提交审批，客户和合同信息自动带入'"><span><a-button type="link" size="small" :disabled="!record.canCreateHandover" :loading="!!moduleActionBusy.openHandover" @click="openHandover(record)">去创建交接单</a-button></span></a-tooltip>
          <a-button v-if="canEditDraft(record) && showModuleAction('contract','edit')" type="link" size="small" :loading="!!moduleActionBusy.openForm" @click="openForm({}, record.id)">修改</a-button>
          <a-dropdown v-if="availableActions(record).length">
            <a-button type="link" size="small">更多<a-icon type="down" /></a-button>
            <a-menu slot="overlay"
              ><a-menu-item v-for="item in availableActions(record)" :key="item.action" @click="openLifecycle(record, item.action)">{{ item.label }}</a-menu-item></a-menu
            >
          </a-dropdown>
        </span>
      </a-table>
      <p class="service-summary-note">合同管理协议信息；是否招聘、服务内容和服务费规则请进入对应项目查看或维护。</p>
      <contract-lifecycle-dialog v-if="lifecycleRecord" :record="lifecycleRecord" :action="lifecycleAction" @close="lifecycleRecord = null" @success="load" />
      <contract-name-dialog v-if="renameRecord" :record="renameRecord" :module-meta="moduleContexts.contract" @close="renameRecord=null" @success="load" />
      <a-modal :visible="!!handoverChoice" title="此合同已有交接草稿" :footer="null" @cancel="handoverChoice=null"><p>已有 {{ handoverChoice ? handoverChoice.handoverDraftCount : 0 }} 份交接草稿，建议先继续填写已有草稿；如需另一份交接资料，也可以新建。</p><a-space class="handover-choice-actions"><a-button @click="handoverChoice=null">取消</a-button><a-button @click="goHandover(handoverChoice)">仍然新建</a-button><a-button v-if="handoverChoice && handoverChoice.handoverDraftId" type="primary" @click="goHandover(handoverChoice,handoverChoice.handoverDraftId)">继续填写最近草稿</a-button></a-space></a-modal>
    </a-card>
  </page-header-wrapper>
</template>

<script>
import { withModuleContexts } from '/src/utils/moduleContext.js'
import { crmModules } from '/src/views/eos/crm/moduleContexts.js'
import { contractProjectsLocation, contractHandoverLocation } from '/src/utils/projectPortfolio.js'
import { listContracts, listContractCustomers, normalizeContractId } from '/src/api/eos/crm/contracts.js'
import { contractStatuses, statusColors, displayContractStatus, contractServiceSummary, money } from '../shared.js'
import ContractLifecycleDialog from './ContractLifecycleDialog.vue'
import { contractDetailTabs } from '../navigation.js'
import ContractForm from './ContractForm.vue'
import ContractDetail from './ContractDetail.vue'
import ContractApprovalButton from './ContractApprovalButton.vue'
import ContractNameDialog from './ContractNameDialog.vue'
import CustomerDetail from '../../customer/modules/CustomerDetail.vue'

const col = (title, dataIndex, slot, width) => ({ title, dataIndex, width, ...(slot ? { scopedSlots: { customRender: slot } } : {}) })
export default {
  mixins: [
    withModuleContexts(
      { contract: crmModules.contract, customer: crmModules.customer,handovers:{component:'eos/delivery/handovers/index',label:'项目交接'} },
      {
        openForm: function (initial, contractId = 0) { return { module: 'contract', action: contractId ? 'edit' : 'add', label: contractId ? '修改合同草稿' : '新建合同' } },
        openDetail: { module: 'contract', action: 'view', label: '查看合同详情' },
        openCustomer: { module: 'customer', action: 'view', label: '查看客户详情' },
        openRename: { module: 'contract', action: 'edit', label: '修改合同名称' },
        openHandover: { module:'handovers',action:'add',label:'创建交接单' },
        goHandover: function(record,draftId) { return {module:'handovers',action:draftId?'edit':'add',label:draftId?'继续填写交接草稿':'创建交接单'} },
        openLifecycle: function (record, action) {
          return { module: 'contract', action, label: '合同操作' }
        }
      }
    )
  ],
  name: 'CrmContractWorkspace',
  components: { ContractLifecycleDialog, ContractApprovalButton, ContractNameDialog },
  data() {
    return {
      loading: false,
      rows: [],
      total: 0,
      summary: {},
      customers: [],
      people: [],
      query: { keyword: '', customerId: normalizeContractId(this.$route.query.customerId) || undefined, status: undefined, includeDeleted: false,ownerUserId:undefined,contractRelation:'owner' },
      pageNum: 1,
      pageSize: 20,
      openedContract: '',
      lifecycleRecord: null,
      lifecycleAction: '',
      renameRecord: null,
      handoverChoice: null,
      statuses: contractStatuses,
      statusColors
    }
  },
  computed: {
    detailTab() {
      return contractDetailTabs.includes(this.$route.query.tab) ? this.$route.query.tab : 'overview'
    },
    pagination() {
      return { current: this.pageNum, pageSize: this.pageSize, total: this.total, showSizeChanger: true, showTotal: total => `共 ${total} 条` }
    },
    metrics() {
      return [
        { label: '符合筛选的合同', value: this.total },
        { label: '生效合同金额', value: money(this.summary.effectiveAmount) },
        { label: '已回款', value: money(this.summary.receivedAmount) },
        { label: '待回款', value: money(this.summary.outstandingAmount) }
      ]
    },
    columns() {
      return [
        col('合同名称 / 编号', 'name', 'contract'),
        col('客户', 'customerName', 'customer'),
        col('状态', 'status', 'status'),
        col('合同金额', 'amount', 'money'),
        col('负责人', 'ownerUserName', null),
        col('关联项目', 'projectCount', 'projects'),
        col('服务结束', 'endDate', null),
        col('收费到期日', 'feeTerms', 'feeDueDates'),
        col('生效已收', 'receivedAmount', 'money'),
        col('操作', 'action', 'action')
      ]
    }
  },
  watch: {
    '$route.query': {
      handler() {
        if(this.$route.meta?.component===crmModules.contract.component)this.readRoute()
      }
    }
  },
  mounted() {
    this.searchCustomers()
    this.readRoute()
  },
  methods: {
    money,
    contractServiceSummary,
    displayContractStatus,
    async openProjects(record) {
      if(!record.canViewProjects)return this.$message.warning('没有关联项目查看权限')
      if(!(Number(record.projectCount)>0))return
      const target=contractProjectsLocation(this.$store.getters.addRouters,record.id,record.projectPerspective)
      if(!target||this.$router.resolve(target).route.path==='/404')return this.$message.warning('项目入口不可用，请刷新页面核对权限')
      try{await this.$router.push(target)}catch(error){if(error.name!=='NavigationDuplicated')this.$message.error(error.message||'项目列表打开失败')}
    },
    openHandover(record) {
      if(!record.canCreateHandover)return this.$message.warning(record.handoverBlockedReason||'该合同暂不能创建交接单')
      if(record.handoverDraftCount>0){this.handoverChoice=record;return}
      return this.goHandover(record)
    },
    async goHandover(record,draftId) {
      if(!record||!record.canCreateHandover)return this.$message.warning(record?.handoverBlockedReason||'该合同暂不能创建交接单')
      const target=contractHandoverLocation(this.$store.getters.addRouters,record.id,draftId)
      if(!target||this.$router.resolve(target).route.path==='/404')return this.$message.warning('项目交接入口不可用，请刷新页面核对权限')
      try{await this.$router.push(target);this.handoverChoice=null}catch(error){if(error.name==='NavigationDuplicated')this.handoverChoice=null;else this.$message.error(error.message||'交接单打开失败')}
    },
    feeTerms(record) {
      return record.effectiveVersion ? record.effectiveFeeTerms || [] : record.feeTerms || []
    },
    async searchCustomers(name = '') {
      const res = await listContractCustomers({ name })
      this.customers = res.data || []
    },
    async readRoute() {
      this.query.customerId = normalizeContractId(this.$route.query.customerId) || undefined
      this.query.ownerUserId=normalizeContractId(this.$route.query.ownerUserId)||undefined
      this.query.contractRelation=['owner','owner_or_creator','portfolio'].includes(this.$route.query.contractRelation)?this.$route.query.contractRelation:'owner'
      for(const key of ['portfolioPerspective','portfolioKeyword','portfolioCustomerId','portfolioContractId','portfolioRole','portfolioRecruitmentRequired']){this.$delete(this.query,key);if(this.$route.query[key]!==undefined)this.$set(this.query,key,this.$route.query[key])}
      if(this.query.contractRelation==='portfolio'){this.query.status=undefined;this.query.includeDeleted=false;this.query.keyword=''}
      this.pageNum=1
      this.load()
      const id = this.$route.query.contractId
      const entry = `${id}:${this.detailTab}`
      if (id && entry !== this.openedContract) {
        this.openedContract = entry
        this.openDetail(id, this.detailTab, this.$route.query.termKey || '')
      }
      if (this.$route.query.create === '1') {
        const initial = {
          customerId: normalizeContractId(this.$route.query.customerId) || undefined,
          customerName: this.$route.query.customerName,
          opportunityId: normalizeContractId(this.$route.query.opportunityId) || undefined,
          name: this.$route.query.name || '',
          amount: Number(this.$route.query.amount) || 0
        }
        this.openForm(initial)
        this.$router.replace({ path: this.$route.path, query: initial.customerId ? { customerId: initial.customerId } : {} })
      }
    },
    async load() {
      this.loading = true
      try {
        const response = await listContracts({ ...this.query, pageNum: this.pageNum, pageSize: this.pageSize })
        this.people=response.people||[]
        this.rows = response.rows || []
        this.total = response.total || 0
        this.summary = response.summary || {}
        const lastPage = Math.max(1, Math.ceil(this.total / this.pageSize))
        if (this.pageNum > lastPage) {
          this.pageNum = lastPage
          await this.load()
        }
      } finally {
        this.loading = false
      }
    },
    ownerChanged() { this.query.contractRelation='owner';this.refresh() },
    refresh() {
      this.pageNum = 1
      this.load()
    },
    reset() {
      this.query = { keyword: '', customerId: undefined, status: undefined, includeDeleted: false,ownerUserId:undefined,contractRelation:'owner' }
      this.pageNum = 1
      if (Object.keys(this.$route.query).length) this.$router.replace({ path: this.$route.path, query: {} })
      else this.load()
    },
    changePage(pagination) {
      this.pageNum = pagination.current
      this.pageSize = pagination.pageSize
      this.load()
    },
    create() {
      this.openForm(this.query.customerId ? { customerId: this.query.customerId, customerName: this.customers.find(item => item.id === this.query.customerId)?.name } : {})
    },
    canEditDraft(record) { return record.canEditCustomer && !record.deleted && !record.lifecyclePending && !record.signingPending && ['draft','rejected'].includes(record.status) },
    openForm(initial = {}, contractId = 0) {
      const editingId = normalizeContractId(contractId) || 0
      if (contractId && !editingId) return this.$message.warning('合同编号无效，请刷新列表后重试')
      this.$createAntdModal({
        modalProps: { title: editingId ? '修改合同草稿' : '新建客户合同', width: 920, maskClosable: false, footer: null },
        onOk: ({ payload }) => {
          if (!normalizeContractId(payload?.id)) {
            this.$message.error('保存结果缺少有效合同编号，请刷新列表核对')
            return false
          }
          this.load()
          if (!editingId) this.openDetail(payload.id)
        },
        content: { template: ContractForm, props: { initial, contractId: editingId } }
      })
    },
    openDetail(id, initialTab = 'overview', initialTermKey = '') {
      const contractId = normalizeContractId(id)
      if (!contractId) return this.$message.warning('合同编号无效，请刷新列表后重试')
      this.$createAntdDrawer({
        stopPropagation: true,
        drawerProps: { title: '合同详情', width: '85%', maskClosable: true },
        content: { template: ContractDetail, props: { moduleMeta: this.moduleContexts.contract, contractId, initialTab, initialTermKey }, on: { changed: () => this.load() } }
      })
    },
    openCustomer(id) {
      this.$createAntdDrawer({
        stopPropagation: true,
        drawerProps: { title: '客户详情', width: '82%', maskClosable: true },
        content: { template: CustomerDetail, props: { moduleMeta: this.moduleContexts.customer, formId: Number(id) } }
      })
    },
    availableActions(record) {
      return [
        { flag: 'canVoid', action: 'void', label: '作废合同' },
        { flag: 'canTerminate', action: 'terminate', label: '终止合同' },
        { flag: 'canWithdraw', action: 'withdraw', label: '撤回审批' }
      ].filter(item => record[item.flag] && this.showModuleAction('contract', item.action))
    },
    openRename(record) { this.renameRecord={...record} },
    openLifecycle(record, action) {
      this.lifecycleRecord = record
      this.lifecycleAction = action
    }
  }
}
</script>

<style lang="less" scoped>
.contract-row-actions { display: flex; align-items: center; flex-wrap: wrap; gap: 2px; }
.handover-choice-actions { display: flex; flex-wrap: wrap; justify-content: flex-end; }
.service-content-tags { display: flex; flex-wrap: wrap; gap: 4px; .ant-tag { margin: 0; white-space: normal; } }
.service-summary-note { color: #86909c; font-size: 12px; margin: 12px 0 0; }
.workspace-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  h2 {
    color: #17212b;
    margin: 0;
    font-size: 22px;
    font-weight: 600;
  }
  p {
    margin: 7px 0 0;
    color: #667085;
    max-width: 900px;
  }
}
.lifecycle {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 14px;
  padding: 14px 18px;
  background: #f4f8fc;
  color: #42617b;
  border: 1px solid #e5edf4;
  border-radius: 5px;
  margin: 20px 0 12px;
  font-size: 13px;
  .anticon {
    color: #a6b5c3;
    font-size: 10px;
  }
}
.workspace-metrics {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 14px;
  margin-bottom: 22px;
}
.workspace-metric {
  padding: 16px 20px;
  border: 1px solid #e5e9ee;
  border-left: 3px solid #1769aa;
  border-radius: 5px;
  span {
    display: block;
    color: #667085;
    font-size: 12px;
  }
  strong {
    display: block;
    margin-top: 7px;
    font-size: 24px;
    font-weight: 600;
    color: #17212b;
  }
  .danger {
    color: #cf3e36;
  }
}
.workspace-filters {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
  margin-bottom: 18px;
}
.workspace-guide {
  margin-bottom: 18px;
}
.subline {
  display: block;
  color: #98a2b3;
  font-size: 12px;
  margin-top: 4px;
}
.fee-date { white-space: nowrap; }
.fee-date + .fee-date { margin-top: 8px; }
@media (max-width: 900px) {
  .workspace-metrics {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .workspace-metric strong {
    font-size: 20px;
  }
}
</style>
