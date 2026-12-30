<template>
  <div>
    <a-alert class="notice" type="info" show-icon message="先保存账单草稿，财务核对修改后确认账单，再申请开票、登记回款。确认按钮配置并发布审批流程后，审批通过才生效。" />
    <div class="toolbar">
      <a-input-search v-model="query.keyword" allow-clear placeholder="搜索客户或合同" @search="search" />
      <a-select v-if="!fixedProjectId" v-model="query.customerId" allow-clear show-search option-filter-prop="children" placeholder="全部客户" @change="search"><a-select-option v-for="c in customers" :key="c.id" :value="c.id">{{ c.name }}</a-select-option></a-select>
      <a-select v-if="!fixedProjectId" v-model="query.contractId" allow-clear show-search option-filter-prop="children" placeholder="全部合同" @change="search"><a-select-option v-for="c in contracts" :key="c.id" :value="c.id">{{ c.code }} · {{ c.name }}</a-select-option></a-select>
      <a-select v-if="!fixedProjectId" v-model="query.projectId" allow-clear show-search option-filter-prop="children" placeholder="全部项目" @change="search"><a-select-option v-for="p in projects" :key="p.id" :value="p.id">{{ p.name }}</a-select-option></a-select>
      <a-month-picker v-model="query.serviceMonth" value-format="YYYY-MM" placeholder="服务月份" @change="search" />
      <a-select v-model="query.status" allow-clear placeholder="全部账单状态" @change="search"><a-select-option v-for="(label,key) in statementLabels" :key="key" :value="key">{{ label }}</a-select-option></a-select>
      <a-select v-model="query.invoiceStatus" allow-clear placeholder="全部开票状态" @change="search"><a-select-option v-for="(label, key) in invoiceLabels" :key="key" :value="key">{{ label }}</a-select-option></a-select>
      <a-select v-model="query.paymentStatus" allow-clear placeholder="全部回款状态" @change="search"><a-select-option v-for="(label, key) in paymentLabels" :key="key" :value="key">{{ label }}</a-select-option></a-select>
      <a-button icon="reload" @click="load">刷新</a-button>
      <a-button v-if="showModuleAction('finance', 'add')" type="primary" icon="plus" @click="openForm()">登记客户账单</a-button>
    </div>
    <a-table :data-source="rows" :loading="loading" :pagination="pagination" :scroll="{ x: 1920 }" row-key="id" size="small" @change="pageChanged">
      <a-table-column title="客户 / 合同 / 项目" :width="290"><template slot-scope="row"><a @click="showDetail(row)">{{ row.customerName }}</a><div class="muted">{{ row.contractName }} · {{ row.contractCode }}</div><div class="muted">{{ row.projectName || '历史合同级账单' }}</div></template></a-table-column>
      <a-table-column title="服务月份" :width="140"><template slot-scope="row">{{ row.serviceMonth }}<div class="muted">V{{ row.documentVersion || 1 }}<span v-if="row.previousId"> · 原单 #{{ row.previousId }}</span><span v-if="row.status==='draft'"> · 草稿</span></div></template></a-table-column>
      <a-table-column title="账单状态" :width="120"><template slot-scope="row"><a-tag :color="statementColors[row.status]">{{ statementLabels[row.status] || row.status }}</a-tag><pending-workflow :record="row" /><small v-if="row.status==='draft'||row.status==='rejected'" class="muted">下一步：核对后确认</small></template></a-table-column>
      <a-table-column title="财务核算" :width="130"><template slot-scope="row"><a-tag :color="accountingDisplay(row).color">{{ accountingDisplay(row).label }}</a-tag><small v-if="accountingDisplay(row).state==='stale'" class="muted">上次核定，暂停计提</small></template></a-table-column>
      <a-table-column title="账单金额" data-index="amount" :width="130"><template slot-scope="v">{{ money(v) }}</template></a-table-column>
      <a-table-column v-for="col in accountingColumns" :key="col.key" :title="col.title" :width="150"><template slot-scope="row"><div class="accounting-cell"><span :class="{'loss-amount':col.key==='grossMargin' && Number(accountingDisplay(row)[col.key])<0}">{{ accountingDisplay(row)[col.key]==null?'待核定':money(accountingDisplay(row)[col.key]) }}</span><small v-if="accountingDisplay(row).state==='estimate'" class="muted">预计</small><small v-else-if="accountingDisplay(row).state==='stale'" class="muted">上次核定</small><small v-if="col.key==='commissionBase' && accountingDisplay(row).state!=='pending'" class="muted">{{ accountingDisplay(row).basisLabel }}</small></div></template></a-table-column>
      <a-table-column v-for="col in amountColumns.filter(c=>c.key!=='amount')" :key="col.key" :title="col.title" :data-index="col.key" :width="130"><template slot-scope="v">{{ money(v) }}</template></a-table-column>
      <a-table-column title="开票 / 回款" :width="160"><template slot-scope="row"><a-tag>{{ invoiceLabels[row.invoiceStatus] }}</a-tag><a-tag>{{ paymentLabels[row.paymentStatus] }}</a-tag><span v-if="row.status === 'void'">已作废</span></template></a-table-column>
      <a-table-column title="账单附件" :width="120"><template slot-scope="row"><a v-if="filesOf(row.statementAttachment).length" @click="showDetail(row)">查看附件</a><span v-else>—</span></template></a-table-column>
      <a-table-column title="创建时间" data-index="createTime" :width="170"><template slot-scope="value">{{ value ? String(value).replace('T', ' ').slice(0, 19) : '—' }}</template></a-table-column><a-table-column title="操作" fixed="right" :width="215"><template slot-scope="row"><div class="row-actions">
        <business-record-delete kind="statement" :record="row" @deleted="load" /><a @click="showDetail(row)">详情</a><a v-if="showModuleAction('finance','export')" @click="exportStatement(row)">导出结算单</a>
        <a v-if="row.canEdit && showModuleAction('finance', 'edit')" @click="openForm(row)">核对 / 修改</a>
        <a v-if="row.manualEntry&&['draft','rejected','active'].includes(row.status)&&showModuleAction('finance','statement_accounting')" @click="openAccounting(row)">核定毛利／提成</a>
        <a v-if="row.canConfirm && showModuleAction('finance','statement_confirm')" @click="confirmBill(row)">确认账单</a>
        <a v-if="row.canWithdraw" @click="withdrawBill(row)">撤回审批</a>
        <a v-if="row.canReopen && showModuleAction('finance','statement_reopen')" @click="reopenBill(row)">撤回核对</a>
        <a v-if="row.canInvoice && showModuleAction('finance', 'add') && showModuleAction('invoice')" @click="openInvoice(row)">申请开票</a>
        <a v-else-if="row.hasInvoice && showModuleAction('invoice')" @click="openInvoice(row)">查看开票</a>
        <a v-if="row.canReceipt && showModuleAction('finance', 'add') && showModuleAction('receipt')" @click="openReceipt(row)">登记回款</a>
        <a v-else-if="row.hasReceipt && showModuleAction('receipt')" @click="openReceipt(row)">查看回款</a>
        <a-dropdown v-if="row.canVoid && showModuleAction('finance', 'statement_void')" :trigger="['click']"><a>更多<a-icon type="down" /></a><a-menu slot="overlay"><a-menu-item @click="voidRow(row)">作废 / 重新新建</a-menu-item></a-menu></a-dropdown>
      </div></template></a-table-column>
    </a-table>
    <a-modal :visible="visible" :title="form.id ? '修改客户账单' : '登记月结客户账单'" :width="manualMode?720:1080" :body-style="{maxHeight:'70vh',overflowY:'auto'}" :confirm-loading="saving" :mask-closable="!saving" :closable="!saving" @cancel="closeForm" @ok="save()">
      <a-form-model v-if="visible" ref="form" :model="form" :rules="rules" :label-col="{ span: 6 }" :wrapper-col="{ span: 16 }">
        <a-alert v-if="manualMode" type="info" show-icon class="notice" message="财务自行核算后填写含税结算总额，不关联交接表、人员工资或服务表单；确认后形成应收，再办理实际开票和回款。" />
        <a-form-model-item label="服务合同" prop="contractId"><a-select v-model="form.contractId" :disabled="!!fixedProjectId || !!form.id || !!form.sourceFormId" show-search option-filter-prop="children" placeholder="选择已生效的月结合同" @change="contractChanged"><a-select-option v-for="c in formContracts" :key="c.id" :value="c.id">{{ c.customerName }} · {{ c.code }} · {{ c.name }}</a-select-option></a-select></a-form-model-item>
        <a-form-model-item v-if="!legacyBill" label="项目" prop="projectId"><a-select v-model="form.projectId" :disabled="!!fixedProjectId || !!form.id || !!form.sourceFormId" show-search option-filter-prop="children" placeholder="选择本次提供服务的项目" @change="projectChanged"><a-select-option v-for="p in projectsForContract" :key="p.id" :value="p.id">{{ p.name }}</a-select-option></a-select><div class="muted">一个项目每个服务月份建立一份结算单；同一合同的其他项目可独立结算。</div></a-form-model-item>
        <a-form-model-item label="服务月份" prop="serviceMonth"><a-month-picker v-model="form.serviceMonth" :disabled="!!form.id || !!form.sourceFormId" value-format="YYYY-MM" placeholder="通常选择上月，也可选本月" class="full" /></a-form-model-item>
        <a-form-model-item v-if="manualMode" label="本期结算金额（含税）" prop="amount"><a-input-number v-model="form.amount" :min="0.01" :precision="2" class="full" /><p class="muted">填写客户本期应付总额。保存不等于已开票、已收款；毛利及提成另行财务核定。</p></a-form-model-item>
        <template v-if="!manualMode">
        <a-alert v-if="form.sourceFormId" class="notice" type="info" show-icon message="已带入项目原始资料，财务可核对本账单的计费明细、员工工资和个税。草稿不覆盖项目原单；账单确认后核定工资同步到可修改的工资草稿，并重新核对。" /><a-alert v-if="selectedContract" class="notice" type="info" show-icon :message="`${feeRuleSummary || '按本项目结算规则生成明细；'}实际票种、计税方式和税率在开票时核对。已保存账单保留当时的项目规则。`" />
        <a-form-model-item v-if="legacyBill" label="历史账单金额（元）"><a-input-number v-model="form.amount" :min="0.01" :precision="2" class="full" /></a-form-model-item>
        <a-form-model-item v-if="legacyBill" label="历史提成基数">{{ money(form.commissionableAmount) }} 元<div class="muted">保留历史账单已核定金额。</div></a-form-model-item>
        <a-form-model-item v-if="!legacyBill && selectedContract" label="本期结算明细" :label-col="{ span: 24 }" :wrapper-col="{ span: 24 }" required>
          <p class="muted">{{ schema.hint }}</p><a-space class="tw-mb-2"><a-button icon="download" @click="downloadTemplate">下载明细模板</a-button><a-upload :before-upload="importLines" :show-upload-list="false" accept=".xlsx,.xls"><a-button icon="upload">导入结算明细</a-button></a-upload></a-space>
          <a-table :data-source="form.settlementDetails.lines" :columns="lineColumns" :pagination="false" :scroll="{ x: lineTableWidth }" row-key="key" size="small" bordered>
            <template v-for="field in schema.fields" :slot="field[0]" slot-scope="_, row">
              <a-input-number v-if="field[0] === 'serviceFeeTotal'" :key="field[0]" :value="billLineTotal(row)" :min="0" :precision="2" class="full" placeholder="清空后自动计算" @change="value=>$set(row,'serviceFeeTotal',value==null||value===''?null:value)" /><a-select v-else-if="field[0] === 'unit'" :key="field[0]" v-model="row.unit" class="full"><a-select-option value="hour">小时</a-select-option><a-select-option value="day">人天</a-select-option><a-select-option value="person_month">人月</a-select-option><a-select-option value="piece">次／件</a-select-option></a-select>
              <a-input v-else-if="textFields.includes(field[0])" :key="field[0]" v-model="row[field[0]]" />
              <a-input-number v-else :key="field[0]" v-model="row[field[0]]" :min="0" :precision="2" class="full" />
            </template>
            <template slot="action" slot-scope="_, row"><a @click="removeLine(row.key)">移除</a></template>
          </a-table>
          <a-button class="tw-mt-2" icon="plus" @click="addLine">添加明细</a-button>
        </a-form-model-item>
        <a-form-model-item v-if="!legacyBill && Number(form.settlementDetails.billQuoteVersion)!==2" label="其他加收金额（元）"><a-input-number v-model="form.settlementDetails.additionalAmount" :min="0" :precision="2" class="full" /></a-form-model-item>
        <a-form-model-item v-if="serviceConfig.payrollService===true" label="本公司承担员工个税"><a-radio-group :value="form.settlementDetails.companyBearsIncomeTax===true" :disabled="!!form.payrollReviewLocked" @change="event=>$set(form.settlementDetails,'companyBearsIncomeTax',event.target.value)"><a-radio :value="false">否（员工承担）</a-radio><a-radio :value="true">是（本公司承担）</a-radio></a-radio-group></a-form-model-item>
        <statement-payroll-table v-if="serviceConfig.payrollService===true" :rows="form.settlementDetails.payrollRows || []" :service-config="serviceConfig" :company-bears-income-tax="form.settlementDetails.companyBearsIncomeTax===true" :locked="!!form.payrollReviewLocked" />
        <a-alert v-if="form.payrollReviewHint" type="info" show-icon class="notice" :message="form.payrollReviewHint"><template v-if="form.linkedPayrollId && showModuleAction('payroll')" slot="description"><a @click="openPayrollReview(form)">查看关联工资批次 #{{ form.linkedPayrollId }}</a></template></a-alert>
        <a-alert v-if="form.sourceCostHint" type="warning" show-icon class="notice" :message="form.sourceCostHint" />
        <a-form-model-item v-if="!legacyBill" label="公司其他成本（元）"><a-input-number v-model="form.settlementDetails.additionalCost" :min="0" :precision="2" class="full" /><div class="muted">公司自行承担的税费、社保、公积金、商保等在这里核定。只影响预计成本和毛利，不增加约定服务费或客户结算金额。</div></a-form-model-item>
        <a-alert v-if="!legacyBill && calculation.error" class="notice" type="error" show-icon :message="calculation.error" />
        <a-descriptions v-if="!legacyBill && selectedContract" bordered size="small" :column="2"><a-descriptions-item label="约定服务费／差价">{{ calculation.error ? '待核对' : money(calculation.serviceFeeAmount) }}</a-descriptions-item><a-descriptions-item label="客户结算金额">{{ money(calculation.amount) }}</a-descriptions-item><a-descriptions-item label="预计直接成本"><strong>{{ money(calculation.directCostAmount) }}</strong><template v-if="Number(form.settlementDetails.financePayrollVersion)===1"><div class="muted">工资（实发）：{{ money(calculation.wageCostAmount) }}</div><div class="muted">员工承担个税：{{ money(calculation.employeeIncomeTaxAmount ?? calculation.incomeTaxAmount) }}</div><div class="muted">公司承担个税：{{ money(calculation.companyIncomeTaxAmount) }}</div><div v-if="calculation.personalDeductionAmount" class="muted">其他个人代扣：{{ money(calculation.personalDeductionAmount) }}</div><div class="muted">公司其他成本：{{ money(calculation.otherCostAmount) }}</div></template></a-descriptions-item><a-descriptions-item :label="detail.accountingEstimated ? '预计项目毛利' : '核定项目毛利'"><span :class="{ 'loss-amount': calculation.grossMargin < 0 }">{{ money(calculation.grossMargin) }}</span></a-descriptions-item></a-descriptions>
        <a-alert v-if="!legacyBill && !calculation.error && calculation.grossMargin < 0" class="notice" type="warning" show-icon message="预计项目毛利为负，请核对报价、实际成本和税费。" />
        <p class="muted">预计直接成本＝工资实发＋员工承担个税＋公司承担个税＋其他个人代扣＋公司其他成本。员工承担个税已含工资，公司承担个税不扣工资、只增加公司成本，均不自动加收客户。新基础方案按已审批账单和财务核定基数计算提成，历史来源保留原规则。账单确认后才形成正式核定工资，项目原始资料与历史记录保留。</p>
        </template>
        <a-form-model-item label="收费到期日" prop="dueDate"><a-date-picker v-model="form.dueDate" value-format="YYYY-MM-DD" class="full" /></a-form-model-item>
        <a-form-model-item label="客户账单"><a-upload :action="uploadUrl" :headers="uploadHeaders" :file-list="files" @change="onUpload"><a-button icon="upload">上传账单</a-button></a-upload></a-form-model-item>
        <a-form-model-item label="账单核对说明"><a-textarea v-model="form.statementSummary" :rows="3" :max-length="1000" /></a-form-model-item>
        <a-collapse v-if="form.sourceBillingSummary"><a-collapse-panel key="source" header="查看项目提交的原始计费明细"><div class="source-summary">{{ form.sourceBillingSummary }}</div></a-collapse-panel></a-collapse>
      </a-form-model>
      <template slot="footer"><a-button :disabled="saving" @click="closeForm">{{ continueInvoice ? '返回开票申请' : '取消' }}</a-button><a-button :loading="saving" @click="save()">保存草稿</a-button><a-button v-if="showModuleAction('finance','statement_confirm')" type="primary" :loading="saving || confirming" @click="save(true)">{{ continueInvoice ? '保存并确认，继续开票' : '保存并确认账单' }}</a-button></template>
    </a-modal>
    <a-modal :visible="!!detail" title="客户账单详情" :footer="null" width="850px" @cancel="detail = null"><template v-if="detail"><pending-workflow :record="detail" />
      <a-descriptions bordered :column="2" size="small">
        <a-descriptions-item label="项目">{{ detail.projectName || '历史合同级账单' }}</a-descriptions-item><a-descriptions-item label="客户">{{ detail.customerName }}</a-descriptions-item>
        <a-descriptions-item label="合同">{{ detail.contractName }}</a-descriptions-item><a-descriptions-item label="服务月份">{{ detail.serviceMonth }}</a-descriptions-item>
        <a-descriptions-item label="状态">{{ statementLabels[detail.status] || detail.status }}</a-descriptions-item><a-descriptions-item label="预计付款日">{{ detail.dueDate }}</a-descriptions-item>
        <a-descriptions-item v-for="col in amountColumns" :key="col.key" :label="col.title">{{ money(detail[col.key]) }}</a-descriptions-item>
        <a-descriptions-item label="服务费／差价">{{ detail.serviceFeeProvided===false?'未单独核定':accountingDisplay(detail).state==='pending'?'待核定':money(detail.serviceFeeAmount) }}</a-descriptions-item>
        <a-descriptions-item label="公司直接成本">{{ accountingDisplay(detail).state==='pending'?'待核定':money(detail.directCostAmount) }}</a-descriptions-item>
        <a-descriptions-item label="核对说明">{{ detail.statementSummary || '—' }}</a-descriptions-item>
      </a-descriptions>
      <a-descriptions title="财务核算依据" bordered :column="2" size="small" class="notice">
        <a-descriptions-item label="核算状态"><a-tag :color="accountingDisplay(detail).color">{{ accountingDisplay(detail).label }}</a-tag></a-descriptions-item>
        <a-descriptions-item v-for="col in accountingColumns" :key="col.key" :label="col.title">{{ accountingDisplay(detail)[col.key]==null?'待核定':money(accountingDisplay(detail)[col.key]) }}<small v-if="accountingDisplay(detail).note" class="muted">{{ accountingDisplay(detail).note }}</small></a-descriptions-item>
        <a-descriptions-item label="项目税费">{{ money(detail.accountingTaxAmount) }}</a-descriptions-item>
        <a-descriptions-item label="提成基数口径">{{ Number(detail.accountingVersion)>=2 ? detail.commissionBasis==='service_fee' ? '服务费／差价' : '毛利（正值）' : '历史手工核定' }}</a-descriptions-item>
      </a-descriptions>
      <div v-if="$route.query.from==='commission-readiness' && detail.status==='active'" class="notice">
        <a-alert type="info" show-icon message="按此项目和服务月份核对开票、回款进度" description="客户实际打款后再登记回款。确认到账后，回到月度提成核算刷新，重新核查发布后即可提交差额审批。" />
        <a-space class="tw-mt-2">
          <a-button v-if="detail.canReceipt && showModuleAction('finance','add') && showModuleAction('receipt')" type="primary" @click="openReceipt(detail)">登记回款</a-button>
          <a-button v-else-if="detail.hasReceipt && showModuleAction('receipt')" @click="openReceipt(detail)">查看回款</a-button>
          <a-button v-if="detail.canInvoice && showModuleAction('finance','add') && showModuleAction('invoice')" @click="openInvoice(detail)">申请开票</a-button>
          <a-button v-else-if="detail.hasInvoice && showModuleAction('invoice')" @click="openInvoice(detail)">查看开票</a-button>
        </a-space>
      </div>
      <a-alert v-if="detail.accountingNeedsReview" class="notice" type="warning" show-icon message="核定资料已变化，请按当前客户账单重新核定毛利与提成基数。" />
      <p class="notice"><a v-for="file in filesOf(detail.statementAttachment)" :key="file.url" :href="file.url" target="_blank" rel="noopener noreferrer" class="attachment">{{ file.name }}</a></p>
      <a-alert v-if="detail.blockedReason" type="info" show-icon :message="detail.blockedReason" />
      <p v-if="!detail.manualEntry && detailPayrollConfig.payrollService===true">员工个税承担方：{{ detailPayrollDetails.companyBearsIncomeTax===true ? '本公司承担，不扣员工工资' : '员工承担，从工资扣除' }}</p>
      <statement-payroll-table v-if="!detail.manualEntry && detailPayrollConfig.payrollService===true" :rows="detailPayrollRows" :service-config="detailPayrollConfig" :company-bears-income-tax="detailPayrollDetails.companyBearsIncomeTax===true" read-only />
      <a-descriptions v-if="detail.payrollSummary" title="预计直接成本拆分" bordered size="small" :column="2" class="notice"><a-descriptions-item label="工资（实发）">{{ money(detail.payrollSummary.wageCostAmount) }}</a-descriptions-item><a-descriptions-item label="员工承担个税">{{ money(detail.payrollSummary.employeeIncomeTaxAmount ?? detail.payrollSummary.incomeTaxAmount) }}</a-descriptions-item><a-descriptions-item label="公司承担个税">{{ money(detail.payrollSummary.companyIncomeTaxAmount) }}</a-descriptions-item><a-descriptions-item v-if="detail.payrollSummary.personalDeductionAmount" label="其他个人代扣">{{ money(detail.payrollSummary.personalDeductionAmount) }}</a-descriptions-item><a-descriptions-item label="公司其他成本">{{ money(detail.payrollSummary.otherCostAmount) }}</a-descriptions-item></a-descriptions>
      <div v-if="detail.billingSummary" class="notice"><h4>本期财务核定计费明细</h4><div class="source-summary">{{ detail.billingSummary }}</div></div>
      <a-space class="notice"><a-button v-if="detail.canEdit && showModuleAction('finance','edit')" @click="openForm(detail)">核对 / 修改</a-button><a-button v-if="detail.canConfirm && showModuleAction('finance','statement_confirm')" type="primary" :loading="confirming" @click="confirmBill(detail)">确认账单</a-button><a-button v-if="detail.canWithdraw" @click="withdrawBill(detail)">撤回审批</a-button><a-button v-if="detail.canReopen && showModuleAction('finance','statement_reopen')" @click="reopenBill(detail)">撤回核对</a-button></a-space>
      <a-collapse v-if="detail.sourceBillingSummary" class="notice"><a-collapse-panel key="source" header="项目提交的原始计费明细"><div class="source-summary">{{ detail.sourceBillingSummary }}</div></a-collapse-panel></a-collapse><h4 class="notice">操作记录</h4><a-timeline><a-timeline-item v-for="event in detail.history || []" :key="event.id"><strong>{{ event.action }}</strong> · {{ event.createBy }} · {{ time(event.createTime) }}<p>{{ historySummary(event) }}</p></a-timeline-item></a-timeline>
    </template></a-modal>
    <statement-accounting-dialog :statement="accounting" :busy="saving" @close="accounting=null" @save="saveAccounting" />
    <document-void-dialog :target="voiding" @close="voiding=null" @done="documentVoided" />
  </div>
</template>
<script>
import storage from 'store'
import { ACCESS_TOKEN } from '/src/store/mutation-types.js'
import DocumentVoidDialog from '/src/components/DocumentVoidDialog/index.vue'
import { withdrawDocument } from '/src/api/documentLifecycle.js'
import { withModuleContexts } from '/src/utils/moduleContext.js'
import { listMonthlyStatements, getMonthlyStatement, listFinanceOptions, createMonthlySettlement, updateMonthlyStatement, voidMonthlyStatement, reopenMonthlyStatement, accountMonthlyStatement } from '/src/api/eos/crm/finance.js'
import { deliveryRequest } from '/src/api/eos/delivery/index.js'
import { today } from '../contract/shared.js'
import { financeFiles, financeMoney, financeTime } from './history.js'
import { previousServiceMonth } from './statement.js'
import { calculateSettlement, settlementSchema, customerLineAmount, newSettlementLine, normalizeSettlementLine, readSettlementRows } from './settlementTemplates.js'
import { downloadSettlementTemplate } from './settlementWorkbook.js'
import { serviceFeeRuleDefinition } from '../contract/serviceFeeRules.js'
import { normalizeStatementPayroll, statementSourceCostHint } from './statementPayroll.js'
import StatementPayrollTable from './modules/StatementPayrollTable.vue'
import StatementAccountingDialog from './modules/StatementAccountingDialog.vue'
import { statementAccountingDisplay } from './statementAccounting.js'
import * as XLSX from 'xlsx'
import { saveAs } from 'file-saver'

export default {
  name: 'FinanceStatements', financeWorkspace: 'statements',
  props:{fixedProjectId:{type:Number,default:0},fixedContractId:{type:Number,default:0}},
  components: { DocumentVoidDialog, StatementPayrollTable, StatementAccountingDialog },
  mixins: [withModuleContexts({ commission:{component:'eos/crm/finance/commission',label:'提成核算'}, finance: { component: 'eos/crm/finance/index', label: '财务与回款管理' }, invoice: { component: 'eos/crm/finance/invoice', label: '开票管理' }, receipt: { component: 'eos/crm/finance/receipt', label: '回款登记' }, payroll:{component:'enterprise/hr/payroll',label:'工资管理'} }, {
    openForm(row) { return { module: 'finance', action: row?.id ? 'edit' : 'add', label: '维护客户账单' } },
    save() { return { module: 'finance', action: this.form.id ? 'edit' : 'add', label: '保存客户账单' } },
    reopenBill: { module:'finance',action:'statement_reopen',label:'撤回账单核对' },
    voidRow: { module: 'finance', action: 'statement_void', label: '作废客户账单' }
  })],
  data: () => ({ rows: [], total: 0, pageNum: 1, pageSize: 20, loading: false, saving: false, confirming:false, visible: false, voiding:null, detail: null, contracts: [], projects: [], customers: [], files: [], options: {}, form: {}, serviceForms: [], continueInvoice: false, invoiceContinuationId:null, openingRoute: false,accounting:null,
    query: { keyword: '', customerId: undefined, contractId: undefined, projectId: undefined, serviceMonth: undefined, invoiceStatus: undefined, paymentStatus: undefined, status:undefined },
    statementLabels:{draft:'草稿 / 待核对',rejected:'已退回',approving:'审批中',active:'已确认',void:'已作废'},statementColors:{draft:'orange',rejected:'red',approving:'blue',active:'green'},
    textFields: ['name', 'remark','idNo', 'bankAccount', 'bankName', 'phone'],
    accountingColumns:[{key:'commissionBase',title:'提成基数'},{key:'basisAmount',title:'核算基数'},{key:'grossMargin',title:'毛利'}],
    amountColumns: [{ key: 'amount', title: '账单金额' }, { key: 'invoicedAmount', title: '已开票' }, { key: 'netReceivedAmount', title: '净回款' }, { key: 'outstandingAmount', title: '未收金额' }],
    invoiceLabels: { unbilled: '未开票', pending: '开票处理中', partial: '部分开票', billed: '已开票', void: '已作废' }, paymentLabels: { unpaid: '未回款', partial: '部分回款', overdue: '逾期未收齐', paid: '已收齐', void: '已作废' },
    rules: { contractId: [{ required: true, message: '请选择月结合同' }], projectId: [{ required: true, message: '请选择本次服务对应的项目' }], serviceMonth: [{ required: true, message: '请选择服务月份' }], amount:[{required:true,message:'请填写本期含税结算总额'}],dueDate: [{ required: true, message: '请选择预计付款日' }] }
  }),
  computed: {
    manualMode(){return !this.form.id || this.form.manualEntry===true || this.form.settlementDetails?.manualEntry===true},
    pagination() { return { current: this.pageNum, pageSize: this.pageSize, total: this.total, showSizeChanger: true, showTotal: n => '共 ' + n + ' 份账单' } }, uploadUrl() { return import.meta.env.VITE_APP_BASE_API + '/common/upload' }, uploadHeaders() { return { Authorization: 'Bearer ' + storage.get(ACCESS_TOKEN) } },
    selectedContract() { return this.contracts.find(c => String(c.id) === String(this.form.contractId)) },
    formContracts(){if(!this.form.id||!this.form.contractId||this.contracts.some(c=>Number(c.id)===Number(this.form.contractId)))return this.contracts;return [...this.contracts,{id:this.form.contractId,name:this.form.contractName,code:this.form.contractCode,customerName:this.form.customerName}]},
    selectedServiceProject() { return this.projectsForContract.find(p=>String(p.id)===String(this.form.projectId)) },
    serviceConfig() { const frozen=!!this.form.sourceFormId||!!this.form.id;let v=frozen?this.form.settlementDetails?.serviceConfig:(this.selectedServiceProject || this.selectedContract)?.serviceConfig;if(typeof v==='string'){try{v=JSON.parse(v)}catch(_){v={}}}const config={...(v||{}),serviceFeeRule:frozen?this.form.settlementDetails?.serviceFeeRule:(this.selectedServiceProject || this.selectedContract)?.serviceFeeRule || v?.serviceFeeRule};config.managementFeeUnitLabel=(this.options.feeUnits||[]).find(unit=>unit.dictValue===config.managementFeeUnit)?.dictLabel||'';return config },
    feeRuleSummary() { const rule=(this.options.serviceFeeRules||[]).find(item=>item.dictValue===this.serviceConfig.serviceFeeRule);return rule ? '服务费规则 '+rule.dictLabel+(this.serviceConfig.managementFeeUnitLabel?' '+this.serviceConfig.managementFeeUnitLabel:'')+(serviceFeeRuleDefinition(rule.dictValue)?.percentage?'，代发比例 '+Number(this.serviceConfig.serviceFeePercent||0)+'%':'')+'；' : '' },
    template() { return this.form.settlementTemplate || this.selectedServiceProject?.settlementTemplate || this.selectedContract?.settlementTemplate || 'payroll_service_fee_percentage' },
    projectsForContract() { const options=this.projects.filter(p=>String(p.contractId)===String(this.form.contractId));if(this.form.id&&this.form.projectId&&!options.some(p=>Number(p.id)===Number(this.form.projectId)))options.push({...this.form.settlementDetails,id:this.form.projectId,name:this.form.projectName,contractId:this.form.contractId});return options },
    legacyBill() { return !!this.form.id && !Number(this.form.projectId) },
    calculation() { let details=this.form.settlementDetails||{};if(this.form.sourceFormId&&Number(details.billQuoteVersion)===2)details={...details,lines:(details.lines||[]).map((row,index)=>({...row,lineId:row.lineId||String(row.key||index)})),payrollRows:(details.payrollRows||[]).map(row=>({...row,billingLineId:''}))};return calculateSettlement(this.template,details,this.serviceConfig) },
    schema() { return settlementSchema(this.template, this.serviceConfig, this.form.settlementDetails) },
    lineColumns() { return [...this.schema.fields.map(([key, title]) => ({ key, title, width: key === 'unit' ? 110 : 160, scopedSlots: { customRender: key } })), { key: 'action', title: '操作', width: 70, fixed: 'right', scopedSlots: { customRender: 'action' } }] },
    lineTableWidth() { return this.lineColumns.reduce((sum, column) => sum + column.width, 0) },
    detailPayrollDetails(){try{return JSON.parse(this.detail?.settlementDetailsJson||'{}')}catch(_){return {}}},detailPayrollRows(){return normalizeStatementPayroll(this.detailPayrollDetails,false).payrollRows||[]},detailPayrollConfig(){return this.detailPayrollDetails.serviceConfig||{}}

  },
  watch: { '$route.query'() { this.readRoute() } },
  async mounted() { await this.loadOptions(); await this.load(); await this.readRoute() },
  methods: {
    accountingDisplay:statementAccountingDisplay,
    async openAccounting(row) {
      const current = (await getMonthlyStatement(row.id)).data
      if (!current?.manualEntry || !['draft', 'rejected', 'active'].includes(current.status)) return this.$message.warning('当前账单不能核定毛利，请刷新后重试')
      this.detail = null
      this.accounting = current
    },
    async saveAccounting(payload) {
      if (this.saving) return
      this.saving = true
      try {
        const response = await accountMonthlyStatement(payload.id, payload)
        this.accounting = null
        await this.load()
        this.$message.success('毛利与提成基数已核定，账单审批通过后请到月度提成核算核查并发布')
      } finally {
        this.saving = false
      }
    },
    money: financeMoney, filesOf: financeFiles, time: financeTime,
    async loadOptions() { const response = await listFinanceOptions(); this.contracts = response.data?.contracts || []; this.projects=response.data?.projects || []; this.customers = response.data?.customers || [];this.options=response.data || {} },
    async load() { this.loading = true; try { const response = await listMonthlyStatements({ ...this.query,...(this.fixedProjectId?{projectId:this.fixedProjectId,contractId:this.fixedContractId}:{}), pageNum: this.pageNum, pageSize: this.pageSize }); this.rows = response.data?.rows || []; this.total = response.data?.total || 0 } finally { this.loading = false } },
    search() { this.pageNum = 1; this.load() }, pageChanged(p) { this.pageNum = p.current; this.pageSize = p.pageSize; this.load() },
    async readRoute() {
      if(this.fixedProjectId)return
      if(['monthly-fulfillment','commission-readiness'].includes(this.$route?.query.from)){for(const key of ['contractId','projectId','serviceMonth'])if(this.$route.query[key])this.$set(this.query,key,key==='serviceMonth'?this.$route.query[key]:Number(this.$route.query[key]));await this.load()}
      if(this.$route?.query.statementId){const row={id:Number(this.$route.query.statementId)};if(this.$route.query.accounting==='1'&&this.showModuleAction('finance','statement_accounting'))await this.openAccounting(row);else await this.showDetail(row);return}
      if (this.$route?.query.create !== '1' || this.openingRoute) return
      const entryPath=this.$route.path
      this.openingRoute = true
      try {
        await this.openForm()
        if (!this.visible) return
        const { contractId, serviceMonth, from } = this.$route.query
        this.continueInvoice = from === 'invoice'
        if (this.contracts.some(c => String(c.id) === contractId)){this.form.contractId = Number(contractId);this.contractChanged()}
        if (this.projects.some(p=>String(p.id)===String(this.$route.query.projectId))) this.form.projectId=Number(this.$route.query.projectId)
        if (typeof serviceMonth === 'string' && /^\d{4}-(0[1-9]|1[0-2])$/.test(serviceMonth)) this.form.serviceMonth = serviceMonth
        if (!this.manualMode && this.$route.query.sourceFormId) {
          const source=(await deliveryRequest('/service-forms/'+Number(this.$route.query.sourceFormId)+'/finance-source')).data
          if(source.statementId) { await this.resumeStatement({id:source.statementId},this.continueInvoice);return }
          this.applyServiceSource(source)
        }
        if(this.form.contractId && this.form.serviceMonth) {
          const response=await listMonthlyStatements({contractId:this.form.contractId,projectId:this.form.projectId||0,serviceMonth:this.form.serviceMonth,pageSize:100,pageNum:1})
          const existing=(response.data?.rows||[]).find(row=>row.status!=='void'&&Number(row.projectId||0)===Number(this.form.projectId||0))
          if(existing)await this.resumeStatement(existing,this.continueInvoice)
        }
      } finally {
        try{if(this.$route.path===entryPath&&this.$route.query.create==='1'){const query={...this.$route.query};delete query.create;await this.$router.replace({path:entryPath,query})}}finally{this.openingRoute = false}
      }
    },
    async resumeStatement(row,fromInvoice=false) {
      const existing=(await getMonthlyStatement(row.id)).data
      this.visible=false
      if(existing.canEdit){await this.openForm(existing);this.continueInvoice=fromInvoice;return}
      if(fromInvoice&&existing.canInvoice){await this.$router.push({path:'/finance/invoice',query:{create:'1',sourceKey:existing.sourceKey,resume:'1'}});return}
      this.detail=existing
      this.$message.info(existing.status==='approving'?'该账单正在审批，通过后可开票、回款':'该项目本月已有账单，请查看当前状态')
    },
    async openForm(row) {
      await this.loadOptions()
      this.serviceForms = []
      const data = row?.id ? (await getMonthlyStatement(row.id)).data : null
      if (data && !data.canEdit) return this.$message.warning(data.blockedReason || '当前账单不能修改')
      const originalDetails=data?.settlementDetailsJson;let details={lines:[this.newLine()],additionalAmount:0,additionalCost:0,taxAmount:0};if(originalDetails){try{const parsed=JSON.parse(originalDetails);details={...details,...parsed,lines:parsed.lines?.length?parsed.lines.map(line=>normalizeSettlementLine(line,data.settlementTemplate,{serviceFeeRule:parsed.serviceFeeRule})):[this.newLine()]}}catch(_){}}
      details=normalizeStatementPayroll(details,false)
      this.form = data ? { ...data, settlementDetails: details } : { contractId: undefined,projectId:undefined, settlementTemplate:undefined,serviceMonth: previousServiceMonth(), amount: undefined, commissionableAmount: 0, dueDate: today(), statementSummary: '',settlementDetails:details }
      if(data?.projectId)this.form.projectId=data.projectId
      if(!data){this.form.manualEntry=true;if(this.fixedProjectId){this.form.contractId=this.fixedContractId;this.form.projectId=this.fixedProjectId}}
      this.files = this.filesOf(data?.statementAttachment).map((f, i) => ({ uid: 'saved-' + i, name: f.name, fileName: f.url, url: f.url, status: 'done' }))
      this.continueInvoice = false; this.invoiceContinuationId=null; this.visible = true
      this.$nextTick(() => this.$refs.form?.clearValidate())
    },
    async selectServiceForm(id) {
      if(!id) { this.form.sourceFormId=undefined;this.contractChanged();return }
      const source=(await deliveryRequest('/service-forms/'+id+'/finance-source')).data
      if(source.statementId) return this.$message.warning('该服务表单已经生成客户账单')
      this.applyServiceSource(source)
    },
    applyServiceSource(source) {
      const review=source.reviewDetails||source.details
      this.form.contractId=source.contractId;this.form.projectId=source.projectId;this.form.serviceMonth=source.serviceMonth
      this.$set(this.form,'sourceFormId',source.id);this.$set(this.form,'settlementTemplate',source.settlementTemplate)
      this.$set(this.form,'settlementDetails',normalizeStatementPayroll({...review,lines:review.lines.map(v=>({...v,key:Date.now()+'-'+Math.random()}))},true))
      this.$set(this.form,'sourceCostHint',statementSourceCostHint(source.details))
      for(const field of ['payrollReviewLocked','payrollReviewHint','linkedPayrollId','linkedPayrollStatus'])this.$set(this.form,field,source[field])
      this.$set(this.form,'sourceBillingSummary',(source.details.lines||[]).map((row,index)=>`${index+1}. ${row.name||''}；数量：${row.quantity??'—'}；单价：${row.unitPrice??'—'}；其他费用：${row.otherFees||0}；总额：${row.serviceFeeTotal??customerLineAmount(row,source.settlementTemplate,{...source.details.serviceConfig,serviceFeeRule:source.details.serviceFeeRule})}`).join('\n'))
    },
    newLine() {const row=newSettlementLine();return {...row,lineId:String(row.key),otherFees:0,serviceFeeTotal:null,remark:''}},
    addLine() { this.form.settlementDetails.lines.push(this.newLine()) },
    removeLine(key) { this.form.settlementDetails.lines=this.form.settlementDetails.lines.filter(r=>r.key!==key);if(!this.form.settlementDetails.lines.length)this.addLine() },
    contractChanged() { this.form.projectId=this.fixedProjectId||undefined;this.projectChanged() },
    projectChanged() {
      if(this.form.id || this.form.sourceFormId)return
      const basis=this.selectedServiceProject || this.selectedContract
      this.$set(this.form,'settlementTemplate',basis?.settlementTemplate)
      if(this.manualMode)return
      this.$set(this.form,'settlementDetails',normalizeStatementPayroll({billQuoteVersion:2,employeeCostVersion:2,serviceConfig:basis?.serviceConfig||{},serviceFeeRule:basis?.serviceFeeRule,lines:[this.newLine()],payrollRows:[],additionalAmount:0,additionalCost:0,taxAmount:0},true))
    },
    async openPayrollReview(row){if(row.linkedPayrollId&&await this.checkModuleAction({module:'payroll',label:'查看关联工资'}))return this.$router.push({path:'/hr/payroll',query:{payrollId:String(row.linkedPayrollId)}})},
    async closeForm() { if (this.saving) return; this.visible = false; if (this.continueInvoice) await this.$router.push({ path: '/finance/invoice', query: { create: '1', contractId: String(this.form.contractId || ''), projectId:String(this.form.projectId||0),serviceMonth: this.form.serviceMonth, resume: '1' } }) },
    onUpload(info) { this.files = info.fileList; if (info.file.status === 'done' && info.file.response?.code !== 200) { this.files = this.files.filter(f => f.uid !== info.file.uid); this.$message.error(info.file.response?.msg || '上传失败') } else if (info.file.status === 'error') this.$message.error('账单上传失败') },
    async save(confirmAfter = false) {
      if (this.saving || !(await new Promise(resolve => this.$refs.form.validate(resolve)))) return
      if (!this.manualMode && !this.legacyBill && this.calculation.error) return this.$message.warning(this.calculation.error)
      if (this.files.some(f => f.status !== 'done' || !(f.response?.fileName || f.fileName))) return this.$message.warning('请等待客户账单上传完成')
      if(!this.manualMode&&confirmAfter===true&&!this.files.length)return this.$message.warning('确认前请上传客户账单')
      this.saving = true
      try {
        const data = { ...(this.form.sourceFormId ? {sourceFormId:this.form.sourceFormId}:{}),contractId: this.form.contractId,projectId:this.form.projectId, serviceMonth: this.form.serviceMonth, settlementTemplate:this.template,...(!this.legacyBill?{settlementDetails:this.form.settlementDetails}:{}),amount:this.legacyBill?this.form.amount:this.calculation.amount,dueDate: this.form.dueDate,statementSummary: this.form.statementSummary,invoiceType:this.serviceConfig.invoiceType||'special',taxMethod:this.serviceConfig.taxMethod||'general', revision: this.form.revision, statementAttachment: JSON.stringify(this.files.map(f => ({ name: f.name, fileName: f.response?.fileName || f.fileName, url: f.response?.url || f.url }))) }
        if(this.manualMode){data.manualEntry=true;data.amount=this.form.amount;delete data.settlementDetails;delete data.sourceFormId}
        const response = this.form.id ? await updateMonthlyStatement(this.form.id, data) : await createMonthlySettlement(data)
        const saved=response.data;this.form={...this.form,...saved};this.visible = false;this.$emit('changed')
        if(this.detail?.id===saved.id)await this.showDetail(saved)
        if(this.continueInvoice)this.invoiceContinuationId=saved.id
        this.$message.success('草稿已保存，下一步请核对并确认账单');await this.load()
        if(confirmAfter===true)await this.confirmBill(saved,true)
      } finally { this.saving = false }
    },
    async confirmBill(row,withoutPrompt=false) {
      const submit=async()=>{if(this.confirming)return;this.confirming=true;try{const response=await this.submitConfiguredAction('statement_confirm',{statementId:row.id,revision:row.revision,title:(row.projectName||row.contractName||'客户')+' '+row.serviceMonth+' 账单核对'},'确认客户账单','finance');if(!response)return;const pending=response.data?.status==='pendingApproval';this.$message.success(pending?'账单已提交审批，通过后可开票、回款':'账单已确认，可申请开票、登记回款');await this.load();await this.loadOptions();if(this.detail?.id===row.id)await this.showDetail(row);if(!pending&&this.invoiceContinuationId===row.id){this.invoiceContinuationId=null;await this.$router.push({path:'/finance/invoice',query:{create:'1',sourceKey:row.sourceKey,resume:'1'}})}}finally{this.confirming=false}}
      if(withoutPrompt===true)return submit()
      this.$antdconfirm({title:'确认本期客户账单？',content:'请核对结算数量、单价、其他费用和客户账单附件。按已发布的按钮流程完成确认后，账单才进入应收及开票、回款。',onOk:submit})
    },
    reopenBill(row) {this.$antdconfirm({title:'撤回账单核对并重新修改？',content:'本账单将退回草稿并暂时移出正式应收，修改后需要重新确认。有关联财务单据时，请先处理关联记录。',onOk:async()=>{await reopenMonthlyStatement(row.id,{revision:row.revision});await this.load();await this.loadOptions();if(this.detail?.id===row.id)await this.showDetail(row);this.$message.success('已撤回核对，可修改账单草稿')}})},
    withdrawBill(row) {this.$antdconfirm({title:'撤回尚未办理的账单审批？',content:'撤回后回到草稿，修改后需重新提交确认。',onOk:async()=>{await withdrawDocument('statement',row.id,{revision:row.revision});await this.load();if(this.detail?.id===row.id)await this.showDetail(row)}})},
    downloadTemplate() { if (!this.selectedContract) return this.$message.warning('请先选择服务合同');downloadSettlementTemplate(this.template,this.serviceConfig) },
    async importLines(file) {
      if (!this.selectedContract) { this.$message.warning('请先选择服务合同');return false }
      try { const workbook=XLSX.read(await file.arrayBuffer(),{type:'array'});const rows=XLSX.utils.sheet_to_json(workbook.Sheets[workbook.SheetNames[0]],{defval:''});const lines=readSettlementRows(rows,this.template,this.serviceConfig);if(!lines.length)throw new Error('明细为空，请填写模板后重新导入');if(lines.length>2000)throw new Error('一次最多导入2000条明细');this.form.settlementDetails.lines=lines.map(row=>({...row,lineId:String(row.lineId||row.key)}));this.$message.success('已导入 '+lines.length+' 条明细，请核对计算结果') } catch(error) {this.$message.error(error.message||'导入失败')} return false
    },
    async exportStatement(row) {
      if(!(await this.checkModuleAction({module:'finance',action:'export',label:'导出项目结算单'})))return
      const detail=(await getMonthlyStatement(row.id)).data;let details={};try{details=JSON.parse(detail.settlementDetailsJson||'{}')}catch(_){}
      details.lines=(details.lines||[]).map(line=>normalizeSettlementLine(line,detail.settlementTemplate,{serviceFeeRule:details.serviceFeeRule}))
      const schema=settlementSchema(detail.settlementTemplate || 'person_acceptance_amount',{...(details.serviceConfig || {}),serviceFeeRule:details.serviceFeeRule},details)
      const publicFields=new Set(['name','unit','quantity','unitPrice','baseAmount','fixedFeeAmount','payrollAmount','socialInsuranceAmount','housingFundAmount','commercialInsuranceAmount','amount'])
      const fields=schema.fields.filter(([key])=>publicFields.has(key) && (details.serviceConfig?.pricingMode!=='bundled'||['name','unit','quantity','unitPrice'].includes(key))).flatMap(field=>field[0]==='unitPrice'?[field,['serviceFeeTotal','服务费总额（元）']]:[field])
      if(Number(details.billQuoteVersion)===2){fields.splice(0,fields.length,...schema.fields.filter(([key])=>['name','unit','quantity','unitPrice','baseAmount','fixedFeeAmount','amount','otherFees','serviceFeeTotal','remark'].includes(key)))}
      const rows=(details.lines||[]).map(line=>Object.fromEntries(fields.map(([key,label])=>[label,key==='serviceFeeTotal'?(line.serviceFeeTotal??(Number(details.billQuoteVersion)===2?customerLineAmount(line,detail.settlementTemplate,{...(details.serviceConfig||{}),serviceFeeRule:details.serviceFeeRule}):Math.round(Number(line.quantity||0)*Number(line.unitPrice||0)*100)/100)):line[key]??''])))
      const book=XLSX.utils.book_new();const summary=[['客户',detail.customerName],['合同',detail.contractName],['项目',detail.projectName||'历史合同级账单'],['服务月份',detail.serviceMonth],['账单状态',this.statementLabels[detail.status]||detail.status],['账单金额',detail.amount],['预计付款日',detail.dueDate],['说明',detail.statementSummary||'']]
      XLSX.utils.book_append_sheet(book,XLSX.utils.aoa_to_sheet(summary),'结算汇总');XLSX.utils.book_append_sheet(book,XLSX.utils.json_to_sheet(rows),'结算明细');saveAs(new Blob([XLSX.write(book,{bookType:'xlsx',type:'array'})]),(detail.projectName||detail.contractName)+'-'+detail.serviceMonth+'结算单.xlsx')
    },
    async showDetail(row) { this.detail = (await getMonthlyStatement(row.id)).data },
    billLineTotal(row){return row.serviceFeeTotal??customerLineAmount(row,this.template,this.serviceConfig)},
    async openInvoice(row) { if (await this.checkModuleAction({ module: 'invoice', label: '办理开票' })) await this.$router.push({ path: '/finance/invoice', query: row.canInvoice ? { create: '1', sourceKey: row.sourceKey } : { review: '1', contractId: String(row.contractId), termKey: row.termKey } }) },
    async openReceipt(row) { if (await this.checkModuleAction({ module: 'receipt', label: '办理回款' })) await this.$router.push({ path: '/finance/receipt', query: row.canReceipt ? { create: '1', sourceKey: row.sourceKey } : { review: '1', contractId: String(row.contractId), termKey: row.termKey } }) },
    voidRow(row) {this.voiding={type:'statement',id:row.id,rebuild:true}},
    async documentVoided(result) {await this.load();this.$emit('changed');if(result.replacementId)await this.openForm({id:result.replacementId})},
    historySummary(event) {
      try {
        const data = JSON.parse(event.content || '{}')
        const row = data.after || data
        if (Number(row.accountingVersion) >= 2) return `${row.accountingBasisSource === 'statement' ? '客户账单' : row.accountingBasisSource === 'invoice' ? '实际开票' : '历史预计'}基数 ${this.money(row.accountingBasisAmount)} 元；成本 ${this.money(row.directCostAmount)} 元；税费 ${this.money(row.accountingTaxAmount)} 元；毛利 ${this.money(row.grossMargin)} 元；提成基数 ${this.money(row.estimatedCommissionableAmount ?? row.commissionableAmount)} 元${data.remark ? '；' + data.remark : ''}`
        return row.amount != null ? '账单金额 ' + this.money(row.amount) + ' 元；可提成基数 ' + this.money(row.commissionableAmount || 0) + ' 元' : ''
      } catch (_) { return '' }
    }
  }
}
</script>
<style scoped>
.accounting-cell small{display:block;line-height:1.5;margin-top:3px}
.toolbar { display: flex; flex-wrap: wrap; gap: 12px; margin: 18px 0; }
.toolbar .ant-input-search { width: 230px; }
.toolbar .ant-select, .toolbar .ant-calendar-picker { width: 170px; }
.toolbar > .ant-btn-primary { margin-left: auto; }
.notice { margin: 16px 0; }
.source-summary { white-space: pre-wrap; line-height: 1.8; overflow-wrap: anywhere; }
.muted { color: #8590a2; font-size: 12px; }
.row-actions { display: flex; flex-wrap: wrap; gap: 10px; }
.attachment { display: inline-block; margin: 0 16px 8px 0; }
.full { width: 100%; }
.loss-amount { color: #f5222d; }
</style>
