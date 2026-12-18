<template>
  <div>
    <a-alert class="notice" type="info" show-icon message="先登记客户每月账单，再申请开票、登记回款。提成按实际确认到账及可提成服务收入核算。" />
    <div class="toolbar">
      <a-input-search v-model="query.keyword" allow-clear placeholder="搜索客户或合同" @search="search" />
      <a-select v-model="query.customerId" allow-clear show-search option-filter-prop="children" placeholder="全部客户" @change="search"><a-select-option v-for="c in customers" :key="c.id" :value="c.id">{{ c.name }}</a-select-option></a-select>
      <a-select v-model="query.contractId" allow-clear show-search option-filter-prop="children" placeholder="全部合同" @change="search"><a-select-option v-for="c in contracts" :key="c.id" :value="c.id">{{ c.code }} · {{ c.name }}</a-select-option></a-select>
      <a-select v-model="query.projectId" allow-clear show-search option-filter-prop="children" placeholder="全部项目" @change="search"><a-select-option v-for="p in projects" :key="p.id" :value="p.id">{{ p.name }}</a-select-option></a-select>
      <a-month-picker v-model="query.serviceMonth" value-format="YYYY-MM" placeholder="服务月份" @change="search" />
      <a-select v-model="query.invoiceStatus" allow-clear placeholder="全部开票状态" @change="search"><a-select-option v-for="(label, key) in invoiceLabels" :key="key" :value="key">{{ label }}</a-select-option></a-select>
      <a-select v-model="query.paymentStatus" allow-clear placeholder="全部回款状态" @change="search"><a-select-option v-for="(label, key) in paymentLabels" :key="key" :value="key">{{ label }}</a-select-option></a-select>
      <a-button icon="reload" @click="load">刷新</a-button>
      <a-button v-if="showModuleAction('finance', 'add')" type="primary" icon="plus" @click="openForm()">登记客户账单</a-button>
    </div>
    <a-table :data-source="rows" :loading="loading" :pagination="pagination" :scroll="{ x: 1600 }" row-key="id" size="small" @change="pageChanged">
      <a-table-column title="客户 / 合同 / 项目" :width="290"><template slot-scope="row"><a @click="showDetail(row)">{{ row.customerName }}</a><div class="muted">{{ row.contractName }} · {{ row.contractCode }}</div><div class="muted">{{ row.projectName || '历史合同级账单' }}</div></template></a-table-column>
      <a-table-column title="服务月份" data-index="serviceMonth" :width="110" />
      <a-table-column v-for="col in amountColumns" :key="col.key" :title="col.title" :data-index="col.key" :width="130"><template slot-scope="v">{{ money(v) }}</template></a-table-column>
      <a-table-column title="开票 / 回款" :width="160"><template slot-scope="row"><a-tag>{{ invoiceLabels[row.invoiceStatus] }}</a-tag><a-tag>{{ paymentLabels[row.paymentStatus] }}</a-tag><span v-if="row.status === 'void'">已作废</span></template></a-table-column>
      <a-table-column title="账单附件" :width="120"><template slot-scope="row"><a v-if="filesOf(row.statementAttachment).length" @click="showDetail(row)">查看附件</a><span v-else>—</span></template></a-table-column>
      <a-table-column title="操作" fixed="right" :width="215"><template slot-scope="row"><div class="row-actions">
        <a @click="showDetail(row)">详情</a><a v-if="showModuleAction('finance','export')" @click="exportStatement(row)">导出结算单</a>
        <a v-if="row.canEdit && showModuleAction('finance', 'edit')" @click="openForm(row)">修改</a>
        <a v-if="row.canInvoice && showModuleAction('finance', 'add') && showModuleAction('invoice')" @click="openInvoice(row)">申请开票</a>
        <a v-else-if="row.hasInvoice && showModuleAction('invoice')" @click="openInvoice(row)">查看开票</a>
        <a v-if="row.canReceipt && showModuleAction('finance', 'add') && showModuleAction('receipt')" @click="openReceipt(row)">登记回款</a>
        <a v-else-if="row.hasReceipt && showModuleAction('receipt')" @click="openReceipt(row)">查看回款</a>
        <a v-if="row.canVoid && showModuleAction('finance', 'void')" @click="voidRow(row)">作废</a>
      </div></template></a-table-column>
    </a-table>
    <a-modal :visible="visible" :title="form.id ? '修改客户账单' : '登记月结客户账单'" width="720px" :confirm-loading="saving" :mask-closable="!saving" :closable="!saving" @cancel="closeForm" @ok="save">
      <a-form-model v-if="visible" ref="form" :model="form" :rules="rules" :label-col="{ span: 6 }" :wrapper-col="{ span: 16 }">
        <a-form-model-item label="服务合同" prop="contractId"><a-select v-model="form.contractId" :disabled="!!form.id" show-search option-filter-prop="children" placeholder="选择已生效的月结合同" @change="contractChanged"><a-select-option v-for="c in contracts" :key="c.id" :value="c.id">{{ c.customerName }} · {{ c.code }} · {{ c.name }}</a-select-option></a-select></a-form-model-item>
        <a-form-model-item v-if="!legacyBill" label="项目" prop="projectId"><a-select v-model="form.projectId" :disabled="!!form.id" show-search option-filter-prop="children" placeholder="选择本次提供服务的项目"><a-select-option v-for="p in projectsForContract" :key="p.id" :value="p.id">{{ p.name }}</a-select-option></a-select><div class="muted">一个项目每个服务月份建立一份结算单；同一合同的其他项目可独立结算。</div></a-form-model-item>
        <a-form-model-item label="服务月份" prop="serviceMonth"><a-month-picker v-model="form.serviceMonth" :disabled="!!form.id" value-format="YYYY-MM" placeholder="通常选择上月，也可选本月" class="full" /></a-form-model-item>
        <a-alert v-if="selectedContract" class="notice" type="info" show-icon :message="`合同模板：${templateName}；发票约定：${serviceConfig.invoiceType === 'ordinary' ? '普通发票' : '专用发票'}／${serviceConfig.taxMethod === 'difference' ? '差额计税' : serviceConfig.taxMethod === 'exempt' ? '免税／其他' : '一般计税'}。请以合同生效版本和客户确认账单为准。`" />
        <a-form-model-item v-if="legacyBill" label="历史账单金额（元）"><a-input-number v-model="form.amount" :min="0.01" :precision="2" class="full" /></a-form-model-item>
        <a-form-model-item v-if="legacyBill" label="历史可提成服务收入"><a-input-number v-model="form.commissionableAmount" :min="0" :max="form.amount" :precision="2" class="full" /></a-form-model-item>
        <a-form-model-item v-if="!legacyBill" label="本期结算明细" required>
          <p class="muted">{{ schema.hint }}</p><a-space class="tw-mb-2"><a-button icon="download" @click="downloadTemplate">下载明细模板</a-button><a-upload :before-upload="importLines" :show-upload-list="false" accept=".xlsx,.xls"><a-button icon="upload">导入结算明细</a-button></a-upload></a-space>
          <a-table :data-source="form.settlementDetails.lines" :pagination="false" :scroll="{ x: template === 'payroll_service_fee_percentage' ? 780 : 900 }" row-key="key" size="small" bordered>
            <a-table-column v-if="template !== 'unit_price_quantity'" title="人员／项目" :width="160"><template slot-scope="r"><a-input v-model="r.name" placeholder="姓名或费用项目" /></template></a-table-column>
            <a-table-column v-if="template === 'payroll_service_fee_percentage'" title="身份证号（可选）" :width="175"><template slot-scope="r"><a-input v-model="r.idNo" /></template></a-table-column>
            <a-table-column v-if="template === 'payroll_service_fee_percentage'" title="服务费计算基数（元）" :width="170"><template slot-scope="r"><a-input-number v-model="r.baseAmount" :min="0" :precision="2" class="full" /></template></a-table-column>
            <a-table-column v-if="template === 'payroll_service_fee_percentage'" title="本期代付金额（元）" :width="165"><template slot-scope="r"><a-input-number v-model="r.payableAmount" :min="0" :precision="2" class="full" /></template></a-table-column>
            <a-table-column v-if="template === 'payroll_service_fee_percentage'" title="其他直接成本（元）" :width="165"><template slot-scope="r"><a-input-number v-model="r.actualCost" :min="0" :precision="2" class="full" /></template></a-table-column>
            <a-table-column v-if="template === 'unit_price_quantity'" title="岗位／地区" :width="160"><template slot-scope="r"><a-input v-model="r.name" /></template></a-table-column>
            <a-table-column v-if="template === 'unit_price_quantity'" title="计量单位" :width="120"><template slot-scope="r"><a-select v-model="r.unit"><a-select-option value="hour">小时</a-select-option><a-select-option value="day">人天</a-select-option><a-select-option value="person_month">人月</a-select-option><a-select-option value="piece">次／件</a-select-option></a-select></template></a-table-column>
            <a-table-column v-if="template === 'unit_price_quantity'" title="实际工作量" :width="130"><template slot-scope="r"><a-input-number v-model="r.quantity" :min="0" :precision="2" class="full" /></template></a-table-column>
            <a-table-column v-if="template === 'unit_price_quantity'" title="客户结算单价（元）" :width="165"><template slot-scope="r"><a-input-number v-model="r.unitPrice" :min="0" :precision="2" class="full" /></template></a-table-column>
            <a-table-column v-if="template !== 'payroll_service_fee_percentage'" title="代付／工资部分（元）" :width="170"><template slot-scope="r"><a-input-number v-model="r.passThroughAmount" :min="0" :precision="2" class="full" /></template></a-table-column>
            <a-table-column v-if="template !== 'payroll_service_fee_percentage'" title="其他直接成本（元）" :width="165"><template slot-scope="r"><a-input-number v-model="r.directCostAmount" :min="0" :precision="2" class="full" /></template></a-table-column>
            <a-table-column v-if="template === 'person_acceptance_amount'" title="客户确认金额（元）" :width="160"><template slot-scope="r"><a-input-number v-model="r.amount" :min="0" :precision="2" class="full" /></template></a-table-column>
            <a-table-column title="操作" :width="65"><template slot-scope="r"><a @click="removeLine(r.key)">移除</a></template></a-table-column>
          </a-table>
          <a-button class="tw-mt-2" icon="plus" @click="addLine">添加明细</a-button>
        </a-form-model-item>
        <a-form-model-item v-if="!legacyBill" label="可提成服务收入"><a-input-number v-model="form.commissionableAmount" :min="0" :max="calculation.serviceFeeAmount" :precision="2" class="full" /><div class="muted">请按合同提成口径核对，不能把代发工资或客户包干总额直接当作提成基数。默认0，未核对前不计提成。</div></a-form-model-item>
        <a-form-model-item v-if="!legacyBill" label="其他加收金额（元）"><a-input-number v-model="form.settlementDetails.additionalAmount" :min="0" :precision="2" class="full" /></a-form-model-item>
        <a-form-model-item v-if="!legacyBill" label="本期预计税费（元）"><a-input-number v-model="form.settlementDetails.taxAmount" :min="0" :precision="2" class="full" /><div class="muted">按财务核定口径填入，用于毛利测算；差额计税不自动套用固定税率。</div></a-form-model-item>
        <a-form-model-item v-if="!legacyBill" label="其他直接成本（元）"><a-input-number v-model="form.settlementDetails.additionalCost" :min="0" :precision="2" class="full" /></a-form-model-item>
        <a-descriptions v-if="!legacyBill" bordered size="small" :column="2"><a-descriptions-item label="预计服务费／差价">{{ money(calculation.serviceFeeAmount) }}</a-descriptions-item><a-descriptions-item label="预计开票金额">{{ money(calculation.amount) }}</a-descriptions-item><a-descriptions-item label="预计直接成本">{{ money(calculation.directCostAmount) }}</a-descriptions-item><a-descriptions-item label="预计项目毛利">{{ money(calculation.grossMargin) }}</a-descriptions-item></a-descriptions>
        <p class="muted">测算结果为合同规则下的预估；服务费提成基数按已确认实际回款及合同约定折算。上传客户确认的原始结算单后再保存。修改尚未关联财务记录的账单时，会按当前合同生效版本重新计算，请再次核对费率。</p>
        <a-form-model-item label="预计付款日" prop="dueDate"><a-date-picker v-model="form.dueDate" value-format="YYYY-MM-DD" class="full" /></a-form-model-item>
        <a-form-model-item label="客户账单" required><a-upload :action="uploadUrl" :headers="uploadHeaders" :file-list="files" @change="onUpload"><a-button icon="upload">上传账单</a-button></a-upload></a-form-model-item>
        <a-form-model-item label="账单核对说明"><a-textarea v-model="form.statementSummary" :rows="3" :max-length="1000" /></a-form-model-item>
      </a-form-model>
      <template slot="footer"><a-button :disabled="saving" @click="closeForm">{{ continueInvoice ? '返回开票申请' : '取消' }}</a-button><a-button type="primary" :loading="saving" @click="save">{{ continueInvoice ? '登记账单并继续开票' : '保存账单' }}</a-button></template>
    </a-modal>
    <a-modal :visible="!!detail" title="客户账单详情" :footer="null" width="850px" @cancel="detail = null"><template v-if="detail">
      <a-descriptions bordered :column="2" size="small"><a-descriptions-item label="项目">{{ detail.projectName || '历史合同级账单' }}</a-descriptions-item><a-descriptions-item label="预计服务费／差价">{{ money(detail.serviceFeeAmount) }}</a-descriptions-item><a-descriptions-item label="预计直接成本">{{ money(detail.directCostAmount) }}</a-descriptions-item><a-descriptions-item label="预计项目毛利">{{ money(detail.grossMargin) }}</a-descriptions-item><a-descriptions-item label="客户">{{ detail.customerName }}</a-descriptions-item><a-descriptions-item label="合同">{{ detail.contractName }}</a-descriptions-item><a-descriptions-item label="服务月份">{{ detail.serviceMonth }}</a-descriptions-item><a-descriptions-item label="状态">{{ detail.status === 'void' ? '已作废' : '有效' }}</a-descriptions-item><a-descriptions-item v-for="col in amountColumns" :key="col.key" :label="col.title">{{ money(detail[col.key]) }}</a-descriptions-item><a-descriptions-item label="预计付款日">{{ detail.dueDate }}</a-descriptions-item><a-descriptions-item label="核对说明">{{ detail.statementSummary || '—' }}</a-descriptions-item></a-descriptions>
      <p class="notice"><a v-for="file in filesOf(detail.statementAttachment)" :key="file.url" :href="file.url" target="_blank" rel="noopener noreferrer" class="attachment">{{ file.name }}</a></p>
      <a-alert v-if="detail.blockedReason" type="info" show-icon :message="detail.blockedReason" />
      <h4 class="notice">操作记录</h4><a-timeline><a-timeline-item v-for="event in detail.history || []" :key="event.id"><strong>{{ event.action }}</strong> · {{ event.createBy }} · {{ time(event.createTime) }}<p>{{ historySummary(event) }}</p></a-timeline-item></a-timeline>
    </template></a-modal>
  </div>
</template>
<script>
import storage from 'store'
import { ACCESS_TOKEN } from '/src/store/mutation-types.js'
import { withModuleContexts } from '/src/utils/moduleContext.js'
import { listMonthlyStatements, getMonthlyStatement, listFinanceOptions, createMonthlySettlement, updateMonthlyStatement, voidMonthlyStatement } from '/src/api/eos/crm/finance.js'
import { today } from '../contract/shared.js'
import { financeFiles, financeMoney, financeTime } from './history.js'
import { previousServiceMonth } from './statement.js'
import { calculateSettlement, settlementTemplateSchemas, newSettlementLine, readSettlementRows } from './settlementTemplates.js'
import { downloadFixedTemplate } from '/src/api/system/templates.js'
import * as XLSX from 'xlsx'
import { saveAs } from 'file-saver'

export default {
  name: 'FinanceStatements', financeWorkspace: 'statements',
  mixins: [withModuleContexts({ finance: { component: 'eos/crm/finance/index', label: '财务与回款管理' }, invoice: { component: 'eos/crm/finance/invoice', label: '开票管理' }, receipt: { component: 'eos/crm/finance/receipt', label: '回款登记' } }, {
    openForm(row) { return { module: 'finance', action: row?.id ? 'edit' : 'add', label: '维护客户账单' } },
    save() { return { module: 'finance', action: this.form.id ? 'edit' : 'add', label: '保存客户账单' } },
    voidRow: { module: 'finance', action: 'void', label: '作废客户账单' }
  })],
  data: () => ({ rows: [], total: 0, pageNum: 1, pageSize: 20, loading: false, saving: false, visible: false, detail: null, contracts: [], projects: [], customers: [], files: [], options: {}, form: {}, continueInvoice: false, openingRoute: false,
    query: { keyword: '', customerId: undefined, contractId: undefined, projectId: undefined, serviceMonth: undefined, invoiceStatus: undefined, paymentStatus: undefined },
    amountColumns: [{ key: 'amount', title: '账单金额' }, { key: 'commissionableAmount', title: '可提成服务收入' }, { key: 'invoicedAmount', title: '已开票' }, { key: 'netReceivedAmount', title: '净回款' }, { key: 'outstandingAmount', title: '未收金额' }],
    invoiceLabels: { unbilled: '未开票', pending: '开票处理中', partial: '部分开票', billed: '已开票', void: '已作废' }, paymentLabels: { unpaid: '未回款', partial: '部分回款', overdue: '逾期未收齐', paid: '已收齐', void: '已作废' },
    rules: { contractId: [{ required: true, message: '请选择月结合同' }], projectId: [{ required: true, message: '请选择本次服务对应的项目' }], serviceMonth: [{ required: true, message: '请选择服务月份' }], dueDate: [{ required: true, message: '请选择预计付款日' }] }
  }),
  computed: {
    pagination() { return { current: this.pageNum, pageSize: this.pageSize, total: this.total, showSizeChanger: true, showTotal: n => '共 ' + n + ' 份账单' } }, uploadUrl() { return import.meta.env.VITE_APP_BASE_API + '/common/upload' }, uploadHeaders() { return { Authorization: 'Bearer ' + storage.get(ACCESS_TOKEN) } },
    selectedContract() { return this.contracts.find(c => String(c.id) === String(this.form.contractId)) },
    serviceConfig() { const v=this.selectedContract?.serviceConfig; if(typeof v==='string') { try{return JSON.parse(v)}catch(_){return {}} } return v || {} },
    template() { return this.form.settlementTemplate || this.selectedContract?.settlementTemplate || 'payroll_service_fee_percentage' },
    templateName() { return (this.options?.settlementTemplates || []).find(t=>t.code===this.template)?.name || this.template },
    projectsForContract() { return this.projects.filter(p=>String(p.contractId)===String(this.form.contractId)) },
    legacyBill() { return !!this.form.id && !Number(this.form.projectId) },
    calculation() { return calculateSettlement(this.template,this.form.settlementDetails || {},this.serviceConfig) },
    schema() { return settlementTemplateSchemas[this.template] || settlementTemplateSchemas.payroll_service_fee_percentage }

  },
  watch: { '$route.query'() { this.readRoute() } },
  async mounted() { await this.loadOptions(); await this.load(); await this.readRoute() },
  methods: {
    money: financeMoney, filesOf: financeFiles, time: financeTime,
    async loadOptions() { const response = await listFinanceOptions(); this.contracts = response.data?.contracts || []; this.projects=response.data?.projects || []; this.customers = response.data?.customers || [];this.options=response.data || {} },
    async load() { this.loading = true; try { const response = await listMonthlyStatements({ ...this.query, pageNum: this.pageNum, pageSize: this.pageSize }); this.rows = response.data?.rows || []; this.total = response.data?.total || 0 } finally { this.loading = false } },
    search() { this.pageNum = 1; this.load() }, pageChanged(p) { this.pageNum = p.current; this.pageSize = p.pageSize; this.load() },
    async readRoute() {
      if (this.$route?.query.create !== '1' || this.openingRoute) return
      this.openingRoute = true
      try {
        await this.openForm()
        if (!this.visible) return
        const { contractId, serviceMonth, from } = this.$route.query
        if (this.contracts.some(c => String(c.id) === contractId)) this.form.contractId = Number(contractId)
        if (this.projects.some(p=>String(p.id)===String(this.$route.query.projectId))) this.form.projectId=Number(this.$route.query.projectId)
        if (typeof serviceMonth === 'string' && /^\d{4}-(0[1-9]|1[0-2])$/.test(serviceMonth)) this.form.serviceMonth = serviceMonth
        this.continueInvoice = from === 'invoice'
        const query = { ...this.$route.query }; delete query.create
        await this.$router.replace({ path: this.$route.path, query })
      } finally { this.openingRoute = false }
    },
    async openForm(row) {
      await this.loadOptions()
      const data = row?.id ? (await getMonthlyStatement(row.id)).data : null
      if (data && !data.canEdit) return this.$message.warning(data.blockedReason || '当前账单不能修改')
      const originalDetails=data?.settlementDetailsJson;let details={lines:[this.newLine()],additionalAmount:0,additionalCost:0,taxAmount:0};if(originalDetails){try{const parsed=JSON.parse(originalDetails);details={...details,...parsed,lines:parsed.lines?.length?parsed.lines:[this.newLine()]}}catch(_){}}
      this.form = data ? { ...data, settlementDetails: details } : { contractId: undefined,projectId:undefined, settlementTemplate:undefined,serviceMonth: previousServiceMonth(), amount: undefined, commissionableAmount: 0, dueDate: today(), statementSummary: '',settlementDetails:details }
      if(data?.projectId)this.form.projectId=data.projectId
      this.files = this.filesOf(data?.statementAttachment).map((f, i) => ({ uid: 'saved-' + i, name: f.name, fileName: f.url, url: f.url, status: 'done' }))
      this.continueInvoice = false; this.visible = true
      this.$nextTick(() => this.$refs.form?.clearValidate())
    },
    newLine: newSettlementLine,
    addLine() { this.form.settlementDetails.lines.push(this.newLine()) },
    removeLine(key) { this.form.settlementDetails.lines=this.form.settlementDetails.lines.filter(r=>r.key!==key);if(!this.form.settlementDetails.lines.length)this.addLine() },
    contractChanged() { this.form.projectId=undefined;this.form.settlementTemplate=this.selectedContract?.settlementTemplate },
    async closeForm() { if (this.saving) return; this.visible = false; if (this.continueInvoice) await this.$router.push({ path: '/finance/invoice', query: { create: '1', contractId: String(this.form.contractId || ''), projectId:String(this.form.projectId||0),serviceMonth: this.form.serviceMonth, resume: '1' } }) },
    onUpload(info) { this.files = info.fileList; if (info.file.status === 'done' && info.file.response?.code !== 200) { this.files = this.files.filter(f => f.uid !== info.file.uid); this.$message.error(info.file.response?.msg || '上传失败') } else if (info.file.status === 'error') this.$message.error('账单上传失败') },
    async save() {
      if (this.saving || !(await new Promise(resolve => this.$refs.form.validate(resolve)))) return
      if (!this.files.length || this.files.some(f => f.status !== 'done' || !(f.response?.fileName || f.fileName))) return this.$message.warning('请上传客户账单并等待上传完成')
      this.saving = true
      try {
        const data = { contractId: this.form.contractId,projectId:this.form.projectId, serviceMonth: this.form.serviceMonth, settlementTemplate:this.template,...(!this.legacyBill?{settlementDetails:this.form.settlementDetails}:{}),amount:this.legacyBill?this.form.amount:this.calculation.amount,commissionableAmount:this.form.commissionableAmount||0,dueDate: this.form.dueDate,statementSummary: this.form.statementSummary,invoiceType:this.serviceConfig.invoiceType||'special',taxMethod:this.serviceConfig.taxMethod||'general', revision: this.form.revision, statementAttachment: JSON.stringify(this.files.map(f => ({ name: f.name, fileName: f.response?.fileName || f.fileName, url: f.response?.url || f.url }))) }
        const response = this.form.id ? await updateMonthlyStatement(this.form.id, data) : await createMonthlySettlement(data)
        this.visible = false; this.$message.success('客户账单已保存'); this.$emit('changed')
        if (this.continueInvoice) await this.$router.push({ path: '/finance/invoice', query: { create: '1', sourceKey: response.data.sourceKey, resume: '1' } })
        else await this.load()
      } finally { this.saving = false }
    },
    async downloadTemplate() { await downloadFixedTemplate('finance/'+this.template,this.schema.name+'明细模板') },
    async importLines(file) {
      try { const workbook=XLSX.read(await file.arrayBuffer(),{type:'array'});const rows=XLSX.utils.sheet_to_json(workbook.Sheets[workbook.SheetNames[0]],{defval:''});const lines=readSettlementRows(rows,this.template);if(!lines.length)throw new Error('明细为空，请填写模板后重新导入');if(lines.length>2000)throw new Error('一次最多导入2000条明细');this.form.settlementDetails.lines=lines;this.$message.success('已导入 '+lines.length+' 条明细，请核对计算结果') } catch(error) {this.$message.error(error.message||'导入失败')} return false
    },
    async exportStatement(row) {
      if(!(await this.checkModuleAction({module:'finance',action:'export',label:'导出项目结算单'})))return
      const detail=(await getMonthlyStatement(row.id)).data;let details={};try{details=JSON.parse(detail.settlementDetailsJson||'{}')}catch(_){}
      const schema=settlementTemplateSchemas[detail.settlementTemplate]||settlementTemplateSchemas.person_acceptance_amount
      const rows=(details.lines||[]).map(line=>Object.fromEntries(schema.fields.map(([key,label])=>[label,line[key]??''])))
      const book=XLSX.utils.book_new();const summary=[['客户',detail.customerName],['合同',detail.contractName],['项目',detail.projectName||'历史合同级账单'],['服务月份',detail.serviceMonth],['账单金额',detail.amount],['预计服务费／差价',detail.serviceFeeAmount],['预计直接成本',detail.directCostAmount],['预计项目毛利',detail.grossMargin],['可提成服务收入',detail.commissionableAmount],['预计付款日',detail.dueDate],['说明',detail.statementSummary||'']]
      XLSX.utils.book_append_sheet(book,XLSX.utils.aoa_to_sheet(summary),'结算汇总');XLSX.utils.book_append_sheet(book,XLSX.utils.json_to_sheet(rows),'结算明细');saveAs(new Blob([XLSX.write(book,{bookType:'xlsx',type:'array'})]),(detail.projectName||detail.contractName)+'-'+detail.serviceMonth+'结算单.xlsx')
    },
    async showDetail(row) { this.detail = (await getMonthlyStatement(row.id)).data },
    async openInvoice(row) { if (await this.checkModuleAction({ module: 'invoice', label: '办理开票' })) await this.$router.push({ path: '/finance/invoice', query: row.canInvoice ? { create: '1', sourceKey: row.sourceKey } : { review: '1', contractId: String(row.contractId), termKey: row.termKey } }) },
    async openReceipt(row) { if (await this.checkModuleAction({ module: 'receipt', label: '办理回款' })) await this.$router.push({ path: '/finance/receipt', query: row.canReceipt ? { create: '1', sourceKey: row.sourceKey } : { review: '1', contractId: String(row.contractId), termKey: row.termKey } }) },
    voidRow(row) { this.$antdconfirm({ title: '确认作废该客户账单？', content: '作废后不再计入应收，也不能用于开票或回款；历史记录会保留。', onOk: async () => { await voidMonthlyStatement(row.id, { revision: row.revision }); this.$message.success('账单已作废'); await this.load(); this.$emit('changed') } }) },
    historySummary(event) { try { const data = JSON.parse(event.content || '{}'); const row = data.after || data; return row.amount != null ? '账单金额 ' + this.money(row.amount) + ' 元；可提成服务收入 ' + this.money(row.commissionableAmount || 0) + ' 元' : '' } catch (_) { return '' } }
  }
}
</script>
<style scoped>
.toolbar { display: flex; flex-wrap: wrap; gap: 12px; margin: 18px 0; }
.toolbar .ant-input-search { width: 230px; }
.toolbar .ant-select, .toolbar .ant-calendar-picker { width: 170px; }
.toolbar > .ant-btn-primary { margin-left: auto; }
.notice { margin: 16px 0; }
.muted { color: #8590a2; font-size: 12px; }
.row-actions { display: flex; flex-wrap: wrap; gap: 10px; }
.attachment { display: inline-block; margin: 0 16px 8px 0; }
.full { width: 100%; }
</style>
