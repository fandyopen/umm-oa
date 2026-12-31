<template>
  <div>
    <div class="hr-heading">
      <div>
        <h2>{{ financeMode ? '工资发放与对账' : '工资核算与审批' }}</h2>
        <p>{{ financeMode ? '复核审批中的工资，批准后单个或批量登记实际付款、失败重试及差额扣回。' : '内部员工工资合并生效薪资、已确认考勤及已批准提成，核对后提交审批。' }}</p>
      </div>
      <div class="hr-payroll-actions"
        ><hr-template-downloads /><project-payroll-sources ref="projectSources" v-if="!financeMode &amp;&amp; allowed('generate')" :period="period" @generated="projectGenerated" @view="open" @regular="openRegularPayroll" /><a-button v-if="!financeMode" icon="setting" @click="openRules">计薪规则</a-button><a-button v-if="!financeMode && allowed('generate')" type="primary" @click="openGenerate('generate')">生成内部工资（含提成）</a-button
        ><a-button v-if="!financeMode && allowed('generate')" @click="openGenerate('supplement')">补发 / 扣回</a-button
        ><a-button icon="download" @click="downloadBlank">下载{{ financeMode ? '发放回执' : '工资调整' }}模板</a-button></div
      >
    </div>
    <a-spin :spinning="loading" :delay="200">
      <payroll-progress :progress="progress" :scope="progressScope">
        <a-select
          v-if="progressOptions.length > 1"
          :value="progressBatch && progressBatch.id"
          size="small"
          style="width: 185px"
          aria-label="查看批次进度"
          @change="progressId = $event"
        >
          <a-select-option v-for="row in progressOptions" :key="row.id" :value="row.id">
            #{{ row.id }} · {{ row.projectName || statusNames[row.batchType] }}
          </a-select-option>
        </a-select>
        <template v-if="!loading">
          <a-button v-if="progress.action === 'attendance' && showModuleAction('attendance')" size="small" type="primary" @click="openPayrollSource('attendance')">去考勤管理</a-button>
          <a-button v-if="progress.action === 'generate' && allowed('generate')" size="small" type="primary" @click="openGenerate('generate')">开始核算</a-button>
          <a-button v-if="progress.action === 'project' && allowed('generate')" size="small" type="primary" @click="$refs.projectSources.open()">接收项目工资</a-button>
          <a-button v-if="progress.action === 'supplement' && allowed('generate')" size="small" type="primary" @click="openGenerate('supplement')">创建差额批次</a-button>
          <a-button v-if="progress.action === 'pay' && !financeMode && showModuleAction('finance')" size="small" type="primary" @click="openFinance(progressBatch)">去工资发放</a-button>
          <a-button v-else-if="progressBatch && progress.action" size="small" type="primary" :loading="openingId === progressBatch.id" @click="open(progress.action === 'merged' ? progressBatch.mergedIntoPayrollId : progressBatch.id)">{{ progress.action === 'pay' && allowed('pay') ? '登记发放' : '查看本批工资' }}</a-button>
          <template v-if="!financeMode && (!batchType || batchType === 'regular')">
            <a-button v-if="showModuleAction('commission')" type="link" size="small" @click="openCommission">去提成核算</a-button>
            <a-button v-if="!batchType" type="link" size="small" @click="viewRegularPayroll">查看内部工资</a-button>
          </template>
        </template>
      </payroll-progress>
    </a-spin>
    <div class="hr-toolbar">
      <a-select v-model="batchType" allow-clear placeholder="全部工资类型" style="width:195px" @change="load"><a-select-option value="regular">内部工资（含提成）</a-select-option><a-select-option value="project">项目工资</a-select-option><a-select-option value="supplement">差额批次</a-select-option></a-select><a-month-picker v-model="period" format="YYYY-MM" value-format="YYYY-MM" placeholder="工资月份（留空查全部）" @change="load" /><a-button icon="reload" @click="load">刷新</a-button
      ><a-button v-if="allowed('export')" icon="export" @click="exportSummary">导出月度工资汇总</a-button>
    </div>
    <a-table :loading="loading" :data-source="batches" row-key="id" :pagination="{ pageSize: 10 }" size="middle" :scroll="{ x: 1230 }"
      ><a-table-column title="批次" data-index="id" :width="70" /><a-table-column title="工资月份" data-index="period" :width="105" /><a-table-column title="类型" data-index="batchType" :width="140"
        ><template slot-scope="v, r">{{ statusNames[v] }}{{ r.mergedIntoPayrollId ? '（并入记录）' : '' }}</template></a-table-column
      ><a-table-column title="客户 / 项目"><template slot-scope="_,r"><span v-if="r.batchType === 'project'">{{ r.customerName }}<div>{{ r.projectName }}</div></span><span v-else>内部工资</span></template></a-table-column><a-table-column title="创建时间" data-index="createTime" :width="170"><template slot-scope="value">{{ value ? String(value).replace('T', ' ').slice(0, 19) : '—' }}</template></a-table-column><a-table-column title="人数" data-index="employeeCount" :width="68" /><a-table-column title="应付实发" data-index="netAmount" :width="115"
        ><template slot-scope="v">{{ money(v) }}</template></a-table-column
      ><a-table-column title="实际已付" data-index="paidAmount" :width="115"
        ><template slot-scope="v">{{ money(v) }}</template></a-table-column
      ><a-table-column title="工资进度" data-index="status" :width="130" fixed="right"
        ><template slot-scope="v, r"
          ><a-tag :color="stageFor(r).tone === 'done' ? 'green' : stageFor(r).tone === 'warning' ? 'orange' : 'cyan'">{{ stageFor(r).title }}</a-tag>
          <div class="hr-note">{{ statusNames[v] }}<span v-if="r.mergedIntoPayrollId"> · #{{ r.mergedIntoPayrollId }}</span></div>
          <pending-workflow :record="r" /></template
        ></a-table-column
      ><a-table-column title="操作" fixed="right" :width="160"
        ><template slot-scope="_, r"
          ><a-button type="link" :loading="openingId === r.id" @click="open(r.id)">{{ financeMode && stageFor(r).action === 'pay' && allowed('pay') ? '办理发放' : r.mergedIntoPayrollId ? '查看合并前提成' : '查看工资表' }}</a-button><a-button v-if="!financeMode && r.batchType === 'commission' && ['draft', 'rejected'].includes(r.status) && !r.published && Number(r.paidAmount) === 0 && Number(r.linkedCommissionBatchCount) === 1 && showModuleAction('commission', 'payroll')" type="link" :loading="busy" @click="consolidateLegacyCommission(r)">并入常规工资</a-button><a-button v-if="!financeMode && r.batchType === 'regular' && ['draft', 'rejected'].includes(r.status) && !r.published && Number(r.paidAmount) === 0 && allowed('generate') && (!Number(r.linkedCommissionBatchCount) || showModuleAction('commission', 'payroll'))" type="link" @click="voidPayrollDraft(r)">作废草稿</a-button><business-record-delete kind="payroll" :record="r" @deleted="payrollDeleted" /></template
        ></a-table-column
      ></a-table
    >
    <a-drawer
      :visible="!!detail"
      :title="detail ? detail.period + ' 工资表 · #' + detail.id + ' · 版本 ' + detail.revision : ''"
      width="min(1500px, 96vw)"
      :body-style="{ height: 'calc(100% - 55px)', overflowY: 'auto' }"
      destroy-on-close
      @close="closePayroll"
    >
      <div v-if="detail" class="payroll-sheet">
      <payroll-progress :progress="stageFor(detail)" :scope="statusNames[detail.batchType]">
        <a-button v-if="!financeMode && stageFor(detail).action === 'pay' && showModuleAction('finance')" type="primary" size="small" @click="openFinance(detail)">去工资发放</a-button>
      </payroll-progress>
      <div class="hr-heading">
        <div>
          <a-alert v-if="financeMode && detail.status==='approving'" type="info" show-icon message="工资审批中，金额已锁定。请在我的待办通过或退回，批准后才允许登记发放。" /><a-button v-if="financeMode && detail.status==='approving'" type="link" @click="openPayrollTasks">前往我的待办</a-button>
          <span class="hr-note">{{ statusNames[detail.status] }}</span><pending-workflow :record="detail" /><a-tag :color="detail.published ? 'green' : undefined">{{ detail.published ? '工资条已发布' : '工资条未发布' }}</a-tag>
          <a-tag :color="allVerified ? 'green' : 'orange'" class="tw-ml-2">{{ allVerified ? '本期已核对' : '待核对' }} · {{ verifiedCount }}/{{ items.length }} 人</a-tag>
        </div>
        <a-space
          ><a-button v-if="allowed('export')" icon="export" @click="exportRows">{{ financeMode ? '导出发放对账' : '导出工资表（可回传）' }}</a-button
          ><a-button v-if="!financeMode && editable && allowed('edit') && detail.batchType !== 'project'" @click="startImport">上传调整工资表</a-button
          ><a-button v-if="!financeMode && editable && allowed('generate') && detail.batchType === 'regular'" @click="openGenerate('recalculate')">重新核算</a-button></a-space
        >
      </div>
      <a-alert
        v-if="detail.attendanceChanged || detail.sourcesChanged"
        type="warning"
        show-icon
        message="引用的薪资标准、任职资料或考勤已有更新版本。草稿需重新核算，已批准或已发工资通过更正、差额批次处理，历史金额不会自动变化。"
        class="tw-mb-4"
      />
      <a-alert
        v-if="!financeMode && detail.batchType === 'regular'"
        type="info"
        show-icon
        class="tw-mb-4"
        message="已批准提成与本月工资衔接"
      >
        <template slot="description">
          <div class="tw-flex tw-flex-wrap tw-items-center tw-gap-2">
            <span>生成工资时自动引用当月已批准、未入薪的提成。后续批准的提成可点击同步，保留来源且不会重复累加；同步后请重新核对工资与个税。工资已提交或批准后通过补发／扣回处理。</span>
            <a-button v-if="editable && allowed('generate') && (detail.pendingCommissions || []).length" size="small" type="primary" :loading="busy" @click="syncCommissions">同步已批准提成（{{ detail.pendingCommissions.length }} 批）</a-button>
            <a-button v-if="showModuleAction('commission')" size="small" @click="openCommission">去提成核算</a-button>
          </div>
        </template>
      </a-alert>
      <a-alert v-if="detail.batchType === 'project'" type="info" show-icon class="tw-mb-4" :message="'项目工资 · '+detail.rules.customerName+' / '+detail.rules.projectName+(projectDetailed?'':'。历史核定实发口径，个税仅登记，不再次扣减。')" /><template v-if="detail.batchType === 'regular'">
        <a-alert v-if="detail.rulesChanged" type="info" show-icon message="公司计薪规则已有新版本，本批次仍使用保存的原规则。需要更新时，请在重新核算中选择本月适用规则；已批准工资按更正或差额批次处理。" class="tw-mb-4" />
        <a-collapse class="tw-mb-4"><a-collapse-panel key="rules" :header="'本批次计薪规则：' + ruleLabel(detail.rules)">
          <a-descriptions bordered :column="2" size="small"><a-descriptions-item v-for="f in ruleFields" :key="f.key" :label="f.label">{{ detail.rules[f.key] }}</a-descriptions-item></a-descriptions>
        </a-collapse-panel></a-collapse>
      </template>
      <div class="hr-metrics">
        <div>
          <span>{{ detail.batchType === 'project' && !projectDetailed ? '核定实发总额' : '本期应发' }}</span><strong>{{ money(gross) }}</strong>
        </div>
        <div>
          <span>本期实发</span><strong>{{ money(detail.netAmount) }}</strong>
        </div>
        <div>
          <span>实际已付</span><strong>{{ money(detail.paidAmount) }}</strong>
        </div>
        <div>
          <span>剩余应付 / 扣回</span><strong>{{ money(Number(detail.netAmount) - Number(detail.paidAmount)) }}</strong>
        </div>
      </div>
      <div v-if="canBatchPay" class="hr-toolbar">
        <a-checkbox :checked="allPaymentSelected" :indeterminate="somePaymentSelected" :disabled="!payableItems.length" @change="selectAllPayments">全选可登记员工</a-checkbox>
        <a-button type="primary" icon="form" :disabled="!selectedPayableItems.length" @click="$refs.batchPayment.open(detail, selectedPayableItems)">批量登记发放{{ selectedPayableItems.length ? '（' + selectedPayableItems.length + '人）' : '' }}</a-button>
        <span class="hr-note">先勾选员工，每人填写实际流水号；同一批次可共用付款日期和凭证。</span>
      </div>
      <div v-if="!financeMode" class="hr-toolbar">
        <a-button v-if="editable && allowed('edit') && accountChanges.length" @click="openAccountSync">同步最新收款账户（{{ accountChanges.length }} 人）</a-button><a-button v-if="editable && detail.batchType === 'project' && allowed('edit')" @click="openReason('return-source')">退回项目经办</a-button><a-button v-if="editable && allowed('submit')" type="primary" @click="submit">提交工资审批</a-button><a-button v-if="detail.status === 'approved' && allowed('publish') && !detail.published" type="primary" @click="action('publish')">发布工资条</a-button><a-tag v-else-if="detail.status === 'approved' && detail.published" color="green">工资条已发布</a-tag
        ><a-button v-if="detail.status === 'approved' && allowed('edit')" @click="openReason('reopen')">撤销批准并更正</a-button><span class="hr-note">个税及个人承担项目不自动推算，需核对后才可提交。</span>
      </div>
      <div v-if="canBatchVerify" class="hr-toolbar">
        <a-checkbox :checked="allVerifySelected" :indeterminate="someVerifySelected" :disabled="!verifiableItems.length" @change="selectAllVerify">全选待核对</a-checkbox>
        <a-button type="primary" :disabled="!selectedVerifyItems.length" @click="confirmBatchVerify">批量核对{{ selectedVerifyItems.length ? '（' + selectedVerifyItems.length + '人）' : '' }}</a-button>
      </div>
      <a-alert v-if="!financeMode && editable && accountChanges.length" type="warning" show-icon :message="'有 ' + accountChanges.length + ' 人的收款账户与员工档案不一致，请点击“同步最新收款账户”预览并确认。同步后请在提交工资审批时再次核对。'" class="tw-mb-4" />
      <a-alert v-if="!financeMode && editable" :type="accountChanges.length || detail.attendanceChanged || detail.sourcesChanged ? 'warning' : allVerified ? 'success' : 'info'" show-icon :message="verificationMessage" class="tw-mb-4" />
      <a-table class="payroll-employees" :key="detail.id" :data-source="items" row-key="id" :pagination="{ pageSize: 15 }" :scroll="{ x: payrollTableWidth }" size="small"
        ><a-table-column v-if="canBatchVerify" fixed="left" :width="52"
          ><template slot-scope="_, r"><a-checkbox :checked="selectedVerifyIds.includes(r.id)" :disabled="Number(r.verified) === 1" @change="toggleVerify(r, $event)" /></template>
        ></a-table-column><a-table-column v-if="canBatchPay" fixed="left" :width="52"
          ><template slot-scope="_, r"><a-checkbox :checked="selectedPaymentIds.includes(r.id)" :disabled="!isPayable(r)" @change="togglePayment(r, $event)" /></template>
        ></a-table-column><a-table-column title="员工" fixed="left" :width="150"
          ><template slot-scope="_, r"
            ><a @click="showItem(r)">{{ r.employeeName }}</a>
            <div class="hr-note">{{ r.employeeNo }}</div></template
          ></a-table-column
        ><a-table-column title="部门" data-index="deptName" :width="140" /><a-table-column v-if="detail.batchType==='project'" title="个税承担方" :width="140"><template slot-scope="_,r">{{ r.companyBearsIncomeTax===true ? '本公司承担' : '员工承担' }}</template></a-table-column><a-table-column v-for="f in amountFields" :key="f.key" :title="f.label" :data-index="f.key" :width="115"
          ><template slot-scope="v, r"><template v-if="f.key === 'tax'"><a v-if="!financeMode && editable && allowed('edit')" @click="openTax(r)">{{ money(v) }}</a><span v-else>{{ money(v) }}</span></template><template v-else>{{ money(v) }}</template></template></a-table-column
        ><a-table-column title="核对" fixed="right" :width="90"
          ><template slot-scope="_, r"><a-tag :color="Number(r.verified) === 1 ? 'green' : 'orange'">{{ Number(r.verified) === 1 ? '已核对' : '待核对' }}</a-tag></template></a-table-column
        ><a-table-column title="操作" fixed="right" :width="210"
          ><template slot-scope="_, r"
            ><a-button v-if="canBatchVerify && Number(r.verified) !== 1" type="link" @click="confirmItemVerify(r)">核对</a-button><a-button v-if="detail.status === 'approved' && allowed('pay') && Number(r.netAmount) !== Number(r.paidAmount)" type="link" @click="openPay(r)">登记发放</a-button
              ><a-button v-if="!financeMode && editable && allowed('edit') && ['regular', 'supplement','project'].includes(detail.batchType)" type="link" @click="openItemAdjustment(r)">调整</a-button><a-button type="link" @click="showItem(r)">明细</a-button></template
          ></a-table-column
        ></a-table
      >
      </div>
    </a-drawer>
    <a-modal v-model="generateVisible" centered :body-style="{ maxHeight: 'calc(100vh - 150px)', overflowY: 'auto' }" :mask-closable="!busy" :closable="!busy" :keyboard="!busy" :cancel-button-props="{ props: { disabled: busy } }" :title="generateMode === 'supplement' ? '创建补发或扣回批次' : generateMode === 'recalculate' ? '重新核算内部工资（含提成）' : '生成内部工资（含提成）'" :confirm-loading="busy" :ok-button-props="{ props: { disabled: generateLoading || generateLoadFailed } }" width="700px" @ok="generate"
      ><a-alert type="info" show-icon message="公司计薪规则按工资月份自动引用，无须每月重复填写。薪资使用本月月底之前最新已确认标准；本月入职、离职或任职中断的员工，需要有同月且包含该员工的已确认每日考勤记录才能计算工资。" class="tw-mb-4" /><a-form-model layout="vertical"
        ><a-alert v-if="generateMode !== 'supplement'" type="info" show-icon class="tw-mb-4" message="本月已批准、尚未入薪的提成会自动合并到内部工资，无须另建提成工资表。草稿及审批中的提成需先完成提成审批。"
        /><a-form-model-item label="工资月份"><a-month-picker v-model="generateForm.period" :allow-clear="false" :disabled="generateMode === 'recalculate' || busy" format="YYYY-MM" value-format="YYYY-MM" @change="loadGenerateData" class="tw-w-full" /></a-form-model-item
        ><a-form-model-item v-if="generateMode !== 'supplement'" label="已确认月度考勤"
          ><a-select v-model="generateForm.attendanceId" :disabled="busy" @change="clearGenerateError"
            ><a-select-option v-for="a in attendanceBatches" :key="a.id" :value="a.id">{{ a.period }} · 批次 #{{ a.id }}</a-select-option></a-select
          ></a-form-model-item
        >
        <template v-if="generateMode !== 'supplement'">
          <a-form-model-item v-if="generateMode === 'recalculate'" label="重新核算使用的计薪规则">
            <a-radio-group v-model="generateForm.ruleSource" @change="applyGenerateRules"><a-radio value="original">沿用原批次规则</a-radio><a-radio value="company">采用本月适用规则</a-radio></a-radio-group>
          </a-form-model-item>
          <a-spin :spinning="generateLoading">
            <a-alert v-if="generateLoadFailed" type="error" show-icon message="考勤或计薪规则加载失败，请重试" class="tw-mb-4" />
            <a-button v-if="generateLoadFailed" @click="loadGenerateData">重新加载</a-button>
            <template v-else-if="generateForm.rules && Object.keys(generateForm.rules).length">
              <p>{{ ruleLabel(generateForm.rules) }}</p>
              <a-descriptions bordered :column="2" size="small" class="tw-mb-4"><a-descriptions-item v-for="f in ruleFields" :key="f.key" :label="f.label">{{ generateForm.rules[f.key] }}</a-descriptions-item></a-descriptions>
            </template>
            <a-alert v-else-if="!generateLoading" type="warning" show-icon message="本月尚无适用计薪规则。请先设置公司规则和生效月份，再生成工资。" class="tw-mb-4" />
          </a-spin>
          <a-button v-if="allowed('rule_manage')" type="link" @click="openRules">{{ companyRule ? '维护公司计薪规则' : '设置公司计薪规则' }}</a-button>
        </template>
        <a-form-model-item v-if="generateMode !== 'generate'" label="补发、扣回或重算原因"><a-textarea v-model="generateForm.reason" :max-length="1000" /></a-form-model-item
        ><a-alert v-if="generateMode === 'recalculate'" type="warning" message="重算将生成新的核算快照，当前人工调整会清除并留存历史。请先导出保存需要保留的调整。" /></a-form-model
    >
      <div v-if="generateError" ref="generateError" class="payroll-validation" role="alert">
        <a-alert type="error" show-icon :message="generateError" />
        <template v-if="generateIssues.length">
          <div class="hr-toolbar">
            <span>请核对下列员工资料，薪资标准需审批生效后再核算。</span>
            <a-button v-if="showModuleAction('employees')" size="small" @click="openPayrollSource('employees')">去员工档案</a-button>
            <a-button v-if="showModuleAction('attendance')" size="small" @click="openPayrollSource('attendance')">去考勤管理</a-button>
          </div>
          <a-table size="small" :data-source="generateIssues" :pagination="false" :scroll="{ y: 220 }" row-key="employeeNo">
            <a-table-column title="员工编号" data-index="employeeNo" :width="115" />
            <a-table-column title="姓名" data-index="employeeName" :width="100" />
            <a-table-column title="需处理的问题" data-index="reason" />
          </a-table>
        </template>
      </div>
    </a-modal>
    <payroll-batch-payment ref="batchPayment" @done="batchPaymentsDone" />
    <payroll-rules v-if="!financeMode" ref="payrollRules" :period="generateVisible ? generateForm.period : period" :can-manage="allowed('rule_manage')" @saved="rulesSaved" />
    <a-modal v-model="accountSyncVisible" title="同步最新收款账户" width="900px" ok-text="确认同步" :confirm-loading="busy" :ok-button-props="{ props: { disabled: busy || !accountSyncChanges.length } }" @ok="saveAccountSync">
      <a-alert type="warning" show-icon :message="'以下 ' + accountSyncChanges.length + ' 人的账户信息将更新为员工档案中的最新值，仅这些人员恢复为待核对。工资金额和个税保持不变。'" class="tw-mb-4" />
      <a-table :data-source="accountSyncRows" row-key="key" :pagination="false" size="small">
        <a-table-column title="员工" :width="150"><template slot-scope="_, row">{{ row.employeeName }}<div class="hr-note">{{ row.employeeNo }}</div></template></a-table-column>
        <a-table-column title="变更字段" data-index="label" :width="110" />
        <a-table-column title="本批次原值" :width="220"><template slot-scope="_, row">{{ row.before || '未填写' }}</template></a-table-column>
        <a-table-column title="档案最新值" :width="220"><template slot-scope="_, row">{{ row.after || '未填写' }}</template></a-table-column>
      </a-table>
    </a-modal>
    <a-modal v-model="taxVisible" title="填写 / 修改个税" :confirm-loading="busy" :ok-button-props="{ props: { disabled: busy } }" @ok="saveTax">
      <p>{{ taxItem.employeeName }} · {{ taxItem.employeeNo }}</p>
      <a-alert type="info" show-icon :message="taxItem.companyBearsIncomeTax===true ? '本期个税由公司承担，不从员工工资扣除；按财务核定金额录入，修改后重新核对。' : detail && detail.batchType==='project' && !projectDetailed ? '历史项目工资保留已核定实发，税额仅补录已扣个税，不再次扣款。' : '本期个税默认0，按实际申报结果录入并从应发中扣除；修改后重新核对。'" class="tw-mb-4" />
      <a-form-model layout="vertical"><a-form-model-item label="本期个税（元）"><a-input-number v-model="taxForm.tax" :min="0" :precision="2" class="tw-w-full" placeholder="默认0" /></a-form-model-item><a-form-model-item label="填写依据 / 修改原因（选填）"><a-textarea v-model="taxForm.reason" :rows="3" :max-length="1000" placeholder="可补充填写依据或修改原因" /></a-form-model-item></a-form-model>
    </a-modal>
    <a-modal v-model="adjustmentVisible" title="调整员工本期工资" :confirm-loading="busy" :ok-button-props="{ props: { disabled: busy } }" width="620px" @ok="saveItemAdjustment">
      <template v-if="adjustmentItem && detail">
        <p>{{ adjustmentItem.employeeName }} · {{ adjustmentItem.employeeNo }} · {{ detail.period }} 工资</p>
        <a-alert v-if="adjustmentItem.commissionSources && adjustmentItem.commissionSources.length" type="info" show-icon :message="'提成核算来源 ' + money(adjustmentItem.commissionSources.reduce((sum, source) => sum + Number(source.amount || 0), 0)) + ' 元。此处修改只形成当前工资批次的修正差额，不改写已批准的提成核算；再次同步时会保留该差额。'" class="tw-mb-4" />
        <a-form-model layout="vertical">
          <template v-if="projectDetailed"><a-alert type="info" show-icon :message="adjustmentForm.companyBearsIncomeTax===true ? '本期个税由公司承担，不从员工约定工资扣除；承担方式沿用已核定业务资料。' : '本期个税由员工承担，从应发工资中扣除。'" /><a-form-model-item v-for="field in projectCostFields" :key="field[0]" :label="(field[0]==='grossPay'&&adjustmentForm.companyBearsIncomeTax===true?'约定工资':field[1])+'（元）'"><a-input-number v-model="adjustmentForm[field[0]]" :min="field[0]==='wageAdjustment'?undefined:0" :precision="2" class="tw-w-full" /></a-form-model-item><a-checkbox v-model="adjustmentForm.allocationConfirmed">同月多个项目的社保、公积金、个税已确认按月分摊</a-checkbox></template>
          <template v-else>
          <a-form-model-item v-if="detail.batchType !== 'project'" label="奖金（元）"><a-input-number v-model="adjustmentForm.bonus" :min="0" :precision="2" class="tw-w-full" /></a-form-model-item>
          <a-form-model-item v-if="detail.batchType !== 'project'" label="提成（元）"><a-input-number v-model="adjustmentForm.commission" :min="0" :precision="2" class="tw-w-full" /></a-form-model-item>
          <a-form-model-item label="本期调整（元）"><a-input-number v-model="adjustmentForm.adjustment" :precision="2" class="tw-w-full" /></a-form-model-item>
          <a-form-model-item v-if="detail.batchType !== 'project'" label="其他扣款（元）"><a-input-number v-model="adjustmentForm.deduction" :min="0" :precision="2" class="tw-w-full" /></a-form-model-item>
          <a-form-model-item label="个税（元）"><a-input-number v-model="adjustmentForm.tax" :min="0" :precision="2" class="tw-w-full" /></a-form-model-item>
          <a-form-model-item v-if="detail.batchType !== 'project'" label="个人承担（元）"><a-input-number v-model="adjustmentForm.contribution" :min="0" :precision="2" class="tw-w-full" /></a-form-model-item>
          </template><a-form-model-item :label="detail.batchType==='project'?'调整说明（选填）':'调整原因（必填）'"><a-textarea v-model="adjustmentForm.reason" :rows="3" :max-length="1000" /></a-form-model-item>
        </a-form-model>
      </template>
    </a-modal>
    <a-modal v-model="reasonVisible" title="核对或更正说明" :confirm-loading="busy" @ok="saveReason"><a-textarea v-model="reason" :rows="4" :max-length="1000" placeholder="请填写核对依据或更正原因" /></a-modal>
    <a-modal v-model="payVisible" title="登记实际工资付款 / 扣回" :confirm-loading="busy" @ok="savePay"
      ><a-alert type="info" show-icon message="此操作登记线下真实结果，不发起银行转账。成功需上传凭证，失败需填写原因；重试不会重复累计成功金额。" class="tw-mb-4" /><a-form-model layout="vertical"
        ><a-form-model-item label="员工与收款账户"
          ><span>{{ payItem.employeeName }} · {{ payItem.bankName }} · {{ payItem.bankAccount }}</span></a-form-model-item
        ><a-form-model-item label="本次金额（扣回填负数）"><a-input-number v-model="payForm.amount" :precision="2" class="tw-w-full" /></a-form-model-item
        ><a-form-model-item label="实际日期"><a-date-picker v-model="payForm.paymentDate" format="YYYY-MM-DD" value-format="YYYY-MM-DD" class="tw-w-full" /></a-form-model-item
        ><a-form-model-item label="结果"
          ><a-select v-model="payForm.status"><a-select-option value="paid">成功</a-select-option><a-select-option value="failed">失败</a-select-option></a-select></a-form-model-item
        ><a-form-model-item label="银行流水号 / 失败单号"><a-input v-model="payForm.referenceNo" :max-length="128" /></a-form-model-item
        ><a-form-model-item label="备注 / 失败原因"><a-textarea v-model="payForm.reason" :max-length="1000" /></a-form-model-item
        ><a-upload :before-upload="paymentFile" :show-upload-list="false"><a-button icon="upload">上传私有凭证</a-button></a-upload
        ><span class="hr-note">{{ payForm.fileName }}</span></a-form-model
      ></a-modal
    >
    <a-drawer :visible="!!selectedItem" title="工资核算与发放明细" width="min(1000px,94vw)" @close="selectedItem = null"
      ><template v-if="selectedItem"
        ><h3>{{ selectedItem.employeeName }} · {{ selectedItem.employeeNo }}</h3>
        <a-descriptions bordered :column="2"
          ><a-descriptions-item v-for="f in amountFields" :key="f.key" :label="f.label">{{ money(selectedItem[f.key]) }}</a-descriptions-item
          ><a-descriptions-item label="个税填写说明">{{ selectedItem.taxReason || '—' }}</a-descriptions-item
          ><a-descriptions-item label="个税填写人 / 时间">{{ selectedItem.taxOperatorId || '—' }} / {{ selectedItem.taxUpdateTime || '—' }}</a-descriptions-item
          ><a-descriptions-item label="开户人">{{ selectedItem.accountName }}</a-descriptions-item
          ><a-descriptions-item label="银行">{{ selectedItem.bankName }}</a-descriptions-item
          ><a-descriptions-item label="银行卡号">{{ selectedItem.bankAccount }}</a-descriptions-item
          ><a-descriptions-item label="核对说明">{{ selectedItem.reason || '—' }}</a-descriptions-item><a-descriptions-item v-if="Number(selectedItem.commissionManualDelta) !== 0" label="提成修正差额">{{ money(selectedItem.commissionManualDelta) }} · {{ selectedItem.commissionManualReason || '—' }}</a-descriptions-item></a-descriptions
        >
        <h3 class="hr-section-title">计薪分段快照</h3>
        <template v-if="selectedItem.commissionSources && selectedItem.commissionSources.length">
          <h3>提成业务来源</h3>
          <a-alert type="info" show-icon message="下方显示已批准的提成来源。当前工资草稿可记录单独的提成修正差额；再次覆盖同步时会保留该修正，原提成核算历史不变。" />
          <a-table :data-source="selectedItem.commissionSources" row-key="id" :pagination="false" size="small">
            <a-table-column title="核算批次" data-index="batchId" /><a-table-column title="客户" data-index="customerName" /><a-table-column title="职位" data-index="jobTitle" /><a-table-column title="候选人" data-index="talentName" />
            <a-table-column title="贡献"><template slot-scope="_, r">{{ departmentRoleName(r.side) }}</template></a-table-column>
            <a-table-column title="本次提成 / 扣回"><template slot-scope="_, r">{{ money(r.amount) }}</template></a-table-column>
          </a-table>
        </template>
        <a-table :columns="segmentColumns" :data-source="selectedItem.snapshot.segments || []" :row-key="(_, index) => index" :pagination="false" size="small" />
        <h3 class="hr-section-title">付款与失败记录</h3>
        <a-table :data-source="selectedItem.payments" row-key="id" :pagination="false" size="small"
          ><a-table-column title="日期" data-index="paymentDate" /><a-table-column title="金额" data-index="amount" /><a-table-column title="结果" data-index="status"
            ><template slot-scope="v">{{ statusNames[v] }}</template></a-table-column
          ><a-table-column title="流水号" data-index="referenceNo" /><a-table-column title="凭证"
            ><template slot-scope="_, r"><a v-if="r.attachmentId" @click="downloadFile(r.attachmentId)">下载</a></template></a-table-column
          ></a-table
        ></template
      ></a-drawer
    >
    <hr-excel-import
      v-if="importType"
      :visible="!!importType"
      :type="importType"
      :extra="importExtra"
      :template-rows="exportRecords"
      :preview-api="importType === 'payroll' ? previewImport : undefined"
      :commit-api="commitImport"
      @close="importType = ''"
      @done="importDone"
    />
  </div>
</template>
<script>
import ProjectPayrollSources from './ProjectPayrollSources.vue'
import PayrollProgress from './PayrollProgress.vue'
import { payrollProgress } from './payrollProgress.js'
import { withModuleContexts } from '/src/utils/moduleContext.js'
import { hr } from '/src/api/enterprise/hr.js'
import { commission } from '/src/api/eos/crm/commission.js'
import { departmentRoleName } from '/src/views/eos/crm/finance/departmentRules.js'
import PayrollRules from './PayrollRules.vue'
import { payrollRuleFields, payrollRuleLabel } from './payrollRules.js'
import HrTemplateDownloads from '/src/components/HrTemplateDownloads/index.vue'
import { payrollReportEntries, payrollSummary } from './reports.js'
import HrExcelImport from '/src/components/HrExcelImport/index.vue'
import { exportTemplate, exportWorkbook } from './templates.js'
import { money, statusNames, newToken, fileBody } from './hrShared.js'
import { saveAs } from 'file-saver'
import PayrollBatchPayment from './PayrollBatchPayment.vue'
import { employeeCostFields } from '../../eos/crm/finance/employeeCosts.js'
export default {
  name: 'PayrollWorkspace',
  components: { PayrollProgress, ProjectPayrollSources, HrExcelImport, HrTemplateDownloads, PayrollRules, PayrollBatchPayment },
  props: { financeMode: Boolean },
  mixins: [withModuleContexts({
    payroll: { component: 'enterprise/hr/payroll', label: '工资管理' },
    finance: { component: 'eos/crm/finance/payroll', label: '工资发放' },
    commission: { component: 'eos/crm/finance/commission', label: '提成核算' },
    employees: { component: 'enterprise/hr/employees', label: '员工档案' },
    attendance: { component: 'enterprise/hr/attendance', label: '考勤管理' }
  })],
  data: () => ({
    projectCostFields:employeeCostFields,
    batchType: undefined,
    period: new Date().toLocaleDateString('sv-SE').slice(0, 7),
    batches: [],
    loadVersion: 0,
    progressId: null,
    progressAttendance: null,
    loadFailed: false,
    detail: null,
    openingId: null,
    generateError: '',
    generateIssues: [],
    loading: false,
    busy: false,
    generateVisible: false,
    generateMode: 'generate',
    generateForm: { rules: {} },
    companyRule: null,
    generateLoading: false,
    generateLoadFailed: false,
    generateRequest: 0,
    attendanceBatches: [],
    reasonVisible: false,
    reason: '',
    reasonAction: '',
    payVisible: false,
    payForm: {},
    payItem: {},
    taxVisible: false,
    taxForm: {},
    taxItem: {},
    adjustmentVisible: false,
    adjustmentForm: {},
    adjustmentItem: null,
    accountSyncVisible: false,
    accountSyncChanges: [],
    accountSyncToken: '',
    accountSyncRevision: null,
    selectedItem: null,
    importType: '',
    importExtra: {},
    selectedPaymentIds: [],
    selectedVerifyIds: [],
    statusNames,
    ruleFields: payrollRuleFields,
    amountFieldOptions: [
      { key: 'baseAmount', label: '基本工资' },
      { key: 'allowance', label: '固定补贴' },
      { key: 'overtime', label: '加班工资' },
      { key: 'bonus', label: '奖金' },
      { key: 'commission', label: '提成' },
      { key: 'adjustment', label: '本期调整' },
      { key: 'grossAmount', label: '应发' },
      { key: 'deduction', label: '其他扣款' },
      { key: 'tax', label: '个税' },
      { key: 'contribution', label: '个人承担' },
      { key: 'netAmount', label: '实发' },
      { key: 'paidAmount', label: '实际已付' }
    ],
    segmentColumns: [
      { title: '日期', dataIndex: 'date' },
      { title: '开始', dataIndex: 'from' },
      { title: '结束', dataIndex: 'to' },
      { title: '薪资版本', dataIndex: 'salaryId' },
      { title: '计薪小时', dataIndex: 'paidHours' },
      { title: '基本工资', dataIndex: 'baseAmount' }
    ]
  }),
  computed: {
    progressOptions() {
      if (!this.period) return []
      return this.batches.filter(row => row.period === this.period && !row.mergedIntoPayrollId &&
        (this.financeMode || row.batchType === (this.batchType || 'regular')))
    },
    progressBatch() {
      return this.progressOptions.find(row => row.id === this.progressId) ||
        this.progressOptions.find(row => this.stageFor(row).action === 'pay') ||
        this.progressOptions.find(row => this.stageFor(row).tone !== 'done') || this.progressOptions[0]
    },
    progressScope() {
      const row = this.progressBatch
      const type = row?.batchType || this.batchType || (!this.financeMode && this.period ? 'regular' : '')
      const label = type === 'regular' ? '内部工资' : this.statusNames[type]
      return [this.period, label, row ? '#' + row.id : ''].filter(Boolean).join(' · ')
    },
    progress() {
      if (this.loading) return { ...payrollProgress({ type: this.batchType }), title: '正在读取进度', hint: '' }
      return payrollProgress({ batch: this.progressBatch, type: this.batchType, attendance: this.progressAttendance,
        period: this.period, finance: this.financeMode, unavailable: this.loadFailed })
    },
    amountFields() { if(this.detail?.batchType!=='project')return this.amountFieldOptions;return this.projectDetailed?[{key:'grossAmount',label:this.detail.rules?.companyBearsIncomeTax===true?'约定工资合计':'应发合计'},{key:'employeeSocial',label:'个人社保（含医保）'},{key:'employeeFund',label:'个人公积金'},{key:'tax',label:'个税总额'},{key:'employeeIncomeTax',label:'员工承担个税'},{key:'companyIncomeTax',label:'公司承担个税'},{key:'netAmount',label:'实发'},{key:'paidAmount',label:'实际已付'},{key:'laborCost',label:'用工成本'}]:[{key:'importedNetAmount',label:'原核定实发'},{key:'manualAdjustment',label:'本期调整'},{key:'tax',label:'已扣个税（登记）'},{key:'netAmount',label:'实发'},{key:'paidAmount',label:'实际已付'}] },
    projectDetailed(){return this.detail?.batchType==='project' && Number(this.detail.rules?.employeeCostVersion)===2},
    contextKey() {
      return this.financeMode ? 'finance' : 'payroll'
    },
    editable() {
      return ['draft', 'rejected'].includes(this.detail?.status)
    },
    verifiedCount() {
      return this.items.filter(r => Number(r.verified) === 1).length
    },
    canBatchVerify() {
      return !this.financeMode && this.editable && (this.allowed('edit') || this.allowed('submit'))
    },
    verifiableItems() {
      return this.items.filter(row => Number(row.verified) !== 1)
    },
    selectedVerifyItems() {
      const selected = new Set(this.selectedVerifyIds.map(String))
      return this.verifiableItems.filter(row => selected.has(String(row.id)))
    },
    allVerifySelected() {
      return this.verifiableItems.length > 0 && this.selectedVerifyItems.length === this.verifiableItems.length
    },
    someVerifySelected() {
      return this.selectedVerifyItems.length > 0 && !this.allVerifySelected
    },
    allVerified() {
      return this.items.length > 0 && this.verifiedCount === this.items.length
    },
    canBatchPay() { return this.detail?.status === 'approved' && this.allowed('pay') },
    payableItems() { return this.items.filter(row => this.isPayable(row)) },
    selectedPayableItems() { return this.payableItems.filter(row => this.selectedPaymentIds.includes(row.id)) },
    allPaymentSelected() { return this.payableItems.length > 0 && this.selectedPaymentIds.length === this.payableItems.length },
    somePaymentSelected() { return this.selectedPaymentIds.length > 0 && !this.allPaymentSelected },
    payrollTableWidth() {
      const selectionWidth = this.canBatchPay || this.canBatchVerify ? 52 : 0
      return selectionWidth + 150 + 140 + (this.detail?.batchType==='project'?140:0) + this.amountFields.length * 115 + 90 + 210
    },
    accountChanges() {
      return this.detail?.accountChanges || []
    },
    accountSyncRows() {
      const labels = { accountName: '开户人', bankName: '开户银行', bankAccount: '银行卡号' }
      return this.accountSyncChanges.flatMap(change => Object.entries(labels).filter(([key]) => change.before[key] !== change.after[key]).map(([key, label]) => ({ key: change.itemId + '-' + key, employeeName: change.employeeName, employeeNo: change.employeeNo, label, before: change.before[key], after: change.after[key] })))
    },
    verificationMessage() {
      if (this.allVerified) {
        if (this.detail.attendanceChanged || this.detail.sourcesChanged) return '本期已完成核对，但薪资、任职资料或考勤已有变化，请先重新核算后再提交工资审批。'
        if (this.accountChanges.length) return '本期已完成核对，但收款账户已有变化，请先同步最新收款账户并重新核对变更人员。'
        return '本期 ' + this.items.length + ' 人已核对；提交时仍会请你确认个税与本期项目，并记录本次确认。'
      }
      return '个税默认0，按实际申报结果修改。当前已核对 ' + this.verifiedCount + '/' + this.items.length + ' 人；点击提交后会确认你已核对个税、个人承担及本期调整项目。'
    },
    items() {
      return (this.detail?.rows || []).map(row => ({ ...row.snapshot,...(row.snapshot.projectWage||{}),...row,manualAdjustment:row.snapshot.netOnly?Number(row.snapshot.projectManualAdjustment||0):row.manualAdjustment, employeeName: row.snapshot.nickName, remainingAmount: Number(row.netAmount) - Number(row.paidAmount) }))
    },
    gross() {
      return this.items.reduce((sum, row) => sum + Number(row.grossAmount), 0)
    },
    exportRecords() {
      return this.items.map(row => ({ ...row, tax: row.tax ?? 0, taxStatus: Number(row.taxEntered) === 1 ? '已填写' : '默认0', batchId: this.detail.id, period: this.detail.period, revision: this.detail.revision }))
    }
  },
  mounted() {
    this.applyLocation()
  },
  activated() {
    if (this.loadVersion && !this.loading && !this.detail) this.load()
  },
  watch: {
    '$route.fullPath'() {
      if (this.$route.path === (this.financeMode ? '/finance/payroll' : '/hr/payroll')) this.applyLocation()
    }
  },
  methods: {
    stageFor(batch) {
      return payrollProgress({ batch })
    },
    applyLocation() {
      const { period, payrollId, projectSources, attendanceId } = this.$route.query
      if (/^\d{4}-\d{2}$/.test(String(period || ''))) this.period = String(period)
      if (payrollId || attendanceId) this.batchType = attendanceId ? 'regular' : undefined
      if (!payrollId) this.detail = null
      this.load()
      if (Number(payrollId)) this.open(Number(payrollId))
      if (projectSources === '1') this.$nextTick(() => this.$refs.projectSources?.open())
    },
    async openFinance(row) {
      if (!(await this.checkModuleAction({ module: 'finance', label: '工资发放' }))) return
      this.detail = null
      return this.$router.push({ path: '/finance/payroll', query: { period: row.period, payrollId: String(row.id) } })
    },
    departmentRoleName,
    money,
    async openTax(row) {
      if (!(await this.guard('edit', '填写个税'))) return
      this.taxItem = row
      this.taxForm = { tax: Number(row.tax || 0), reason: '', revision: this.detail.revision }
      this.taxVisible = true
    },
    async saveTax() {
      this.busy = true
      try {
        this.detail = (await hr('/payroll/' + this.detail.id + '/items/' + this.taxItem.id + '/tax', 'put', this.taxForm)).data
        this.taxVisible = false
        if (this.selectedItem?.id === this.taxItem.id) this.selectedItem = this.items.find(r => r.id === this.taxItem.id)
        await this.load()
        this.$message.success('个税已保存，实发金额已更新；提交工资审批时请再次确认核对')
      } finally {
        this.busy = false
      }
    },
    openItemAdjustment(row) {
      this.adjustmentItem = row
      this.adjustmentForm = {
        bonus: Number(row.bonus || 0),
        commission: Number(row.commission || 0),
        adjustment: Number(row.manualAdjustment ?? row.adjustment ?? 0),
        deduction: Number(row.deduction || 0),
        tax: Number(row.tax || 0),
        contribution: Number(row.contribution || 0),
        reason: ''
      }
      if(this.projectDetailed)this.adjustmentForm={...row.snapshot.projectWage,reason:''}
      this.adjustmentVisible = true
    },
    async saveItemAdjustment() {
      if (this.detail.batchType!=='project' && !this.adjustmentForm.reason.trim()) return this.$message.warning('请填写本期调整原因')
      if (!(await this.guard('edit', '调整员工本期工资'))) return
      this.busy = true
      try {
        this.detail = (await hr('/payroll/' + this.detail.id + '/items/' + this.adjustmentItem.id + '/adjustment', 'put', {
          revision: this.detail.revision,
          ...this.adjustmentForm,
          taxChanged: Number(this.adjustmentForm.tax) !== Number(this.adjustmentItem.tax)
        })).data
        this.adjustmentVisible = false
        this.adjustmentItem = null
        await this.load()
        this.$message.success('本行工资已调整并重新标记为待核对')
      } finally {
        this.busy = false
      }
    },
    ruleLabel: payrollRuleLabel,
    openRules() {
      this.$refs.payrollRules.open()
    },
    async openCommission() {
      if(!await this.checkModuleAction({module:'commission',label:'查看提成核算'}))return
      const month=this.generateVisible?this.generateForm.period:this.detail?.period || this.period
      this.generateVisible=false
      this.detail=null
      return this.$router.push({path:'/finance/commission',query:month?{period:month}:{}})
    },
    viewRegularPayroll() { this.batchType='regular';this.detail=null;return this.load() },
    async rulesSaved() {
      if (this.generateVisible && this.generateMode !== 'supplement') await this.loadGenerateData()
      if (this.detail) await this.open(this.detail.id)
    },
    allowed(action) {
      return this.showModuleAction(this.contextKey, action)
    },
    async guard(action, label) {
      return this.checkModuleAction({ module: this.contextKey, action, label })
    },
    async payrollDeleted({ id }) { if (this.detail?.id === id) { this.detail = null; this.selectedPaymentIds = []; this.selectedVerifyIds = [] } await this.load() },
    async projectGenerated(id) { await this.load(); await this.open(id) },
    openRegularPayroll(period) { if(period)this.period=period;return this.openGenerate('generate') },
    async load() {
      const request = ++this.loadVersion
      const period = this.period
      const batchType = this.batchType
      this.loading = true
      this.loadFailed = false
      this.progressAttendance = null
      try {
        const { data } = await hr(this.financeMode ? '/finance/payroll' : '/payroll', 'get', { period, batchType })
        if (request !== this.loadVersion) return
        this.batches = data || []
        if (this.financeMode || !period || (batchType && batchType !== 'regular') || this.progressBatch) return
        this.progressAttendance = { status: 'unknown' }
        await this.ensureModuleContexts(['payroll', 'attendance'])
        if (request !== this.loadVersion) return
        const canGenerate = this.canModule('payroll', 'generate')
        const canSeeAttendance = this.canViewModule('attendance')
        if (!canGenerate && !canSeeAttendance) return
        const read = async path => (await hr(path, 'get', { period, kind: 'monthly' }, true)).data || []
        const confirmed = canGenerate ? await read('/payroll/attendance-options') : []
        if (request !== this.loadVersion) return
        const preferred = Number(this.$route.query.attendanceId)
        if (confirmed.length) {
          this.progressAttendance = confirmed.find(row => row.id === preferred) || confirmed[0]
        } else if (canSeeAttendance) {
          const rows = await read('/attendance')
          if (request !== this.loadVersion) return
          this.progressAttendance = rows.find(row => row.status === 'draft') ||
            (!canGenerate && rows.find(row => row.status === 'confirmed')) ||
            (rows.some(row => row.status === 'confirmed') ? { status: 'unknown' } : null)
        } else this.progressAttendance = null
      } catch (error) {
        if (request !== this.loadVersion) return
        this.loadFailed = true
        if (!this.progressAttendance) this.batches = []
      } finally {
        if (request === this.loadVersion) this.loading = false
      }
    },
    syncCommissions() {
      const current=this.detail
      this.$antdconfirm({title:'同步已批准提成到本月工资？',content:'会读取尚未入薪的已批准提成，更新涉及员工的工资并清除核对标记；请核对金额和个税后再提交工资审批。',onOk:async()=>{
        if(this.busy)return
        this.busy=true
        try{this.detail=(await hr('/payroll/'+current.id+'/commissions','post',{revision:current.revision})).data;this.selectedVerifyIds=[];await this.load();this.$message.success('已同步，请重新核对涉及员工的工资')}finally{this.busy=false}
      }})
    },
    async open(id) {
      this.openingId = id
      try {
        const response = await hr((this.financeMode ? '/finance' : '') + '/payroll/' + id)
        if (this.openingId !== id) return
        this.detail = response.data
        this.progressId = this.detail.id
        this.selectedPaymentIds = []
        this.selectedVerifyIds = []
      } finally {
        if (this.openingId === id) this.openingId = null
      }
    },
    closePayroll() {
      if (this.busy || this.openingId !== null || this.selectedItem || this.generateVisible ||
          this.adjustmentVisible || this.taxVisible || this.payVisible || this.accountSyncVisible ||
          this.reasonVisible || this.importType) return
      this.detail = null
      this.adjustmentItem = null
      this.selectedPaymentIds = []
      this.selectedVerifyIds = []
    },
    toggleVerify(row, event) {
      const selected = event.target.checked
      this.selectedVerifyIds = selected ? [...new Set([...this.selectedVerifyIds, row.id])] : this.selectedVerifyIds.filter(id => id !== row.id)
    },
    selectAllVerify(event) {
      this.selectedVerifyIds = event.target.checked ? this.verifiableItems.map(row => row.id) : []
    },
    confirmItemVerify(row) {
      this.confirmVerify([row.id], `确认核对 ${row.employeeName} 的工资？`)
    },
    confirmBatchVerify() {
      const rows = this.selectedVerifyItems
      if (!rows.length) return this.$message.warning('请先选择待核对员工')
      this.confirmVerify(rows.map(row => row.id), `确认核对选中的 ${rows.length} 名员工工资？`)
    },
    confirmVerify(itemIds, title) {
      this.$antdconfirm({
        title,
        content: '确认后将直接标记为已核对并记录操作人及时间。',
        okText: '确认核对',
        cancelText: '取消',
        onOk: () => this.verifyItems(itemIds)
      })
    },
    async verifyItems(itemIds) {
      if (this.busy) return
      const permission = this.allowed('edit') ? 'edit' : this.allowed('submit') ? 'submit' : null
      if (!permission || !(await this.guard(permission, '核对工资'))) return
      this.busy = true
      try {
        this.detail = (await hr('/payroll/' + this.detail.id + '/verify-items', 'post', { revision: this.detail.revision, itemIds })).data
        this.selectedVerifyIds = []
        await this.load()
        this.$message.success(itemIds.length === 1 ? '该员工工资已核对' : `已核对 ${itemIds.length} 名员工工资`)
      } finally {
        this.busy = false
      }
    },
    voidPayrollDraft(row) {
      const linked = Number(row.linkedCommissionBatchCount) > 0
      this.$antdconfirm({
        title: '作废这份常规工资草稿？',
        content: linked
          ? `工资批次 #${row.id}（${row.period}）作废后会保留审计记录；已关联提成会解除关联并恢复到合并前状态，旧版提成工资按草稿恢复。`
          : `工资批次 #${row.id}（${row.period}）作废后会保留审计记录，你可重新生成。`,
        okText: '确认作废',
        cancelText: '取消',
        onOk: async () => {
          if (this.busy || !(await this.guard('generate', '作废工资草稿'))) return
          this.busy = true
          try {
            await hr('/payroll/' + row.id + '/void', 'post', { revision: row.revision, reason: '核对后作废草稿并重新生成' })
            if (this.detail?.id === row.id) this.detail = null
            await this.load()
            this.$message.success('工资草稿已作废，可重新生成')
          } finally {
            this.busy = false
          }
        }
      })
    },
    consolidateLegacyCommission(row) {
      this.$antdconfirm({
        title: '并入本月常规工资？',
        content: `将把工资批次 #${row.id} 中已核算的提成合并到 ${row.period} 常规工资草稿，并保留原批次历史。`,
        okText: '并入常规工资',
        cancelText: '取消',
        onOk: async () => {
          if (this.busy) return
          this.busy = true
          try {
            const result = (await commission('/legacy-payroll/' + row.id + '/consolidate', 'post', {})).data
            await this.load()
            await this.open(result.payrollId)
            this.$message.success(`提成已并入常规工资草稿 #${result.payrollId}`)
          } finally {
            this.busy = false
          }
        }
      })
    },
    isPayable(row) { return Number(row.netAmount) !== Number(row.paidAmount) },
    togglePayment(row, event) {
      const selected = event.target.checked
      this.selectedPaymentIds = selected ? [...new Set([...this.selectedPaymentIds, row.id])] : this.selectedPaymentIds.filter(id => id !== row.id)
    },
    selectAllPayments(event) { this.selectedPaymentIds = event.target.checked ? this.payableItems.map(row => row.id) : [] },
    async batchPaymentsDone() {
      this.selectedPaymentIds = []
      if (this.detail) await this.open(this.detail.id)
      await this.load()
    },
    async openGenerate(mode) {
      if (!(await this.guard('generate', '核算工资'))) return
      this.generateMode = mode
      this.generateForm = {
        period: mode === 'recalculate' ? this.detail.period : this.period || new Date().toLocaleDateString('sv-SE').slice(0, 7),
        rules: { ...(mode === 'recalculate' ? this.detail.rules : {}) },
        ruleSource: mode === 'recalculate' ? 'original' : 'company',
        attendanceId: undefined,
        reason: ''
      }
      this.generateVisible = true
      await this.loadGenerateData()
    },
    clearGenerateError() {
      this.generateError = ''
      this.generateIssues = []
    },
    openPayrollTasks() {
      this.closePayroll()
      return this.$router.push('/todoItem/todo')
    },
    async openPayrollSource(module) {
      if (!(await this.checkModuleAction({ module }))) return
      const period = this.generateVisible ? this.generateForm.period : this.period
      this.generateVisible = false
      this.detail = null
      return this.$router.push({ path: '/hr/' + module, query: module === 'attendance' && period ? { period } : {} })
    },
    async loadGenerateData() {
      this.clearGenerateError()
      const request = ++this.generateRequest
      if (this.generateMode === 'supplement') {
        this.generateLoading = false
        this.generateLoadFailed = false
        return
      }
      const month = this.generateForm.period
      const selectedAttendance = this.generateForm.attendanceId || this.progressAttendance?.id
      this.generateLoading = true
      this.generateLoadFailed = false
      this.attendanceBatches = []
      this.generateForm.attendanceId = undefined
      this.companyRule = null
      try {
        const [attendance, rules] = await Promise.all([hr('/payroll/attendance-options', 'get', { period: month }), hr('/payroll/rules', 'get', { period: month })])
        if (request !== this.generateRequest) return
        this.attendanceBatches = (attendance.data || []).filter(a => a.status === 'confirmed')
        this.generateForm.attendanceId = this.attendanceBatches.some(a => a.id === selectedAttendance) ? selectedAttendance : this.attendanceBatches[0]?.id
        this.companyRule = rules.data.applicableRule || null
        this.applyGenerateRules()
      } catch (e) {
        if (request === this.generateRequest) this.generateLoadFailed = true
      } finally {
        if (request === this.generateRequest) this.generateLoading = false
      }
    },
    applyGenerateRules() {
      if (this.generateMode === 'recalculate' && this.generateForm.ruleSource === 'original') {
        this.generateForm.rules = { ...this.detail.rules }
      } else {
        this.generateForm.rules = this.companyRule ? { ...this.companyRule.rules, _rule: { id: this.companyRule.id, versionNo: this.companyRule.versionNo, name: this.companyRule.name, effectiveMonth: this.companyRule.effectiveMonth } } : {}
      }
    },
    async generate() {
      if (this.busy || this.generateLoading || this.generateLoadFailed) return
      if (!this.generateForm.period) return this.$message.warning('请选择月份')
      if (this.generateMode === 'supplement') {
        if (!this.generateForm.reason) return this.$message.warning('请填写补发扣回原因')
        this.importExtra = { period: this.generateForm.period, reason: this.generateForm.reason }
        this.generateVisible = false
        this.importType = 'supplement'
        return
      }
      if (this.ruleFields.some(f => this.generateForm.rules[f.key] === undefined || this.generateForm.rules[f.key] === null)) return this.$message.warning('请先设置本月适用的公司计薪规则')
      if (!this.generateForm.attendanceId) return this.$message.warning('请选择本月已确认的月度考勤')
      this.clearGenerateError()
      this.busy = true
      try {
        const response = await hr(this.generateMode === 'recalculate' ? '/payroll/' + this.detail.id + '/recalculate' : '/payroll', 'post', {
          period: this.generateForm.period,
          attendanceId: this.generateForm.attendanceId,
          reason: this.generateForm.reason,
          ...(this.generateForm.ruleSource === 'company' ? { ruleId: this.companyRule.id } : {}),
          revision: this.detail?.revision,
          discardAdjustments: this.generateMode === 'recalculate'
        }, true)
        this.detail = response.data
        this.selectedVerifyIds = []
        this.selectedPaymentIds = []
        this.period = this.detail.period
        if (this.batchType && this.batchType !== 'regular') this.batchType = 'regular'
        this.generateVisible = false
        this.load()
        this.$message.success('工资草稿已核算，请核对个税与本期项目')
      } catch (error) {
        this.generateIssues = Array.isArray(error.data?.issues) ? error.data.issues : []
        this.generateError = this.generateIssues.length
          ? this.generateIssues.length + ' 名员工的核算资料需要处理，未生成或更改工资。'
          : [400, 403, 404, 409, 422].includes(error.code) ? error.message : '核算请求未能确认结果，请刷新工资列表核对后再重试。'
        this.$nextTick(() => this.$refs.generateError?.scrollIntoView({ block: 'nearest' }))
      } finally {
        this.busy = false
      }
    },
    async startImport() {
      if (!(await this.guard('edit', '回传工资调整'))) return
      this.importExtra = { revision: this.detail.revision }
      this.importType = 'payroll'
    },
    previewImport(payload) {
      return hr('/payroll/' + this.detail.id + '/preview', 'post', payload)
    },
    async commitImport(payload) {
      const response = await hr(this.importType === 'supplement' ? '/payroll/supplement' : '/payroll/' + this.detail.id + '/import', 'post', payload)
      if (this.importType === 'supplement') this.detail = response.data
      return response
    },
    async importDone() {
      await this.load()
      if (this.detail) await this.open(this.detail.id)
    },
    downloadBlank() {
      if (this.financeMode) exportTemplate('payment')
      else if (this.detail) exportTemplate('payroll', this.exportRecords)
      else {
        exportTemplate('payroll')
        this.$message.info('回传时请使用具体工资草稿导出的批次数据')
      }
    },
    async exportRows() {
      if (!(await this.guard('export', '导出工资报表'))) return
      if (!this.detail) return this.exportSummary()
      const report = (await hr('/reports/payroll/' + this.detail.id, 'get', { finance: this.financeMode })).data
      exportWorkbook(payrollReportEntries(report, this.financeMode), '工资报表-' + report.period + '-' + report.id)
    },
    async exportSummary() {
      if (!(await this.guard('export', '导出月度工资汇总'))) return
      const response = await hr('/reports/payroll', 'get', { period: this.period, finance: this.financeMode })
      exportTemplate('payrollSummary', payrollSummary(response.data || []), '月度工资汇总-' + (this.period || '全部'))
    },
    openReason(action) {
      this.reasonAction = action
      this.reason = ''
      this.reasonVisible = true
    },
    async saveReason() {
      if (!this.reason && this.reasonAction!=='return-source') return this.$message.warning('请填写说明')
      this.busy = true
      try {
        await this.action(this.reasonAction, { reason: this.reason })
        if(this.reasonAction==='return-source'){this.detail=null;await this.load()}
        this.reasonVisible = false
      } finally {
        this.busy = false
      }
    },
    async action(action, extra = {}) {
      await hr('/payroll/' + this.detail.id + '/' + action, 'post', { revision: this.detail.revision, ...extra })
      await this.open(this.detail.id)
      this.load()
      this.$message.success('操作完成')
    },
    async openAccountSync() {
      if (!(await this.guard('edit', '同步最新收款账户'))) return
      await this.open(this.detail.id)
      if (!this.accountChanges.length) return this.$message.info('收款账户已是最新，无需同步')
      this.accountSyncChanges = this.accountChanges
      this.accountSyncToken = this.detail.accountChangesToken
      this.accountSyncRevision = this.detail.revision
      this.accountSyncVisible = true
    },
    async saveAccountSync() {
      this.busy = true
      try {
        const response = await hr('/payroll/' + this.detail.id + '/accounts', 'post', { revision: this.accountSyncRevision, changesToken: this.accountSyncToken })
        this.accountSyncVisible = false
        await this.open(this.detail.id)
        if (this.selectedItem) this.selectedItem = this.items.find(row => row.id === this.selectedItem.id) || null
        await this.load()
        const count = response.data.updatedCount
        this.$message.success(count ? '已同步 ' + count + ' 人的收款账户，提交工资审批时请再次确认核对' : '收款账户已是最新，无需同步')
      } finally {
        this.busy = false
      }
    },
    async submit() {
      if (!(await this.guard('submit', '提交工资审批'))) return
      await this.open(this.detail.id)
      if (this.accountChanges.length) return this.$message.warning('收款账户已变更，请先同步最新收款账户并重新核对')
      this.$antdconfirm({
        title: '确认提交工资审批？',
        content: '请确认已核对本期个税、个人承担项目及工资调整。确认后系统会记录核对并提交当前工资版本审批。',
        okText: '确认并提交',
        cancelText: '返回核对',
        onOk: () => this.confirmSubmit()
      })
    },
    async confirmSubmit() {
      if (this.busy) return
      this.busy = true
      try {
        await hr('/payroll/' + this.detail.id + '/verify', 'post', { revision: this.detail.revision, reason: '提交工资审批前确认已核对个税、个人承担项目及工资调整' })
        await this.open(this.detail.id)
        const response = await this.submitConfiguredAction('submit', { payrollId: this.detail.id, revision: this.detail.revision, title: this.detail.period + '工资审批' }, '提交工资审批')
        if (!response) return
        this.$message.success('已按配置提交审批或批准')
        await this.open(this.detail.id)
        this.load()
      } finally {
        this.busy = false
      }
    },
    showItem(row) {
      this.selectedItem = row
    },
    async openPay(row) {
      if (!(await this.guard('pay', '登记工资发放'))) return
      this.payItem = row
      this.payForm = { requestToken: newToken(), amount: Number(row.netAmount) - Number(row.paidAmount), status: 'paid', paymentDate: new Date().toLocaleDateString('sv-SE') }
      this.payVisible = true
    },
    async paymentFile(file) {
      if (file.size > 10 * 1024 * 1024) {
        this.$message.warning('文件不能超过10MB')
        return false
      }
      this.payForm = { ...this.payForm, ...(await fileBody(file)) }
      return false
    },
    async savePay() {
      if (this.payForm.status === 'paid' && !this.payForm.fileContent) return this.$message.warning('请上传实际付款凭证')
      this.busy = true
      try {
        await hr('/payroll/items/' + this.payItem.id + '/pay', 'post', this.payForm)
        this.payVisible = false
        await this.open(this.detail.id)
        await this.load()
        this.$message.success('实际发放结果已登记')
      } finally {
        this.busy = false
      }
    },
    async downloadFile(id) {
      const file = (await hr('/files/' + id)).data
      saveAs(new Blob([Uint8Array.from(atob(file.fileContent), c => c.charCodeAt(0))]), file.fileName)
    }
  }
}
</script>
<style src="./hr.css"></style>
<style scoped>
.payroll-sheet .hr-heading { margin-bottom: 12px; align-items: center; }
.payroll-sheet .hr-metrics { margin: 14px 0; }
.payroll-sheet .hr-toolbar { margin: 12px 0; }
.payroll-employees { margin-top: 14px; }
.payroll-validation { margin-top: 12px; }
.hr-payroll-actions{display:flex;flex-wrap:wrap;justify-content:flex-end;align-items:center;gap:8px}@media(max-width:800px){.hr-payroll-actions{justify-content:flex-start}}
</style>
