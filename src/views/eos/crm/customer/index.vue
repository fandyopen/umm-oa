<template>
  <page-header-wrapper :breadcrumb="$store.getters.breadcrumb">
    <a-card :bordered="false">
      <div class="crm-header">
        <div>
          <h2>客户商机</h2>
          <p>点击客户名称查看详情。仅记录沟通时，选「更多 → 新增跟进」。</p>
        </div>
        <div class="crm-header-actions">
          <a-button v-if="canAction('edit')" ghost type="primary" icon="swap" @click="openHandover" :loading="!!moduleActionBusy.openHandover">批量移交</a-button>
          <a-upload v-if="canAction('add')" accept=".xlsx,.xls" :show-upload-list="false" :before-upload="handleImportFile">
            <a-button icon="upload" :loading="importing">导入</a-button>
          </a-upload>
          <a-button icon="file-excel" @click="downloadImportTemplate">导入模板</a-button>
          <a-button v-if="canAction('export')" icon="download" @click="handleExport" :loading="!!moduleActionBusy.handleExport">导出</a-button>
          <a-button type="primary" icon="plus" @click="handleAdd" v-hasModuleAction="moduleActionBinding('customer', 'add')" :loading="!!moduleActionBusy.openCustomerForm">新增客户商机</a-button>
        </div>
      </div>

      <a-tabs v-model="activePool" :animated="false" @change="handlePoolChange">
        <a-tab-pane key="mine" tab="客户商机" />
        <a-tab-pane key="public" tab="客户公海" />
      </a-tabs>

      <div v-if="activePool === 'mine' && canViewModule('opportunity')" class="pipeline-stats">
        <button
          v-for="group in pipelineGroups"
          :key="group[0]"
          type="button"
          :class="{ selected: (queryParam.pipelineGroup || 'all') === group[0], urgent: group[0] === 'overdue' && totals.overdue }"
          :aria-pressed="(queryParam.pipelineGroup || 'all') === group[0]"
          @click="selectGroup(group[0])"
        >
          <span>{{ group[1] }}</span><strong>{{ totals[group[0]] || 0 }}</strong>
        </button>
      </div>
      <div class="report-line">
        <span v-if="activePool === 'mine' && canViewModule('opportunity')">当前筛选合计 · 预估签约毛利/月 <strong>¥{{ amount(totals.monthlyProfit || 0) }}</strong></span>
        <a-popover trigger="click" placement="bottomRight" title="选择展示列">
          <div slot="content" style="display:grid;gap:8px">
            <a-checkbox v-for="col in optionalColumns" :key="col.dataIndex" :checked="!hiddenColumns.includes(col.dataIndex)" @change="toggleColumn(col.dataIndex)">{{ col.title }}</a-checkbox>
          </div>
          <a-button icon="setting" size="small">显示列</a-button>
        </a-popover>
      </div>
      <a-form layout="inline" class="crm-filter" :form="filterForm">
        <a-form-item label="企业全称">
          <a-input v-model="queryParam.name" allow-clear placeholder="名称" class="tw-w-[170px]" />
        </a-form-item>
        <a-form-item v-if="activePool === 'mine' && canViewModule('opportunity')" label="商机阶段">
          <a-select v-model="queryParam.pipelineStage" allow-clear placeholder="全部" class="tw-w-[140px]" @change="changeStage">
            <a-select-option v-for="phase in phases" :key="phase" :value="phase">{{ phase }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="行业">
          <industry-select v-model="queryParam.industry" placeholder="全部" class="tw-w-[150px]" />
        </a-form-item>
        <a-form-item v-show="advanced" label="规模">
          <a-select v-model="queryParam.companyScale" allow-clear placeholder="全部" class="tw-w-[130px]">
            <a-select-option v-for="item in options.scales" :key="item.value" :value="item.value">{{ item.label }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item v-show="advanced" label="地区">
          <area-field v-model="queryParam.region" :code.sync="queryParam.regionCode" class="tw-w-[355px]" />
        </a-form-item>
        <a-form-item v-show="advanced" label="企业性质">
          <a-select v-model="queryParam.enterpriseNature" allow-clear placeholder="全部" class="tw-w-[140px]">
            <a-select-option v-for="item in options.natures" :key="item.value" :value="item.value">{{ item.label }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item v-show="advanced" label="商机来源">
          <a-select v-model="queryParam.customerSource" @change="$delete(queryParam, 'sourceDetail')" allow-clear placeholder="全部" class="tw-w-[140px]">
            <a-select-option v-for="item in options.sources" :key="item.value" :value="item.value">{{ item.label }}</a-select-option>
          </a-select>
        </a-form-item>
        <template v-if="advanced">
          <a-form-item label="来源明细">
            <a-select v-model="queryParam.sourceDetail" :disabled="!queryParam.customerSource" allow-clear placeholder="先选来源" style="width:150px">
              <a-select-option v-for="item in sourceDetails" :key="item.value" :value="item.value">{{ item.label }}</a-select-option>
            </a-select>
          </a-form-item>
          <a-form-item v-if="queryParam.customerRelation !== 'portfolio'" label="业务负责人">
            <department-member-select v-model="queryParam.ownerUserId" :members="owners" placeholder="全部" style="width:190px" />
          </a-form-item>
          <template v-if="activePool === 'mine' && canViewModule('opportunity')">
            <a-form-item v-for="field in extraFilters" :key="field.key" :label="field.label">
              <a-select v-model="queryParam[field.key]" allow-clear placeholder="全部" style="width:155px">
                <a-select-option v-for="item in field.items" :key="item.value" :value="item.value">{{ item.label }}</a-select-option>
              </a-select>
            </a-form-item>
            <a-form-item label="预估签约时间">
              <a-date-picker v-model="queryParam.closeFrom" value-format="YYYY-MM-DD" placeholder="起始日期" style="width:135px" />
              至 <a-date-picker v-model="queryParam.closeTo" value-format="YYYY-MM-DD" placeholder="结束日期" style="width:135px" />
            </a-form-item>
          </template>
        </template>
        <a-form-item v-show="advanced" label="合作状态">
          <a-select v-model="queryParam.cooperationStatus" allow-clear placeholder="全部" class="tw-w-[130px]">
            <a-select-option v-for="item in options.statuses" :key="item.value" :value="item.value">{{ item.label }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item>
          <a-space>
            <a-button type="primary" icon="search" @click="handleSearch">查询</a-button>
            <a-button icon="reload" @click="resetSearch">重置</a-button>
            <a-button type="link" size="small" @click="advanced = !advanced">{{ advanced ? '收起' : '更多筛选' }}<a-icon :type="advanced ? 'up' : 'down'" /></a-button>
          </a-space>
        </a-form-item>
      </a-form>

      <a-alert v-if="queryParam.customerRelation==='portfolio'" type="info" show-icon class="tw-mb-4" message="已筛选我的看板关联客户，保留看板的客户、职责及招聘服务范围。" />
      <a-alert v-else-if="queryParam.customerId" type="info" show-icon class="tw-mb-4">
        <template slot="message">
          {{ $route.query.businessId ? '已定位商机关联客户，可在商机推进中查看活动记录。' : '已定位关联客户。' }}
          <a @click="resetSearch">查看全部客户</a>
        </template>
      </a-alert>
      <a-alert v-if="noData" type="info" show-icon message="当前条件下没有客户，请调整筛选条件或新增客户商机。" />
      <s-table v-show="!noData" ref="table" :customRow="rowClick" size="default" rowKey="id" :columns="visibleColumns" :scroll="{ x: tableWidth }" :data="loadData">
        <span slot="types" slot-scope="text, record">
          <a-tooltip :title="record.opportunityTypeNames || record.potentialCooperation"><div class="result-text">{{ record.opportunityTypeNames || record.potentialCooperation || '—' }}</div></a-tooltip>
          <div v-if="record.demandCount != null" class="customer-sub">{{ record.demandCount }} 人</div>
        </span>
        <span slot="pace" slot-scope="text, record">
          <a-tag v-if="text" :color="record.frequency === 'priority' ? 'red' : record.frequency === 'normal' ? 'blue' : ''">{{ text }}</a-tag>
          <a-tooltip v-if="record.businessRisk" :title="record.businessRisk"><div class="activity-overdue"><a-icon type="warning" /> 有业务风险</div></a-tooltip>
        </span>
        <span slot="pipeline" slot-scope="text, record">
          <a-tag :color="stageColors[text]">{{ text || '—' }}</a-tag>
          <pending-workflow :record="record" />
          <div class="customer-sub">{{ record.salesPending || record.cooperationIntent && ('意向 · ' + record.cooperationIntent) }}</div>
        </span>
        <span slot="forecast" slot-scope="text, record">
          {{ text === '' || text == null ? '—' : '¥' + Number(text).toLocaleString('zh-CN', { minimumFractionDigits: 2 }) }}
          <div class="customer-sub">{{ record.expectedCloseDate }}</div>
        </span>
        <span slot="owner" slot-scope="text">
          <div class="owner-cell">
            <a-avatar size="small" class="tw-bg-[#eaf3fb] tw-text-[#1769aa]">
              {{ (text || '?').slice(0, 1) }}
            </a-avatar>
            <span>{{ text || '未分配' }}</span>
          </div>
        </span>
        <span slot="activity" slot-scope="text, record">
          <a-tooltip v-if="record.lastFollowupResult" :title="record.lastFollowupResult"><div class="result-text">{{ record.lastFollowupResult }}</div></a-tooltip>
          <span :class="{ 'activity-stale': isStale(record.lastFollowupTime) }">
            {{ text || '暂无跟进' }}
          </span>
          <div v-if="record.lastFollowupTime" class="activity-next">
            <span>{{ record.nextFollowupPlan || '未填写下一步计划' }}</span>
            <small v-if="record.nextFollowupTime" :class="{ 'activity-overdue': record.followupOverdue }">
              {{ record.followupOverdue ? '已超期 · ' : '下次跟进 · ' }}{{ record.nextFollowupTime }}
            </small>
          </div>
          <div v-else-if="record.pipelineStage === '待跟进'" class="activity-next activity-empty">尚未首次跟进</div>
        </span>
        <span slot="action" slot-scope="text, record">
          <div class="customer-row-actions">
            <a-tooltip :title="guide(record).hint">
              <a-button type="primary" size="small" :loading="busyRow === record.id" @click.stop="runGuide(record)">
                {{ guide(record).label }}
              </a-button>
            </a-tooltip>
            <a-dropdown :trigger="['click']">
              <a-button type="link" size="small" @click.stop>更多<a-icon type="down" /></a-button>
              <a-menu slot="overlay" @click="({ key }) => handleAction(key, record)">
                <a-menu-item v-if="canAction('track') && record.publicPool !== '1' && guide(record).key !== 'followup'" key="followup"><a-icon type="message" /> 新增跟进</a-menu-item>
                <a-menu-item v-if="!canAction('edit') && record.opportunityId && !record.salesPending && canModule('opportunity','edit')" key="salesEdit"><a-icon type="edit" /> 编辑商机信息</a-menu-item>
                <a-menu-item v-if="record.opportunityId" key="history"><a-icon type="history" /> 推进记录</a-menu-item>
                <a-menu-item v-if="canReactivate(record)" key="reactivate"><a-icon type="reload" /> 重新激活商机</a-menu-item>
                <a-menu-item v-if="record.publicPool !== '1' && showModuleAction('contract','add') && guide(record).key !== 'create'" key="create"><a-icon type="file-text" /> 创建合同</a-menu-item>
                <a-menu-item v-if="showModuleAction('commission')" key="commission"><a-icon type="calculator" /> 业绩与提成</a-menu-item>
                <a-menu-item key="detail"><a-icon type="profile" /> 查看详情</a-menu-item>
                <a-menu-item v-if="canAction('edit') && record.publicPool !== '1'" key="edit"><a-icon type="edit" /> 编辑客户商机</a-menu-item>
                <a-menu-item v-if="canAction('add')" key="copy"><a-icon type="copy" /> 复制新建</a-menu-item>
                <a-menu-item v-if="canAction('edit') && record.publicPool !== '1'" key="assign"><a-icon type="user-switch" /> 客户分配</a-menu-item>
                <a-menu-item v-if="canAction('edit') && record.publicPool !== '1'" key="release"><a-icon type="inbox" /> 移入公海</a-menu-item>
                <a-menu-divider v-if="canAction('edit') || canAction('track') || canAction('remove')" />
                <a-menu-item v-if="canAction('remove')" key="delete" danger><a-icon type="delete" /> 删除客户</a-menu-item>
              </a-menu>
            </a-dropdown>
          </div>
        </span>
      </s-table>
    </a-card>
  </page-header-wrapper>
</template>

<script lang="jsx">
import { downloadFixedTemplate, fetchFixedTemplate, getBusinessTemplateSchema } from '/src/api/system/templates.js'
import { withModuleContexts } from '/src/utils/moduleContext.js'
import { crmModules } from '/src/views/eos/crm/moduleContexts.js'
import STable from '/src/components/Table/index.jsx'
import { read as readXlsx, utils as xlsxUtils } from 'xlsx'
import * as xlsxStyle from 'xlsx-js-style'
import IndustrySelect from '/src/components/IndustrySelect/index.vue'
import AreaField from './modules/AreaField.vue'
import { quotedRow, importedRow } from './quote.js'
import { listCustomerOwners } from '/src/api/eos/crm/index.js'
import { claimCustomer, deleteCustomer, getCustomer, exportCustomers, importCustomers, listCustomers, releaseCustomer } from '/src/api/eos/crm/index.js'
import AssignForm from './modules/AssignForm.vue'
import CustomerDetail from './modules/CustomerDetail.vue'
import CustomerForm from './modules/CustomerForm.vue'
import FollowupForm from './modules/FollowupForm.vue'
import HandoverForm from './modules/HandoverForm.vue'
import { getBusiness } from '/src/api/eos/business/business.js'
import { pipelineGroups, stages } from './pipeline.js'
import { pipelineActions } from './pipelineActions.js'
import { fillCustomerTemplate } from './customerWorkbook.js'
import { loadCustomerDictionaries } from './customerDictionaries.js'

const cooperationStatuses = ['潜在客户', '初步接洽', '合作中', '重点客户', '暂停合作', '已流失']

export default {
  mixins: [
    withModuleContexts(
      { customer: crmModules.customer, commission: crmModules.commission, opportunity: crmModules.opportunity,
        contract: crmModules.contract, handovers: { component: 'eos/delivery/handovers/index', label: '项目交接' } },
      {
        openCustomerForm: function (props) {
          return { module: 'customer', action: props.isUpdate ? 'edit' : 'add', label: props.isUpdate ? '修改客户商机' : props.copySourceId ? '复制新建客户' : '新建客户' }
        },
        handleDetail: { module: 'customer', action: 'view', label: '查看客户商机详情' },
        openFollowup: { module: 'customer', action: 'track', label: '新增跟进' },
        openAssign: { module: 'customer', action: 'edit', label: '客户分配' },
        openHandover: { module: 'customer', action: 'edit', label: '批量移交' },
        handleRelease: { module: 'customer', action: 'edit', label: '移入客户公海' },
        handleClaim: { module: 'customer', action: 'view', label: '领取客户' },
        handleDelete: { module: 'customer', action: 'remove', label: '删除客户' },
        handleExport: { module: 'customer', action: 'export', label: '导出客户' },
        importCustomerFile: { module: 'customer', action: 'add', label: '导入客户' }
      }
    ),
    pipelineActions
  ],
  name: 'CrmCustomers',
  computed: {
    sourceDetails() { return (this.options.details || []).filter(item => item.value.startsWith(this.queryParam.customerSource + '_')) },
    optionalColumns() { return this.columns.filter(col => col.dataIndex && col.dataIndex !== 'name' && (!col.sales || this.canViewModule('opportunity') && this.activePool === 'mine')) },
    extraFilters() {
      const items = [
        {key:'opportunityType', label:'商机类型', items:(this.options.types || []).map(o => ({ ...o,label:o.value+' '+o.label }))},
        {key:'frequency', label:'跟进节奏', items:this.options.frequencies || []},
        {key:'hasRisk', label:'业务风险', items:[{value:'1',label:'有风险提示'},{value:'0',label:'无风险提示'}]}
      ]
      if (this.canViewModule('contract')) items.push({key:'signStatus', label:'签约状态', items:['未签约','审批中','待签署','已签约','已完成','已终止'].map(value => ({ value,label:value }))})
      return items
    },
    visibleColumns() {
      return this.columns.filter(col => !this.hiddenColumns.includes(col.dataIndex) && (!col.sales || (this.activePool === 'mine' && this.canViewModule('opportunity'))))
    },
    tableWidth() { return this.visibleColumns.reduce((total,col) => total + col.width, 0) }
  },
  components: { IndustrySelect, AreaField, STable },
  created() {
    this.loadDictionaries()
    listCustomerOwners({}).then(res => { this.owners = res.data || [] }).catch(() => this.$message.warning('业务负责人选项加载失败'))
  },
  data() {
    return {
      activePool: 'mine',
      advanced: false, owners:[],
      hiddenColumns:['primaryContactName','expectedAmount','latestQuote','signStatus','sourceDetailLabel','signedDate','signedServiceFee','invoiceTypesLabel','businessRisk','socialInsurance','customerSourceLabel','primaryContactPhone','companyScaleLabel'],
      pipelineGroups,
      phases: ['待跟进','待完善',...stages,'赢单','输单','合同跟进','已签约'],
      totals: {},
      noData: false,
      importing: false,
      options: { industries: [], scales: [], natures: [], sources: [], taxpayers: [], statuses: cooperationStatuses.map(value => ({ value, label: value })) },
      filterForm: this.$form.createForm(this),
      queryParam: {},
      rowClick: record => ({
        on: {
          click: () => this.handleDetail(record)
        },
        style: { cursor: 'pointer' }
      }),
      loadData: param => {
        const query = {
          ...param,
          ...this.queryParam,
          publicPool: this.activePool === 'public' ? '1' : '0'
        }
        return listCustomers(query).then(res => {
          this.totals = res.pipelineTotals || {}
          this.noData = res.total === 0
          return {
            data: res.rows || [],
            totalCount: res.total,
            pageNum: param.pageNum,
            pageSize: param.pageSize
          }
        })
      },
      columns: [
        {
          title: '企业全称',
          dataIndex: 'name', width: 172,
          align: 'left',
          customRender: (text, record) => (
            <div>
              <div class="customer-link">{text}</div>
              <div class="customer-sub">
                <a-tag color={this.statusColor(record.cooperationStatus)}>{record.cooperationStatus || '未设置'}</a-tag>
                {[record.industryLabel,record.region].filter(Boolean).join(' · ')}
              </div>
            </div>
          )
        },
        { title:'商机类型 / 人数', dataIndex:'opportunityTypes', width:158, sales:true, scopedSlots:{customRender:'types'} },
        { title:'跟进节奏', dataIndex:'frequencyLabel', width:98, sales:true, scopedSlots:{customRender:'pace'} },
        { title:'最新跟进阶段', dataIndex:'pipelineStage', width:112, sales:true, scopedSlots:{customRender:'pipeline'} },
        { title:'跟进结果 / 下步行动', dataIndex:'lastFollowupTime', width:178, scopedSlots:{customRender:'activity'} },
        { title:'月毛利 / 预估签约', dataIndex:'monthlyProfit', width:142, sales:true, scopedSlots:{customRender:'forecast'} },
        { title:'业务负责人', dataIndex:'ownerUserName', width:100, scopedSlots:{customRender:'owner'} },
        ...[['primaryContactName','对接人'],['primaryContactPhone','联系方式'],['companyScaleLabel','企业规模'],['customerSourceLabel','商机来源'],['sourceDetailLabel','来源明细'],
          ['latestQuote','最新报价',true],['socialInsurance','社保情况',true],['businessRisk','业务风险提示',true],['invoiceTypesLabel','开票类型',true],
          ['expectedAmount','预计成交金额',true],['signStatus','签约状态'],['signedDate','合同签约时间'],['signedServiceFee','签约服务费']].map(([dataIndex,title,sales]) => ({title,dataIndex,sales,width:160,customRender:v => v ?? '—'})),
        { title: '操作', width: 186, align: 'center', fixed: 'right', scopedSlots: { customRender: 'action' } }
      ]
    }
  },
  watch: {
    '$route.query': {
      immediate: true,
      handler() { if(this.$route.path==='/crm/customers')this.readCustomerRoute() }
    }
  },
  methods: {
    refreshPipeline() { this.refresh() },
    showCustomer(record) { return this.handleDetail(record) },
    canReactivate(record) {
      return !record.salesPending && record.publicPool !== '1' && !record.salesRestricted &&
        (record.opportunityStage === '赢单' || (!record.opportunityId && record.pipelineStage === '已签约')) &&
        this.canViewModule('opportunity') && this.canModule('opportunity','add')
    },
    selectGroup(key) {
      this.$delete(this.queryParam, 'pipelineStage')
      this.$set(this.queryParam, 'pipelineGroup', key)
      this.handleSearch()
    },
    changeStage(value) {
      this.$delete(this.queryParam, 'pipelineGroup')
      this.$set(this.queryParam, 'pipelineStage', value)
      this.handleSearch()
    },
    async readCustomerRoute() {
        const route=this.$route.query
        if (Number.isSafeInteger(Number(route.businessId)) && Number(route.businessId) > 0 && !route.customerId) {
          try {
            const response = await getBusiness(route.businessId)
            if (response.data?.customerId) {
              return this.$router.replace({ path: '/crm/customers', query: { ...route, customerId: String(response.data.customerId), tab: 'opportunities' } })
            }
            if (!(await this.checkModuleAction({ module: 'opportunity', label: '查看历史商机' }))) return
            const { default: BusinessDetail } = await import('../../business/modules/BusinessDetail.vue')
            this.$createAntdDrawer({
              drawerProps: { title: '历史商机 · 未关联客户', width: '75%' },
              content: { template: BusinessDetail, props: { formId: Number(route.businessId), moduleMeta: this.moduleContexts.opportunity } }
            })
          } catch (error) { this.$message.error(error.message || '商机加载失败') }
          return
        }
        const id=route.customerId
        const customerId = Number(id)
        if(route.customerRelation==='portfolio'){
          this.activePool='mine'
          this.queryParam={customerRelation:'portfolio',ownerUserId:route.ownerUserId}
          for(const key of ['portfolioPerspective','portfolioKeyword','portfolioCustomerId','portfolioContractId','portfolioRole','portfolioRecruitmentRequired'])if(route[key]!==undefined)this.$set(this.queryParam,key,route[key])
        } else if (Number.isSafeInteger(customerId) && customerId > 0) {
          this.activePool = 'mine'
          this.queryParam = { customerId }
          if (route.source !== 'followupReminder' || route.businessId) this.$nextTick(() => this.handleDetail({ id: customerId }, ['followups','opportunities'].includes(route.tab) ? route.tab : 'overview'))
        } else {
          const { customerId: ignored,customerRelation,ownerUserId,portfolioPerspective,portfolioKeyword,portfolioCustomerId,portfolioContractId,portfolioRole,portfolioRecruitmentRequired,...filters } = this.queryParam
          this.queryParam = filters
        }
        this.$nextTick(() => this.$refs.table && this.$refs.table.refresh(true))
    },
    amount(value) { return Number(value).toLocaleString('zh-CN',{minimumFractionDigits:2,maximumFractionDigits:2}) },
    toggleColumn(key) {
      this.hiddenColumns = this.hiddenColumns.includes(key) ? this.hiddenColumns.filter(k => k !== key) : [...this.hiddenColumns,key]
    },
    async loadDictionaries() {
      try {
        const dictionaries = await loadCustomerDictionaries(true)
        this.options = { ...this.options, ...dictionaries }
      } catch (error) {
        this.$message.error(error.message || '客户分类选项加载失败，请刷新后重试')
      }
    },
    canAction(action) {
      return this.showModuleAction('customer', action)
    },
    async downloadImportTemplate() {
      try {
        await downloadFixedTemplate('business/customer', '客户商机导入模板')
      } catch (error) {
        this.$message.error(error.message || '模板下载失败')
      }
    },
    handleImportFile(file) {
      this.importCustomerFile(file)
      return false
    },
    importCustomerFile(file) {
      const reader = new FileReader()
      this.importing = true
      reader.onload = async event => {
        try {
          const excelColumns = (await getBusinessTemplateSchema('customer')).fields
          const workbook = readXlsx(event.target.result, { type: 'array', cellDates: false })
          const firstSheet = workbook.Sheets[workbook.SheetNames[0]]
          const sourceRows = xlsxUtils.sheet_to_json(firstSheet, { defval: '', raw: false })
          const rows = sourceRows
            .map(source => {
              const row = {}
              excelColumns.forEach(column => {
                if (column.readOnly) return
                const oldHeaders = {name:'公司名称', companyScale:'规模',customerSource:'客户来源',expectedCloseDate:'预计成交日期',potentialCooperation:'潜在合作业务'}
                if (column.key === 'opportunityTypes' && !Object.hasOwnProperty.call(source,column.label)) return
                row[column.key] = source[column.label] ?? source[oldHeaders[column.key]] ?? ''
              })
              return importedRow(row)
            })
            .filter(row => Object.values(row).some(value => String(value).trim()))
          if (!rows.length) {
            this.$message.warning('文件中没有客户商机数据')
            return
          }
          if (rows.length > 500) {
            this.$message.warning('单次最多导入 500 条，请拆分文件后重试')
            return
          }
          const result = await importCustomers(rows)
          this.$message.success(`新增 ${result.data.imported} 条，按税号更新 ${result.data.updated || 0} 条，跳过 ${result.data.skipped} 条，${result.data.pending || 0} 条商机待审批`)
          if (result.data.errors.length) {
            this.$notification.warning({
              message: '部分客户未导入',
              description: result.data.errors
                .slice(0, 12)
                .map(item => `第 ${item.row} 行 ${item.name || ''}：${item.reason}`)
                .join('\n'),
              duration: 0
            })
          }
          this.refresh()
        } catch (error) {
          this.$message.error(error.message || '无法读取或导入此 Excel 文件')
        } finally {
          this.importing = false
        }
      }
      reader.onerror = () => {
        this.importing = false
        this.$message.error('读取 Excel 文件失败')
      }
      reader.readAsArrayBuffer(file)
      return false
    },
    async handleExport() {
      const query = {
        ...this.queryParam,
        publicPool: this.activePool === 'public' ? '1' : '0'
      }
      try {
        const response = await exportCustomers(query)
        const excelColumns = (await getBusinessTemplateSchema('customer')).fields
        const rows = (response.data || []).map(quotedRow)
        const template = await fetchFixedTemplate('business/customer')
        const workbook = xlsxStyle.read(await template.arrayBuffer(), { type: 'array', cellStyles: true })
        fillCustomerTemplate(xlsxStyle, workbook, excelColumns, rows)
        xlsxStyle.writeFile(workbook, `客户商机_${new Date().toISOString().slice(0, 10)}.xlsx`)
        this.$message.success(`已导出 ${rows.length} 条客户商机`)
      } catch (error) {
        this.$message.error(error.message || '客户商机导出失败')
      }
    },
    handleSearch() {
      this.queryParam = Object.fromEntries(Object.entries(this.queryParam).filter(([, value]) => value !== '' && value != null))
      this.$refs.table.refresh(true)
    },
    resetSearch() {
      this.queryParam = {}
      this.clearCustomerLink()
      this.$refs.table.refresh(true)
    },
    clearCustomerLink() {
      if (!this.$route.query.customerId && !this.$route.query.customerRelation && !this.$route.query.businessId) return
      const { customerId, source,businessId,tab,customerRelation,ownerUserId,portfolioPerspective,portfolioKeyword,portfolioCustomerId,portfolioContractId,portfolioRole,portfolioRecruitmentRequired,...query } = this.$route.query
      this.$router.replace({ path: this.$route.path, query })
    },
    handlePoolChange() {
      this.queryParam = {}
      this.clearCustomerLink()
      this.$nextTick(() => this.$refs.table.refresh(true))
    },
    handleAction(key, record) {
      const actions = {
        commission: async () => {
          if (await this.checkModuleAction({ module: 'commission', label: '查看客户提成' })) this.$router.push({ path: '/finance/commission', query: { customerId: String(record.id) } })
        },
        detail: () => this.handleDetail(record),
        history: () => this.handleDetail(record,'opportunities'),
        salesEdit: () => this.runGuide(record,'salesEdit'),
        create: () => this.runGuide(record,'create'),
        reactivate: () => this.runGuide(record,'reactivate'),
        followup: () => this.openFollowup(record),
        edit: () => this.handleUpdate(record),
        copy: () => this.handleCopy(record),
        assign: () => this.openAssign(record),
        claim: () => this.handleClaim(record),
        release: () => this.handleRelease(record),
        delete: () => this.handleDelete(record)
      }
      actions[key]?.()
    },
    handleAdd() {
      this.openCustomerForm({})
    },
    handleUpdate(record) {
      this.openCustomerForm({ isUpdate: true, updateRow: record })
    },
    handleCopy(record) {
      if (!this.canAction('add')) return
      this.openCustomerForm({ copySourceId: record.id })
    },
    openCustomerForm(props) {
      this.$createAntdDrawer({
        stopPropagation: true,
        drawerProps: {
          title: props.isUpdate ? '修改客户商机' : props.copySourceId ? '复制新建客户商机' : '新建客户商机',
          width: 'min(1160px, 96vw)',
          maskClosable: true
        },
        content: {
          template: CustomerForm,
          props: { ...props, moduleMeta: this.moduleContexts.customer },
          on: {
            ok: async ({ id, followup } = {}) => {
              this.refresh()
              if (id && followup) {
                try { await this.openFollowup((await getCustomer(id)).data) }
                catch (error) { this.$message.warning('客户已保存，请从列表继续跟进') }
              }
            },
            close: () => {}
          }
        }
      })
    },
    handleDetail(record, initialTab = 'overview') {
      this.$createAntdDrawer({
        stopPropagation: true,
        drawerProps: {
          title: '客户商机详情',
          width: '78%',
          maskClosable: true
        },
        content: {
          template: CustomerDetail,
          props: { moduleMeta: this.moduleContexts.customer, formId: record.id, initialTab, focusBusinessId: Number(this.$route.query.businessId || 0) },
          on: { changed: () => this.refresh() }
        }
      })
    },
    openFollowup(record) {
      this.$createAntdModal({
        modalProps: {
          title: `新增跟进 · ${record.name}`,
          width: 620,
          maskClosable: true,
          footer: null
        },
        onOk: () => this.refresh(),
        content: {
          template: FollowupForm,
          props: { record, customerId: record.id, customerName: record.name, moduleMeta: this.moduleContexts.customer }
        }
      })
    },
    openAssign(record) {
      this.$createAntdModal({
        modalProps: {
          title: `客户分配 · ${record.name}`,
          width: 560,
          maskClosable: true,
          footer: null
        },
        onOk: () => this.refresh(),
        content: {
          template: AssignForm,
          props: { customer: record }
        }
      })
    },
    openHandover() {
      this.$createAntdModal({
        modalProps: {
          title: '客户批量移交',
          width: 560,
          maskClosable: true,
          footer: null
        },
        onOk: () => this.refresh(),
        content: {
          template: HandoverForm
        }
      })
    },
    handleClaim(record) {
      this.$antdconfirm({
        title: '领取客户',
        content: `确认领取“${record.name}”吗？领取后你将成为客户负责人。`,
        onOk: () =>
          claimCustomer(record.id).then(() => {
            this.$message.success('客户已领取')
            this.refresh()
          })
      })
    },
    handleRelease(record) {
      this.$antdconfirm({
        title: '移入客户公海',
        content: `确认将“${record.name}”移入公海吗？`,
        onOk: () =>
          releaseCustomer(record.id).then(() => {
            this.$message.success('客户已移入公海')
            this.refresh()
          })
      })
    },
    handleDelete(record) {
      this.$antdconfirm({
        title: '删除客户',
        content: `确认删除“${record.name}”吗？无关联业务的档案会删除，已有跟进或商机的档案会停用并保留历史。`,
        onOk: () =>
          deleteCustomer(record.id).then(res => {
            this.$message.success(res.data?.disabled ? '客户已停用，历史记录已保留' : '客户已删除')
            this.refresh()
          })
      })
    },
    refresh() {
      this.$refs.table.refresh(false)
    },
    statusColor(status) {
      return {
        合作中: 'green',
        重点客户: 'purple',
        潜在客户: 'blue',
        暂停合作: 'orange',
        已流失: 'red'
      }[status]
    },
    isStale(time) {
      if (!time) return true
      return Date.now() - new Date(time.replace(' ', 'T')).getTime() > 30 * 24 * 60 * 60 * 1000
    },
    isFollowupOverdue(time) {
      if (!time) return false
      return new Date(time.replace(' ', 'T')).getTime() < Date.now()
    }
  }
}
</script>

<style lang="less" scoped>
.report-line { display:flex; gap:12px; align-items:center; margin:10px 0; font-size:13px; color:#587184 }
.report-line strong { color:#087d76; font-size:16px; margin-left:6px }
.report-line button { margin-left:auto }
.result-text { max-width:154px; overflow:hidden; white-space:nowrap; text-overflow:ellipsis }
.pipeline-stats {
  display: grid;
  grid-template-columns: repeat(auto-fit,minmax(126px,1fr));
  gap: 10px;
  margin: 4px 0 16px;
  button {
    display: flex;
    flex-direction: column;
    align-items: flex-start;
    padding: 12px 16px;
    border-radius: 8px;
    border: 1px solid #e3e9f0;
    background: white;
    color: #64748b;
    font-size: 13px;
    cursor: pointer;
    strong { font-size: 24px; color: #20344d; line-height: 1.3; }
    &.urgent strong { color: #bd4135; }
    &:hover, &.selected { background: #f1f8ff; border-color: #76b4ef; color: #125da7; }
    &.selected strong { color: inherit; }
  }
}
.crm-header {
  display: flex;
  gap: 18px;
  align-items: flex-start;
  justify-content: space-between;
  margin-bottom: 6px;

  h2 {
    margin: 0;
    color: #17212b;
    font-weight: 600;
    font-size: 22px;
  }

  p {
    margin: 5px 0 0;
    color: #667085;
  }
}

.crm-header-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  justify-content: flex-end;
}

.crm-filter {
  margin: 8px 0 16px;
  padding: 12px 14px 0;
  background: #f8fafb;
  border: 1px solid #e8edf1;
  border-radius: 6px;
}

.customer-link {
  color: #1769aa;
  font-weight: 600;
}

.customer-sub {
  margin-top: 2px;
  color: #64748b;
  font-size: 12px;
}

.owner-cell {
  display: flex;
  gap: 7px;
  align-items: center;
}

.activity-stale {
  color: #c26b18;
}

.activity-next {
  max-width: 170px;
  margin-top: 4px;
  color: #667085;
  font-size: 12px;
  line-height: 1.5;
  overflow-wrap: anywhere;

  small {
    display: block;
    color: #98a2b3;
    font-size: 11px;
  }

  .activity-overdue {
    color: #c24136;
  }
}

.activity-empty {
  color: #c26b18;
}

.customer-row-actions {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 2px;
  white-space: nowrap;
}

@media (max-width: 768px) {
  .crm-header {
    flex-direction: column;
  }

  .crm-header-actions {
    width: 100%;
  }

  .crm-filter :deep(.ant-form-item) {
    width: 100%;
    margin-right: 0;
  }

  .crm-filter :deep(.ant-select),
  .crm-filter :deep(.ant-input) {
    width: 100% !important;
  }
}
</style>
