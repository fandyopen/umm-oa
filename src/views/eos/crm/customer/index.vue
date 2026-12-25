<template>
  <page-header-wrapper :breadcrumb="$store.getters.breadcrumb">
    <a-card :bordered="false">
      <div class="crm-header">
        <div>
          <h2>客户档案</h2>
          <p>统一维护客户主档、联系人、负责人和合作数据，避免重复建档。</p>
        </div>
        <div class="crm-header-actions">
          <a-button v-if="canAction('edit')" ghost type="primary" icon="swap" @click="openHandover" :loading="!!moduleActionBusy.openHandover">批量移交</a-button>
          <a-upload v-if="canAction('add')" accept=".xlsx,.xls" :show-upload-list="false" :before-upload="handleImportFile">
            <a-button icon="upload" :loading="importing">导入</a-button>
          </a-upload>
          <a-button icon="file-excel" @click="downloadImportTemplate">导入模板</a-button>
          <a-button v-if="canAction('export')" icon="download" @click="handleExport" :loading="!!moduleActionBusy.handleExport">导出</a-button>
          <a-button type="primary" icon="plus" @click="handleAdd" v-hasModuleAction="moduleActionBinding('customer', 'add')" :loading="!!moduleActionBusy.openCustomerForm">新增客户</a-button>
        </div>
      </div>

      <a-tabs v-model="activePool" :animated="false" @change="handlePoolChange">
        <a-tab-pane key="mine" tab="客户档案" />
        <a-tab-pane key="public" tab="客户公海" />
      </a-tabs>

      <a-form layout="inline" class="crm-filter" :form="filterForm">
        <a-form-item label="公司名称">
          <a-input v-model="queryParam.name" allow-clear placeholder="名称" class="tw-w-[170px]" />
        </a-form-item>
        <a-form-item label="行业">
          <industry-select v-model="queryParam.industry" placeholder="全部" class="tw-w-[150px]" />
        </a-form-item>
        <a-form-item label="规模">
          <a-select v-model="queryParam.companyScale" allow-clear placeholder="全部" class="tw-w-[130px]">
            <a-select-option v-for="item in options.scales" :key="item.value" :value="item.value">{{ item.label }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="地区">
          <region-select v-model="queryParam.region" placeholder="全部" class="tw-w-[120px]" />
        </a-form-item>
        <a-form-item label="企业性质">
          <a-select v-model="queryParam.enterpriseNature" allow-clear placeholder="全部" class="tw-w-[140px]">
            <a-select-option v-for="item in options.natures" :key="item.value" :value="item.value">{{ item.label }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="客户来源">
          <a-select v-model="queryParam.customerSource" allow-clear placeholder="全部" class="tw-w-[140px]">
            <a-select-option v-for="item in options.sources" :key="item.value" :value="item.value">{{ item.label }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="合作状态">
          <a-select v-model="queryParam.cooperationStatus" allow-clear placeholder="全部" class="tw-w-[130px]">
            <a-select-option v-for="item in options.statuses" :key="item.value" :value="item.value">{{ item.label }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item>
          <a-space>
            <a-button type="primary" icon="search" @click="handleSearch">查询</a-button>
            <a-button icon="reload" @click="resetSearch">重置</a-button>
          </a-space>
        </a-form-item>
      </a-form>

      <a-alert v-if="queryParam.customerRelation==='portfolio'" type="info" show-icon class="tw-mb-4" message="已筛选我的看板关联客户，保留看板的客户、职责及招聘服务范围。" />
      <a-alert v-else-if="queryParam.customerId" type="info" show-icon class="tw-mb-4">
        <template slot="message">
          已定位消息关联客户，新增跟进后待办自动完成。
          <a @click="resetSearch">查看全部客户</a>
        </template>
      </a-alert>
      <no-data v-show="noData" />
      <s-table v-show="!noData" ref="table" :customRow="rowClick" size="default" rowKey="id" :columns="columns" :data="loadData">
        <span slot="status" slot-scope="text, record">
          <a-tag :color="statusColor(text)">{{ text || '未设置' }}</a-tag><pending-workflow :record="record" />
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
          <span :class="{ 'activity-stale': isStale(record.lastFollowupTime) }">
            {{ text || '暂无跟进' }}
          </span>
          <div v-if="record.lastFollowupTime" class="activity-next">
            <span>{{ record.nextFollowupPlan || '未填写下一步计划' }}</span>
            <small v-if="record.nextFollowupTime" :class="{ 'activity-overdue': isFollowupOverdue(record.nextFollowupTime) }">
              {{ isFollowupOverdue(record.nextFollowupTime) ? '已超期 · ' : '下次跟进 · ' }}{{ record.nextFollowupTime }}
            </small>
          </div>
          <div v-else class="activity-next activity-empty">尚未首次跟进</div>
        </span>
        <span slot="action" slot-scope="text, record">
          <div class="customer-row-actions">
            <a-button
              v-if="canAction('track') && record.publicPool !== '1'"
              type="primary"
              size="small"
              :icon="record.lastFollowupTime ? 'message' : 'phone'"
              @click.stop="openFollowup(record)"
            >{{ record.lastFollowupTime ? '继续跟进' : '去跟进' }}</a-button>
            <a-button
              v-if="record.lastFollowupTime && showModuleAction('opportunity', 'add')"
              type="link"
              size="small"
              icon="rise"
              @click.stop="openOpportunityForm(record)"
            >推进商机</a-button>
            <a-dropdown :trigger="['click']">
              <a-button type="link" icon="ellipsis" title="更多操作" @click.stop />
              <a-menu slot="overlay" @click="({ key }) => handleAction(key, record)">
                <a-menu-item v-if="showModuleAction('commission')" key="commission"><a-icon type="calculator" /> 业绩与提成</a-menu-item>
                <a-menu-item key="detail"><a-icon type="profile" /> 查看详情</a-menu-item>
                <a-menu-item v-if="canAction('edit')" key="edit"><a-icon type="edit" /> 修改档案</a-menu-item>
                <a-menu-item v-if="canAction('add')" key="copy"><a-icon type="copy" /> 复制新建</a-menu-item>
                <a-menu-item v-if="canAction('edit') && record.publicPool !== '1'" key="assign"><a-icon type="user-switch" /> 客户分配</a-menu-item>
                <a-menu-item v-if="record.publicPool === '1'" key="claim"><a-icon type="import" /> 领取客户</a-menu-item>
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
import RegionSelect from '/src/components/RegionSelect/index.vue'
import { claimCustomer, deleteCustomer, exportCustomers, importCustomers, listCustomers, releaseCustomer } from '/src/api/eos/crm/index.js'
import AssignForm from './modules/AssignForm.vue'
import CustomerDetail from './modules/CustomerDetail.vue'
import CustomerForm from './modules/CustomerForm.vue'
import FollowupForm from './modules/FollowupForm.vue'
import HandoverForm from './modules/HandoverForm.vue'
import BusinessForm from '/src/views/eos/business/modules/BusinessForm.vue'
import { fillCustomerTemplate } from './customerWorkbook.js'
import { loadCustomerDictionaries } from './customerDictionaries.js'

const cooperationStatuses = ['潜在客户', '初步接洽', '合作中', '重点客户', '暂停合作', '已流失']

export default {
  mixins: [
    withModuleContexts(
      { customer: crmModules.customer, commission: crmModules.commission, opportunity: crmModules.opportunity },
      {
        openCustomerForm: function (props) {
          return { module: 'customer', action: props.isUpdate ? 'edit' : 'add', label: props.isUpdate ? '修改客户档案' : props.copySourceId ? '复制新建客户' : '新建客户' }
        },
        handleDetail: { module: 'customer', action: 'view', label: '查看客户详情' },
        openFollowup: { module: 'customer', action: 'track', label: '新增跟进' },
        openOpportunityForm: { module: 'opportunity', action: 'add', label: '新增商机' },
        openAssign: { module: 'customer', action: 'edit', label: '客户分配' },
        openHandover: { module: 'customer', action: 'edit', label: '批量移交' },
        handleRelease: { module: 'customer', action: 'edit', label: '移入客户公海' },
        handleClaim: { module: 'customer', action: 'view', label: '领取客户' },
        handleDelete: { module: 'customer', action: 'remove', label: '删除客户' },
        handleExport: { module: 'customer', action: 'export', label: '导出客户' },
        importCustomerFile: { module: 'customer', action: 'add', label: '导入客户' }
      }
    )
  ],
  name: 'CrmCustomers',
  components: { IndustrySelect, RegionSelect, STable },
  created() {
    this.loadDictionaries()
  },
  data() {
    return {
      activePool: 'mine',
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
          title: '公司名称',
          dataIndex: 'name',
          align: 'left',
          customRender: (text, record) => (
            <div>
              <div class="customer-link">{text}</div>
              <div class="customer-sub">{record.serial || '无客户编号'}</div>
            </div>
          )
        },
        { title: '行业', dataIndex: 'industryLabel' },
        { title: '规模', dataIndex: 'companyScaleLabel' },
        { title: '地区', dataIndex: 'region', width: 90 },
        { title: '合作状态', dataIndex: 'cooperationStatus', width: 120, scopedSlots: { customRender: 'status' } },
        {
          title: '负责人',
          dataIndex: 'ownerUserName',
          scopedSlots: { customRender: 'owner' }
        },
        { title: '联系人', dataIndex: 'contactCount', width: 80, align: 'center' },
        {
          title: '最近跟进',
          dataIndex: 'lastFollowupTime',
          scopedSlots: { customRender: 'activity' }
        },
        {
          title: '操作',
          width: 200,
          align: 'center',
          scopedSlots: { customRender: 'action' }
        }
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
    readCustomerRoute() {
        const route=this.$route.query
        const id=route.customerId
        const customerId = Number(id)
        if(route.customerRelation==='portfolio'){
          this.activePool='mine'
          this.queryParam={customerRelation:'portfolio',ownerUserId:route.ownerUserId}
          for(const key of ['portfolioPerspective','portfolioKeyword','portfolioCustomerId','portfolioContractId','portfolioRole','portfolioRecruitmentRequired'])if(route[key]!==undefined)this.$set(this.queryParam,key,route[key])
        } else if (Number.isSafeInteger(customerId) && customerId > 0) {
          this.activePool = 'mine'
          this.queryParam = { customerId }
          if (this.$route.query.source !== 'followupReminder') this.$nextTick(() => this.handleDetail({ id: customerId }, this.$route.query.tab === 'followups' ? 'followups' : 'overview'))
        } else {
          const { customerId: ignored,customerRelation,ownerUserId,portfolioPerspective,portfolioKeyword,portfolioCustomerId,portfolioContractId,portfolioRole,portfolioRecruitmentRequired,...filters } = this.queryParam
          this.queryParam = filters
        }
        this.$nextTick(() => this.$refs.table && this.$refs.table.refresh(true))
    },
    async loadDictionaries() {
      try {
        const dictionaries = await loadCustomerDictionaries()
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
        await downloadFixedTemplate('business/customer', '客户档案导入模板')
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
                row[column.key] = source[column.label] ?? ''
              })
              return row
            })
            .filter(row => Object.values(row).some(value => String(value).trim()))
          if (!rows.length) {
            this.$message.warning('文件中没有客户档案数据')
            return
          }
          if (rows.length > 500) {
            this.$message.warning('单次最多导入 500 条，请拆分文件后重试')
            return
          }
          const result = await importCustomers(rows)
          this.$message.success(`新增 ${result.data.imported} 条，按税号更新 ${result.data.updated || 0} 条，跳过 ${result.data.skipped} 条`)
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
        const rows = response.data || []
        const template = await fetchFixedTemplate('business/customer')
        const workbook = xlsxStyle.read(await template.arrayBuffer(), { type: 'array', cellStyles: true })
        fillCustomerTemplate(xlsxStyle, workbook, excelColumns, rows)
        xlsxStyle.writeFile(workbook, `客户档案_${new Date().toISOString().slice(0, 10)}.xlsx`)
        this.$message.success(`已导出 ${rows.length} 条客户档案`)
      } catch (error) {
        this.$message.error(error.message || '客户档案导出失败')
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
      if (!this.$route.query.customerId&&!this.$route.query.customerRelation) return
      const { customerId, source,customerRelation,ownerUserId,portfolioPerspective,portfolioKeyword,portfolioCustomerId,portfolioContractId,portfolioRole,portfolioRecruitmentRequired,...query } = this.$route.query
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
          title: props.isUpdate ? '修改客户档案' : props.copySourceId ? '复制新建客户档案' : '新建客户档案',
          width: '72%',
          maskClosable: true
        },
        content: {
          template: CustomerForm,
          props,
          on: {
            ok: () => this.refresh(),
            close: () => {}
          }
        }
      })
    },
    handleDetail(record, initialTab = 'overview') {
      this.$createAntdDrawer({
        stopPropagation: true,
        drawerProps: {
          title: '客户详情',
          width: '78%',
          maskClosable: true
        },
        content: {
          template: CustomerDetail,
          props: { moduleMeta: this.moduleContexts.customer, formId: record.id, initialTab }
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
          props: { customerId: record.id, customerName: record.name, moduleMeta: this.moduleContexts.customer }
        }
      })
    },
    async openOpportunityForm(record) {
      if (!(await this.checkModuleAction({ module: 'opportunity', action: 'add', label: '新增商机' }))) return
      this.$createAntdDrawer({
        stopPropagation: true,
        drawerProps: {
          title: `新增商机 · ${record.name}`,
          width: '66%',
          maskClosable: true
        },
        content: {
          template: BusinessForm,
          props: { initialCustomer: { id: record.id, name: record.name }, moduleMeta: this.moduleContexts.opportunity },
          on: { ok: () => this.refresh(), close: () => {} }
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
      this.$refs.table.refresh(true)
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
  color: #98a2b3;
  font-size: 11px;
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
  max-width: 220px;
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
