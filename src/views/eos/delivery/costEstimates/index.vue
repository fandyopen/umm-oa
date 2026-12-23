<template>
  <page-header-wrapper :breadcrumb="$store.getters.breadcrumb">
    <a-card :bordered="false" class="project-estimates">
      <div class="page-heading"><div><h2>项目费用测算</h2><p>按项目和月份比较收费方案，测算开票金额、项目成本与预计毛利。</p></div><a-space><a-button :loading="loading" icon="reload" @click="reload">刷新</a-button><a-button v-if="rights.canAdd" type="primary" icon="plus" @click="create()">新建测算方案</a-button></a-space></div>
      <a-alert class="notice" type="info" show-icon message="测算方案独立保存，实际开票、工资、成本及提成仍以财务核定的正式单据为准。" />
      <div class="filters">
        <a-input-search v-model="query.keyword" placeholder="方案 / 项目 / 客户名称" allow-clear @search="search" />
        <a-select v-model="query.projectId" placeholder="全部项目" show-search option-filter-prop="children" allow-clear @change="search"><a-select-option v-for="p in projects" :key="p.id" :value="p.id">{{ p.name }} · {{ p.code }}（{{ lifecycleLabels[p.lifecycleStatus] || '未设置状态' }}）</a-select-option></a-select>
        <a-select v-model="query.projectStatus" allow-clear placeholder="全部项目状态" @change="search"><a-select-option v-for="(label,state) in lifecycleLabels" :key="state" :value="state">{{ label }}</a-select-option></a-select>
        <a-month-picker v-model="query.serviceMonth" value-format="YYYY-MM" placeholder="测算月份" @change="search" />
        <a-button @click="reset">重置</a-button><a-button :disabled="selected.length < 2" @click="compareVisible = true">对比方案（{{ selected.length }}）</a-button>
      </div>
      <div class="table-wrap" :class="{'with-profit':rights.canViewProfit}"><a-table :columns="columns" :data-source="rows" row-key="id" :loading="loading" :pagination="pagination" :row-selection="{ selectedRowKeys: selected, onChange: selectRows }" @change="changePage">
        <template slot="name" slot-scope="_, row"><a @click="open(row, true)">{{ row.name }}</a><small>{{ row.projectName }} · {{ row.customerName }}</small></template>
        <template slot="month" slot-scope="_,row"><div>{{ row.serviceMonth }}</div><a-tag v-if="row.outsideServicePeriod" color="orange">超出服务期</a-tag><small>{{ lifecycleLabels[row.lifecycleStatus] || '未设置状态' }}</small></template>
        <template slot="money" slot-scope="value"><span :class="{ loss: Number(value) < 0 }">{{ money(value) }}</span></template>
        <template slot="profit" slot-scope="_, row"><strong :class="{ loss: Number(row.grossMargin) < 0 }">{{ money(row.grossMargin) }}</strong><small>{{ percent(row.grossMarginRate) }}</small></template>
        <template slot="status" slot-scope="value"><a-tag :color="value === '成本待补充' ? 'orange' : 'cyan'">{{ value }}</a-tag></template>
        <template slot="time" slot-scope="value">{{ time(value) }}</template>
        <template slot="action" slot-scope="_, row"><div class="actions"><a @click="open(row, true)">详情</a><a v-if="rights.canEdit" @click="open(row)">修改</a><a v-if="rights.canAdd" @click="copy(row)">复制方案</a><a-popconfirm v-if="rights.canRemove" title="确定删除这个测算方案吗？" @confirm="remove(row)"><a class="loss">删除</a></a-popconfirm></div></template>
      </a-table></div>
      <a-alert v-if="!rights.canViewProfit" class="notice" type="info" show-icon message="当前角色可查看收费测算；成本与毛利需在角色权限中单独授权。" />
    </a-card>
    <a-drawer :visible="visible" :title="readOnly ? '测算方案详情' : form.id ? '修改测算方案' : '新建测算方案'" width="min(1180px, 96vw)" :mask-closable="false" :body-style="{ paddingBottom: '86px' }" @close="close">
      <a-spin :spinning="detailLoading || saving">
        <a-form-model v-if="visible && snapshot" layout="vertical">
          <a-alert v-if="configChanged" class="notice" type="warning" show-icon message="项目配置已更新。本方案保留保存时的配置，可点击“重新带入项目配置”后核对。" />
          <a-alert v-if="sourceChanged" class="notice" type="warning" show-icon message="工资来源已更新、已作废或不再可用；已保存方案未被覆盖，请重新带入并核对成本。" />
          <div class="form-grid">
            <a-form-model-item label="所属项目" required><a-select :value="form.projectId" :disabled="readOnly || !!form.id" show-search option-filter-prop="children" placeholder="选择项目" @change="changeProject"><a-select-option v-for="p in formProjects" :key="p.id" :value="p.id">{{ p.name }} · {{ p.code }}（{{ lifecycleLabels[p.lifecycleStatus] || '未设置状态' }}）</a-select-option></a-select></a-form-model-item>
            <a-form-model-item label="测算月份" required><a-month-picker v-model="form.serviceMonth" value-format="YYYY-MM" :disabled="readOnly" @change="monthChanged" /></a-form-model-item>
            <a-form-model-item label="方案名称（选填，留空自动命名）"><a-input v-model="form.name" :disabled="readOnly" :max-length="120" placeholder="例如：现有报价 / 调整人数后" /></a-form-model-item>
          </div>
          <template v-if="form.projectId">
            <div class="project-context"><div><b>{{ snapshot.customerName }}</b><span>合同：{{ snapshot.contractName }}</span><span>项目负责人：{{ snapshot.managerName || '未指定' }}</span><span>项目服务期：{{ snapshot.projectStartDate || '未记录' }} ～ {{ snapshot.projectEndDate || '未记录' }}</span><span>项目状态：{{ lifecycleLabels[snapshot.lifecycleStatus] || '未记录' }}</span></div><div><a-tag v-for="service in activeServices" :key="service">{{ service }}</a-tag><a-button v-if="!readOnly && (!form.id || rights.canViewProfit)" type="link" size="small" @click="refreshProject">重新带入项目配置</a-button></div></div>
            <a-alert v-if="periodInfo.outside" class="notice" type="warning" show-icon message="测算月份超出当前方案记录的项目服务期，将标为“超出服务期测算”，可用于续约预估，不影响正式项目期限。" />
            <a-divider orientation="left">客户收费测算</a-divider>
            <a-form-model-item label="开票金额录入方式"><a-radio-group v-model="input.invoiceMode" :disabled="readOnly"><a-radio-button value="manual">直接填写总额</a-radio-button><a-radio-button value="detail">按明细计算</a-radio-button></a-radio-group></a-form-model-item>
            <a-form-model-item v-if="input.invoiceMode === 'manual'" label="预计开票金额（含税，元）" required><a-input-number v-model="input.invoiceAmount" v-bind="numberProps" placeholder="填写预计向客户开票的总金额" class="invoice-input" /><p class="hint">填写完整总额，工资、保险及其他费用无需再次叠加。</p></a-form-model-item>
            <template v-else>
              <div class="form-grid">
                <a-form-model-item label="本方案服务费规则"><a-select v-model="input.serviceFeeRule" allow-clear :disabled="readOnly" @change="pricingRuleChanged" placeholder="未选规则时直接填写费用金额"><a-select-option v-if="input.serviceFeeRule && !rules.some(r => r.dictValue === input.serviceFeeRule)" :value="input.serviceFeeRule">{{ snapshot.serviceFeeRuleLabel || input.serviceFeeRule }}（历史规则）</a-select-option><a-select-option v-for="r in rules" :key="r.dictValue" :value="r.dictValue">{{ r.dictLabel }}</a-select-option></a-select></a-form-model-item>
                <a-form-model-item v-if="rule && rule.management" label="管理费计量单位" required><a-select v-model="input.managementFeeUnit" :disabled="readOnly" placeholder="选择计量单位"><a-select-option v-if="input.managementFeeUnit && !units.some(u => u.dictValue === input.managementFeeUnit)" :value="input.managementFeeUnit">{{ snapshot.managementFeeUnitLabel || input.managementFeeUnit }}（历史单位）</a-select-option><a-select-option v-for="u in units" :key="u.dictValue" :value="u.dictValue">{{ u.dictLabel }}</a-select-option></a-select></a-form-model-item>
                <a-form-model-item v-if="rule && rule.percentage" label="服务费比例（%）"><a-input-number v-model="input.serviceFeePercent" v-bind="numberProps" :max="100" /></a-form-model-item>
              </div>
              <a-form-model-item v-if="canBundle" label="本方案客户报价口径"><a-radio-group v-model="input.pricingMode" :disabled="readOnly"><a-radio value="separate">服务费另收，代付费用另加</a-radio><a-radio value="bundled">综合含税报价，已包含代付费用</a-radio></a-radio-group></a-form-model-item>
              <a-alert v-if="!canBundle && input.pricingMode==='bundled'" class="notice" type="warning" show-icon message="历史方案使用了当前规则不支持的综合报价。原记录金额保留；修改或复制时需确认改为费用另加。"><template v-if="!readOnly" slot="description"><a @click="pricingRuleChanged">改为费用另加</a></template></a-alert>
              <p v-if="snapshot.positionsSource" class="hint">岗位来源：{{ snapshot.positionsSource }}。只带入岗位资料，计费数量和金额需按本期核对。</p>
              <p class="hint">数量填写本期汇总人月、人天、工时或人次，不再乘人数。修改本方案规则不会更改项目约定。</p>
              <div class="fee-lines">
                <div v-for="(line, index) in input.lines" :key="index" class="fee-line">
                  <div class="line-title"><strong>收费明细 {{ index + 1 }}<small v-if="line.referenceHeadcount!=null">参考人数：{{ line.referenceHeadcount }} 人{{ line.location ? ' · ' + line.location : '' }}；不等于本期计费工作量</small></strong><a-button v-if="!readOnly" type="link" @click="input.lines.splice(index, 1)">移除</a-button></div>
                  <div class="line-grid">
                    <a-form-model-item label="岗位 / 费用项目"><a-input v-model="line.name" :disabled="readOnly" :max-length="120" /></a-form-model-item>
                    <template v-if="rule && rule.management"><a-form-model-item :label="quantityLabel"><a-input-number v-model="line.quantity" v-bind="numberProps" /></a-form-model-item><a-form-model-item :label="input.pricingMode === 'bundled' ? '综合含税单价（元）' : '管理费单价（元）'"><a-input-number v-model="line.unitPrice" v-bind="numberProps" /></a-form-model-item></template>
                    <a-form-model-item v-if="rule && rule.percentage" label="比例计费基数（元）"><a-input-number v-model="line.baseAmount" v-bind="numberProps" /></a-form-model-item>
                    <a-form-model-item v-if="!rule || rule.fixed" label="费用金额（元）"><a-input-number v-model="line.fixedFeeAmount" v-bind="numberProps" /></a-form-model-item>
                    <a-form-model-item label="本行计算金额（元）"><strong class="line-amount">{{ lineAmount(line) }}</strong></a-form-model-item>
                  </div>
                  <a-input v-model="line.remark" :disabled="readOnly" placeholder="备注说明（选填）" :max-length="500" />
                </div>
                <a-button v-if="!readOnly" icon="plus" :disabled="input.lines.length >= 200" @click="addLine">添加收费明细</a-button>
              </div>
              <a-alert v-if="input.pricingMode === 'bundled'" class="notice" type="info" show-icon message="工资、保险等代付金额已包含在上面的综合报价中，下方代付拆分仅供核对，不会再次加到开票金额。" />
              <div class="form-grid">
                <a-form-model-item v-for="charge in chargeFields" :key="charge.key" :label="charge.label + '（元）'"><a-input-number v-model="input[charge.key]" v-bind="numberProps" /></a-form-model-item>
                <a-form-model-item label="客户其他费用（元）"><a-input-number v-model="input.additionalChargeAmount" v-bind="numberProps" /></a-form-model-item>
              </div>
              <p class="hint">{{ input.pricingMode === 'bundled' ? '预计开票金额＝综合报价明细合计＋客户其他费用。' : '预计开票金额＝服务费明细合计＋已选服务的代付金额＋客户其他费用。' }}</p>
            </template>
            <template v-if="rights.canViewProfit">
              <a-divider orientation="left">项目成本测算</a-divider>
              <div class="cost-source"><span>成本可手动填写，或带入本项目本月工资资料后调整。</span><a-button v-if="config.payrollService && !readOnly" :disabled="!form.serviceMonth" :loading="sourceLoading" @click="importPayroll">带入本月工资资料</a-button></div>
              <p v-if="input.payrollSource" class="hint">来源：{{ input.payrollSource.label }}；带入后的金额允许调整，保存后不会随来源自动变化。</p>
              <div v-if="config.payrollService" class="form-grid">
                <a-form-model-item label="应发工资合计（元）"><a-input-number v-model="input.costs.grossWages" v-bind="numberProps" /></a-form-model-item>
                <a-form-model-item label="员工个税合计（元，默认0）"><a-input-number v-model="input.costs.incomeTaxAmount" v-bind="numberProps" /></a-form-model-item>
                <a-form-model-item label="是否公司承担员工个税"><a-radio-group v-model="input.costs.companyBearsIncomeTax" :disabled="readOnly"><a-radio :value="false">否，员工承担</a-radio><a-radio :value="true">是，公司承担</a-radio></a-radio-group></a-form-model-item>
              </div>
              <p v-if="config.payrollService" class="hint">员工承担个税已含在应发工资中，不额外增加成本；公司承担个税不扣员工工资，另计公司成本。社保、公积金的个人部分已含应发工资时不重复填写。</p>
              <div class="form-grid"><a-form-model-item v-for="cost in costFields" :key="cost.key" :label="cost.label + '（元）'"><a-input-number v-model="input.costs[cost.key]" v-bind="numberProps" /></a-form-model-item></div>
              <p class="hint">项目税费填写不含员工个税、尚未计入其他成本的部分，默认0；按实际计税方式手动测算，不将服务费加收比例作为税率。</p>
              <a-checkbox :checked="input.costs.confirmed" :disabled="readOnly" @change="confirmCosts">已核对本方案成本（未发生的费用填0）</a-checkbox>
            </template>
            <a-divider orientation="left">测算结果</a-divider>
            <a-alert v-if="preview.error" class="notice" type="error" show-icon :message="preview.error" />
            <template v-else>
              <div class="result-grid"><div v-for="metric in resultFields" :key="metric.key" class="result-card"><span>{{ metric.label }}</span><strong :class="{ loss: Number(preview[metric.key]) < 0 }">{{ metric.key === 'grossMarginRate' ? percent(preview[metric.key]) : money(preview[metric.key]) }}</strong></div></div>
              <p v-if="rights.canViewProfit" class="hint">预计项目毛利＝预计开票金额（含税）－预计直接成本－项目税费；预计项目总成本＝直接成本＋项目税费。此处采用管理测算口径。</p>
              <a-alert v-if="rights.canViewProfit && !input.costs.confirmed" class="notice" type="warning" show-icon :message="'成本待核对，已填成本小计 ' + money(preview.enteredCostAmount) + ' 元；核对前不显示毛利。'" />
              <a-alert v-if="preview.grossMargin < 0" class="notice" type="warning" show-icon message="本方案预计亏损，请核对报价与成本；仍可保存用于比较。" />
            </template>
            <a-form-model-item label="测算备注（选填）"><a-textarea v-model="input.remark" :disabled="readOnly" :rows="3" :max-length="2000" /></a-form-model-item>
          </template>
        </a-form-model>
      </a-spin>
      <div class="drawer-footer"><a-space><a-button @click="close">{{ readOnly ? '关闭' : '取消' }}</a-button><a-button v-if="!readOnly" type="primary" :loading="saving" :disabled="!form.projectId || !!preview.error || detailLoading" @click="save">保存测算方案</a-button></a-space></div>
    </a-drawer>
    <a-modal :visible="compareVisible" title="测算方案对比" width="min(1280px, 96vw)" :footer="null" @cancel="compareVisible = false"><p class="hint">请核对各方案的月份和成本完整性。未核对成本的方案不显示毛利。</p><div class="table-wrap comparison"><a-table :columns="compareColumns" :data-source="compared" row-key="id" :pagination="false"><template slot="money" slot-scope="value"><span :class="{ loss: Number(value) < 0 }">{{ money(value) }}</span></template><template slot="percent" slot-scope="value">{{ percent(value) }}</template></a-table></div></a-modal>
  </page-header-wrapper>
</template>
<script>
import { getDicts } from '/src/api/system/dict/data.js'
import { estimateOptions, estimateProject, listEstimates, getEstimate, saveEstimate, removeEstimate, estimatePayrollSource } from '/src/api/eos/delivery/estimates.js'
import { newEstimateInput, newEstimateLine, newEstimateCosts, calculateProjectEstimate, estimateLineAmount, canBundleEstimate, estimatePeriod } from './calculator.js'
import { serviceFeeRuleDefinition, feeUnitQuantityLabel } from '../../crm/contract/serviceFeeRules.js'
const lifecycleLabels = {draft:'草稿',active:'履约中',paused:'已暂停',completed:'已结案',cancelled:'已取消'}
const clone = value => JSON.parse(JSON.stringify(value))
const currentMonth = () => new Date().toLocaleDateString('sv-SE', { timeZone: 'Asia/Shanghai' }).slice(0, 7)
export default {
  name: 'ProjectCostEstimates',
  data: () => ({ lifecycleLabels, savedResult:null, costReviewAcknowledged:false, loading: false, detailLoading: false, saving: false, sourceLoading: false, visible: false, readOnly: false, rows: [], projects: [], rules: [], units: [], rights: {}, query: { pageNum: 1, pageSize: 20 }, total: 0, form: {}, input: newEstimateInput(), snapshot: {}, configChanged: false, sourceChanged: false, selected: [], compared: [], compareVisible: false, baseline: '', ready: false, refreshProjectOnSave: false, requestVersion: 0, detailVersion: 0 }),
  computed: {
    formProjects(){if(!this.form.id||!this.form.projectId||this.projects.some(p=>Number(p.id)===Number(this.form.projectId)))return this.projects;return [...this.projects,{...this.snapshot,id:this.form.projectId}]},
    config() { return this.snapshot?.config || {} },
    rule() { return serviceFeeRuleDefinition(this.input.serviceFeeRule) },
    canBundle(){return canBundleEstimate(this.input.serviceFeeRule)},
    periodInfo(){return estimatePeriod(this.snapshot,this.form.serviceMonth)},
    quantityLabel() { return feeUnitQuantityLabel(this.input.managementFeeUnit) },
    numberProps() { return { min: 0, max: 999999999999.99, precision: 2, disabled: this.readOnly } },
    preview() { const live=calculateProjectEstimate(this.input, this.config);return this.readOnly&&this.savedResult?{...live,...this.savedResult,error:undefined}:live },
    activeServices() { return [['recruitmentRequired', '招聘服务'], ['payrollService', '代发工资'], ['socialInsuranceService', '社保'], ['housingFundService', '公积金'], ['commercialInsuranceService', '商保']].filter(([key]) => this.config[key]).map(([, name]) => name) },
    chargeFields() { return [['customerPayrollAmount', 'payrollService', '客户代发工资收费'], ['customerSocialAmount', 'socialInsuranceService', '客户社保收费'], ['customerFundAmount', 'housingFundService', '客户公积金收费'], ['customerInsuranceAmount', 'commercialInsuranceService', '客户商保收费']].filter(([, flag]) => this.config[flag]).map(([key, , label]) => ({ key, label })) },
    costFields() { return [['socialCost', 'socialInsuranceService', '社保成本（不含工资中已含部分）'], ['fundCost', 'housingFundService', '公积金成本（不含工资中已含部分）'], ['insuranceCost', 'commercialInsuranceService', '商业保险成本'], ['recruitmentCost', 'recruitmentRequired', '招聘渠道 / 外部合作成本'], ['otherCost', '', '公司其他成本'], ['projectTax', '', '项目税费（不含员工个税）']].filter(([, flag]) => !flag || this.config[flag]).map(([key, , label]) => ({ key, label })) },
    resultFields() { return [{ key: 'invoiceAmount', label: '预计开票金额（含税，元）' }, ...(this.rights.canViewProfit ? [{ key: 'directCostAmount', label: '预计直接成本（元）' }, { key: 'projectTaxAmount', label: '预计项目税费（元）' }, { key: 'totalCostAmount', label: '预计项目总成本（元）' }, { key: 'grossMargin', label: '预计项目毛利（元）' }, { key: 'grossMarginRate', label: '预计毛利率' }] : [])] },
    columns() { const columns = [{ title: '方案 / 项目 / 客户', key: 'name', width: 270, scopedSlots: { customRender: 'name' } }, { title: '月份 / 项目状态', key:'month', width: 110,scopedSlots:{customRender:'month'} }, { title: '预计开票金额（元）', dataIndex: 'invoiceAmount', width: 160, scopedSlots: { customRender: 'money' } }, ...(this.rights.canViewProfit ? [{ title: '预计总成本（元）', dataIndex: 'totalCostAmount', width: 150, scopedSlots: { customRender: 'money' } }, { title: '预计毛利 / 毛利率', key: 'profit', width: 165, scopedSlots: { customRender: 'profit' } }, { title: '成本状态', dataIndex: 'costStatus', width: 150, scopedSlots: { customRender: 'status' } }] : []), { title: '创建人', dataIndex: 'creatorName', width: 100 }, { title: '创建时间', dataIndex: 'createTime', width: 170, scopedSlots: { customRender: 'time' } }, { title: '操作', key: 'action', width: 220, scopedSlots: { customRender: 'action' } }];return columns.map(({width,...column})=>column) },
    compareColumns() { return [{ title: '方案', dataIndex: 'name', width: 200 }, { title: '项目', dataIndex: 'projectName', width: 190 }, { title: '月份', dataIndex: 'serviceMonth', width: 110 }, ...this.resultFields.map(f => ({ title: f.label, dataIndex: f.key, width: 170, scopedSlots: { customRender: f.key==='grossMarginRate'?'percent':'money' } }))] },
    pagination() { return { current: this.query.pageNum, pageSize: this.query.pageSize, total: this.total, showSizeChanger: true, showTotal: n => '共 ' + n + ' 个方案' } },
    dirty() { return JSON.stringify({ form: this.form, input: this.input }) !== this.baseline }
  },
  watch: { '$route.fullPath'() { if (this.ready && (this.$route.name === 'ProjectCostEstimates' || this.$route.meta?.component === 'eos/delivery/costEstimates/index')) this.readRoute() } },
  async mounted() { try { await this.reloadOptions(); this.ready = true; await this.readRoute() } catch (e) { this.notify(e) } },
  beforeDestroy() { this.requestVersion++; this.detailVersion++ },
  methods: {
    confirmCosts(event){this.$set(this.input.costs,'confirmed',event.target.checked);this.costReviewAcknowledged=event.target.checked},
    pricingRuleChanged(){if(!this.canBundle)this.$set(this.input,'pricingMode','separate');if(!this.rule?.management)this.$set(this.input,'managementFeeUnit','');if(!this.rule?.percentage)this.$set(this.input,'serviceFeePercent',0)},
    money(value) { return value == null || value === '' ? '待补充' : Number(value).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 }) },
    percent(value) { return value == null ? '—' : Number(value).toFixed(2) + '%' },
    time(value) { return String(value || '').replace('T', ' ').slice(0, 19) },
    notify(e) { if (!e.notified) this.$message.error(e.message || '测算数据加载失败') },
    lineAmount(line) { try { return this.money(estimateLineAmount(line, this.input)) } catch (e) { return '待填写' } },
    markSaved() { this.baseline = JSON.stringify({ form: this.form, input: this.input }) },
    async reloadOptions() { const { data } = await estimateOptions(); this.projects = data.projects; this.rights = data; const results = await Promise.allSettled([getDicts('ServiceFeeRules'), getDicts('FeeJldw')]); this.rules = results[0].status === 'fulfilled' ? results[0].value.data || [] : []; this.units = results[1].status === 'fulfilled' ? results[1].value.data || [] : []; if (results.some(r => r.status === 'rejected')) this.$message.warning('部分计费字典未能加载，可刷新重试；直接填总额仍可使用。') },
    async reload() { try { await this.reloadOptions(); await this.load() } catch (e) { this.notify(e) } },
    async readRoute() { this.query.projectId = Number(this.$route.query.projectId) || undefined; this.query.pageNum = 1; await this.load(); if (this.$route.query.create === '1' && this.rights.canAdd) { await this.create(this.query.projectId); const query = { ...this.$route.query }; delete query.create; await this.$router.replace({ path: this.$route.path, query }) } },
    async load() { const token = ++this.requestVersion; this.loading = true; try { const r = await listEstimates(this.query); if (token !== this.requestVersion) return; this.rows = r.rows || []; this.total = r.total; this.selected = []; this.compared = [] } catch (e) { if(token===this.requestVersion){this.rows=[];this.total=0;this.selected=[];this.compared=[];this.notify(e)} } finally { if (token === this.requestVersion) this.loading = false } },
    search() { this.query.pageNum = 1; this.load() },
    reset() { this.query = { pageNum: 1, pageSize: 20 }; this.load() },
    changePage(p) { this.query.pageNum = p.current; this.query.pageSize = p.pageSize; this.load() },
    selectRows(keys, rows) { if (keys.length > 4) return this.$message.warning('一次最多对比4个方案'); this.selected = keys; this.compared = rows },
    async create(project) { if (this.visible && this.dirty && !this.readOnly) return;this.savedResult=null;this.costReviewAcknowledged=false; this.form = { projectId: project || this.query.projectId, serviceMonth: currentMonth(), name: '' }; this.input = newEstimateInput(); this.snapshot = {}; this.readOnly = false; this.configChanged = false; this.sourceChanged = false; this.refreshProjectOnSave = false; this.visible = true; if (this.form.projectId) await this.setProject(this.form.projectId); this.markSaved() },
    async setProject(id) { const token = ++this.detailVersion; this.detailLoading = true; try { const { data } = await estimateProject(id); if (token !== this.detailVersion) return; this.snapshot = data; this.form.projectId = id; this.input = newEstimateInput(data);this.savedResult=null;this.costReviewAcknowledged=false;return true } catch (e) { this.form.projectId = undefined; this.snapshot = {}; this.notify(e);return false } finally { if (token === this.detailVersion) this.detailLoading = false } },
    changeProject(id) { if (this.readOnly || this.saving || this.detailLoading || id === this.form.projectId) return; if (!this.form.projectId) return this.setProject(id); return this.$antdconfirm({ title: '切换项目并重新带入配置？', content: '当前未保存的收费和成本输入将清空。', onOk: () => this.setProject(id) }) },
    async refreshProject() { this.$antdconfirm({ title: '重新带入项目配置？', content: '本方案收费和成本输入将重置，请先保存需要保留的方案。', onOk: async () => { if(!await this.setProject(this.form.projectId))return; this.refreshProjectOnSave = true; this.configChanged = false; this.sourceChanged = false } }) },
    async open(row, readOnly = false) { this.savedResult=null;this.costReviewAcknowledged=false;const token = ++this.detailVersion; this.visible = true; this.detailLoading = true; this.readOnly = readOnly; this.refreshProjectOnSave = false; this.form = {}; this.input = newEstimateInput(); this.snapshot = {}; try { const { data } = await getEstimate(row.id); if (token !== this.detailVersion) return; this.form = { id: data.id, projectId: data.projectId, serviceMonth: data.serviceMonth, name: data.name, revision: data.revision }; this.snapshot = {...data.snapshot,lifecycleStatus:data.lifecycleStatus||data.snapshot.lifecycleStatus};this.savedResult=Object.fromEntries(['invoiceAmount','directCostAmount','projectTaxAmount','totalCostAmount','grossMargin','grossMarginRate'].map(key=>[key,data[key]])); this.input = { ...newEstimateInput(data.snapshot), ...data.input, costs: { ...newEstimateCosts(), ...data.input.costs } }; this.configChanged = data.configChanged; this.sourceChanged = data.sourceChanged; this.markSaved() } catch (e) { this.visible = false; this.notify(e) } finally { if (token === this.detailVersion) this.detailLoading = false } },
    async copy(row) {
      await this.open(row);if(!this.visible)return
      const token=this.detailVersion,original=this.form.id;this.detailLoading=true
      try{
        const {data}=await estimateProject(this.form.projectId);if(token!==this.detailVersion||!this.visible)return
        const changed=this.configChanged;this.snapshot=data;this.form.id=undefined;this.form.copyOf=original;this.form.revision=undefined;this.form.name=(this.form.name+'（副本）').slice(0,120);this.savedResult=null;this.readOnly=false
        if(changed){this.input.serviceFeeRule=data.serviceFeeRule||'';this.input.managementFeeUnit=data.managementFeeUnit||'';this.input.serviceFeePercent=data.config?.serviceFeePercent||0;this.input.pricingMode=data.config?.pricingMode||'separate';this.$delete(this.input,'payrollSource');this.$message.warning('已带入当前项目配置，请核对复制方案的收费与成本')}
        this.pricingRuleChanged();this.$set(this.input.costs,'confirmed',false);this.costReviewAcknowledged=false;this.configChanged=false;this.markSaved()
      }catch(e){this.notify(e)}finally{if(token===this.detailVersion)this.detailLoading=false}
    },
    monthChanged() { this.costReviewAcknowledged=false;this.savedResult=null;this.$delete(this.input, 'payrollSource'); this.input.costs.confirmed = false; this.sourceChanged = false },
    async importPayroll() { const project = this.form.projectId, month = this.form.serviceMonth, token = this.detailVersion; this.sourceLoading = true; try { const { data } = await estimatePayrollSource(project, month); if (token !== this.detailVersion || month !== this.form.serviceMonth || !this.visible) return; if (!data.available) return this.$message.info(data.message); this.$antdconfirm({ title: '带入本月工资资料？', content: '将覆盖应发工资、员工个税及保险公积金成本。招聘成本、公司其他成本和项目税费保留，带入后请重新核对。', onOk: () => { if (token !== this.detailVersion || month !== this.form.serviceMonth || !this.visible) return; for (const key of ['grossWages', 'incomeTaxAmount', 'companyBearsIncomeTax', 'socialCost', 'fundCost', 'insuranceCost']) this.$set(this.input.costs, key, data.costs[key]); this.input.costs.confirmed = false;this.costReviewAcknowledged=false; this.$set(this.input, 'payrollSource', data.source); this.sourceChanged = false } }) } catch (e) { this.notify(e) } finally { this.sourceLoading = false } },
    addLine() { this.input.lines.push(newEstimateLine()) },
    async save() { if (!this.form.projectId || !this.form.serviceMonth) return this.$message.warning('请选择项目和测算月份'); if (this.preview.error) return this.$message.warning(this.preview.error); if (this.preview.invoiceAmount == null) return this.$message.warning('请填写预计开票金额'); const input = clone(this.input); if (!this.rights.canViewProfit) { delete input.costs; delete input.payrollSource } this.saving = true; try { await saveEstimate(this.form.id, { ...this.form, input, refreshProject: this.refreshProjectOnSave, costReviewAcknowledged:this.costReviewAcknowledged }); this.$message.success('测算方案已保存'); this.visible = false; await this.load() } catch (e) { this.notify(e) } finally { this.saving = false } },
    close() { if (this.saving) return; if (!this.readOnly && this.dirty) return this.$antdconfirm({ title: '关闭并放弃未保存的测算？', onOk: () => { this.visible = false; this.detailVersion++ } }); this.visible = false; this.detailVersion++ },
    async remove(row) { try { await removeEstimate(row); this.$message.success('测算方案已删除'); if (this.rows.length === 1 && this.query.pageNum > 1) this.query.pageNum--; await this.load() } catch (e) { this.notify(e) } }
  }
}
</script>
<style scoped>
.page-heading,.project-context,.cost-source,.line-title { display:flex; align-items:flex-start; justify-content:space-between; gap:16px; flex-wrap:wrap; }
h2 { margin:0 0 8px; } .page-heading p,.hint,.cost-source,.project-context span,small { color:#7b8190; line-height:1.7; } .notice { margin:16px 0; }
.filters { display:flex; align-items:center; gap:12px; flex-wrap:wrap; margin:20px 0; } .filters .ant-input-search { width:240px; } .filters .ant-select { width:280px; }
.actions { display:flex; gap:12px; flex-wrap:wrap; } small { display:block; font-size:12px; margin-top:4px; } .loss { color:#cf1322 !important; }
.form-grid,.line-grid { display:grid; grid-template-columns:repeat(3,minmax(0,1fr)); gap:0 18px; } .line-grid { grid-template-columns:repeat(auto-fit,minmax(170px,1fr)); }
.form-grid >>> .ant-input-number,.form-grid >>> .ant-calendar-picker,.line-grid >>> .ant-input-number { width:100%; }
.project-context { background:#f5f9f9; padding:16px; border-radius:6px; margin-bottom:20px; }.project-context span { display:block; margin-top:4px; }
.invoice-input { width:min(100%,380px); } .cost-source { margin-bottom:14px; align-items:center; }.fee-lines { margin-bottom:20px; }.fee-line { border:1px solid #e8ebee; padding:16px; border-radius:6px; margin-bottom:12px; }.line-title { align-items:center; margin-bottom:12px; }.line-amount { display:block; line-height:32px; }
.result-grid { display:grid; grid-template-columns:repeat(3,minmax(0,1fr)); gap:14px; }.result-card { background:#f5f9f9; padding:16px; border-radius:6px; }.result-card span { display:block; color:#748083; }.result-card strong { display:block; color:var(--umm-primary,#0eb3a2); font-size:22px; margin-top:8px; }
.drawer-footer { position:sticky; bottom:0; right:0; width:100%; padding:14px 24px; border-top:1px solid #e8ebee; background:#fff; text-align:right; z-index:2; }
@media(max-width:760px) { .form-grid,.result-grid { grid-template-columns:1fr; }.filters>* { max-width:100%; }.page-heading { flex-direction:column; } }
.table-wrap{max-width:100%;overflow-x:auto}.table-wrap /deep/ table{width:100%;min-width:860px}.table-wrap.with-profit /deep/ table{min-width:1080px}.table-wrap.comparison /deep/ table{min-width:1100px}.table-wrap /deep/ th,.table-wrap /deep/ td{white-space:normal;overflow-wrap:anywhere}.result-card strong{overflow-wrap:anywhere}.line-title strong{min-width:0}.filters .ant-select{max-width:100%}
</style>
