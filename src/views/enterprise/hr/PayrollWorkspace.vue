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
          <a-button
            v-if="canRecalculate(progressBatch) && (progressBatch.attendanceChanged || progressBatch.sourcesChanged)"
            size="small" type="primary" icon="calculator" :loading="openingId === progressBatch.id"
            @click="openRecalculation(progressBatch)"
          >重新核算</a-button>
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
      ><a-table-column title="操作" fixed="right" :width="financeMode ? 160 : 210">
        <template slot-scope="_, r">
          <div class="payroll-row-actions">
            <a-button size="small" type="link" :loading="openingId === r.id" @click="open(r.id)">{{ financeMode && stageFor(r).action === 'pay' && allowed('pay') ? '办理发放' : r.mergedIntoPayrollId ? '查看合并前提成' : '查看工资表' }}</a-button>
            <a-button v-if="canRecalculate(r)" icon="calculator" size="small" :disabled="!!openingId" @click="openRecalculation(r)">重新核算</a-button>
          </div>
          <a-button v-if="!financeMode && r.batchType === 'commission' && ['draft', 'rejected'].includes(r.status) && !r.published && Number(r.paidAmount) === 0 && Number(r.linkedCommissionBatchCount) === 1 && showModuleAction('commission', 'payroll')" type="link" :loading="busy" @click="consolidateLegacyCommission(r)">并入常规工资</a-button><a-button v-if="!financeMode && r.batchType === 'regular' && ['draft', 'rejected'].includes(r.status) && !r.published && Number(r.paidAmount) === 0 && allowed('generate') && (!Number(r.linkedCommissionBatchCount) || showModuleAction('commission', 'payroll'))" type="link" @click="voidPayrollDraft(r)">作废草稿</a-button><business-record-delete kind="payroll" :record="r" @deleted="payrollDeleted" /></template
        ></a-table-column
      ></a-table
    >
    <a-drawer
      :visible="!!detail"
      :z-index="990"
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
          ><a-button v-if="canRecalculate(detail)" icon="calculator" @click="openGenerate('recalculate')">重新核算</a-button></a-space
        >
      </div>
      <a-alert
        v-if="detail.attendanceChanged || detail.sourcesChanged"
        type="warning"
        show-icon
        message="薪资标准、任职资料或考勤已变化。请先确认本月考勤，再重新核算工资草稿。已批准或已发工资请办理更正、补发或扣回。"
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
        <a-button v-if="editable && allowed('edit') && accountChanges.length" :loading="checking === 'accounts'" :disabled="busy || !!checking" @click="openAccountSync">同步最新收款账户（{{ accountChanges.length }} 人）</a-button><a-button v-if="editable && detail.batchType === 'project' && allowed('edit')" @click="openReason('return-source')">退回项目经办</a-button><a-button v-if="editable && allowed('submit')" type="primary" :loading="checking === 'submit'" :disabled="busy || !!checking || detail.attendanceChanged || detail.sourcesChanged" @click="submit">{{ checking === 'submit' ? '正在检查工资表' : '提交工资审批' }}</a-button><a-button v-if="detail.status === 'approved' && allowed('publish') && !detail.published" type="primary" @click="action('publish')">发布工资条</a-button><a-tag v-else-if="detail.status === 'approved' && detail.published" color="green">工资条已发布</a-tag
        ><a-button v-if="detail.status === 'approved' && allowed('edit')" @click="openReason('reopen')">撤销批准并更正</a-button><span class="hr-note">个税及个人承担项目不自动推算，需核对后才可提交。</span>
      </div>
      <div v-if="canBatchVerify" class="hr-toolbar">
        <a-checkbox :checked="allVerifySelected" :indeterminate="someVerifySelected" :disabled="!verifiableItems.length" @change="selectAllVerify">全选待核对</a-checkbox>
        <a-button type="primary" :disabled="!selectedVerifyItems.length" @click="confirmBatchVerify">批量核对{{ selectedVerifyItems.length ? '（' + selectedVerifyItems.length + '人）' : '' }}</a-button>
      </div>
      <div v-if="!financeMode && editable && incompleteAccounts.length" ref="accountIssues" class="tw-mb-4">
        <a-alert type="warning" show-icon :message="incompleteAccounts.length + ' 人发薪账户资料不全，暂不能提交审批'">
          <template slot="description">
            <div class="payroll-account-issues">
              <div v-for="issue in incompleteAccounts" :key="issue.id">
                <a v-if="detail.batchType === 'regular' && showModuleAction('employees', 'salary_manage')" @click="openPayAccount(issue.userId)">{{ issue.employeeName }}</a>
                <strong v-else>{{ issue.employeeName }}</strong>
                <span v-if="issue.employeeNo">（{{ issue.employeeNo }}）</span>缺少{{ issue.missing.join('、') }}
              </div>
            </div>
            请在员工档案的“发薪账户”中补齐，再回到工资表同步最新收款账户并核对变更人员。无需重算工资。
          </template>
        </a-alert>
      </div>
      <a-alert v-else-if="!financeMode && editable && accountChanges.length" type="warning" show-icon :message="'有 ' + accountChanges.length + ' 人的收款账户与员工档案不一致，请点击“同步最新收款账户”预览并确认。同步后请在提交工资审批时再次核对。'" class="tw-mb-4" />
      <a-alert v-if="!financeMode && editable && !incompleteAccounts.length" :type="accountChanges.length || detail.attendanceChanged || detail.sourcesChanged ? 'warning' : allVerified ? 'success' : 'info'" show-icon :message="verificationMessage" class="tw-mb-4" />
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
    <a-modal v-model="generateVisible" cancel-text="取消" centered :body-style="{ maxHeight: 'calc(100vh - 150px)', overflowY: 'auto' }" :mask-closable="!busy" :closable="!busy" :keyboard="!busy" :cancel-button-props="{ props: { disabled: busy } }" :title="generateMode === 'supplement' ? '创建补发或扣回批次' : generateMode === 'recalculate' ? '重新核算内部工资（含提成）' : '生成内部工资（含提成）'" :confirm-loading="busy" :ok-text="generateButtonLabel" :ok-button-props="{ props: { disabled: generateBlocked } }" width="700px" @ok="generate"
    >
      <a-form-model layout="vertical">
        <a-form-model-item label="工资月份">
          <a-month-picker v-model="generateForm.period" :allow-clear="false" :disabled="generateMode === 'recalculate' || busy" format="YYYY-MM" value-format="YYYY-MM" @change="loadGenerateData" class="tw-w-full" />
        </a-form-model-item>
        <a-alert v-if="generateLoadFailed" type="error" show-icon message="工资表、考勤或计薪规则加载失败，请重试。">
          <a-button slot="description" size="small" @click="loadGenerateData">重新加载</a-button>
        </a-alert>
        <a-alert v-else-if="existingRegular" type="info" show-icon :message="generateForm.period + ' 已有内部工资表 #' + existingRegular.id">
          <div slot="description">
            <p>{{ statusNames[existingRegular.status] }} · 已核对 {{ existingRegular.verifiedCount || 0 }}/{{ existingRegular.employeeCount }} 人</p>
            <template v-if="canRecalculate(existingRegular)">
              <p>本月无需重复生成。若考勤或薪资有变动，点击“去重新核算”，填写原因并确认后才会覆盖草稿。</p>
              <a-button size="small" @click="viewExistingPayroll">查看工资表</a-button>
            </template>
            <span v-else-if="existingRegular.status === 'approving'">工资审批中。如需修改，请先撤回审批。</span>
            <span v-else>该工资表不能直接重算。已批准或已发放的工资，请通过补发或扣回处理。</span>
          </div>
        </a-alert>
        <template v-else-if="!generateLoading">
          <a-alert v-if="generateMode === 'generate'" type="info" show-icon class="tw-mb-4" message="按已确认的月度考勤和适用计薪规则生成工资，自动合并本月已批准、未入薪的提成。月中入离职按任职期间计算，月薪按整月排班折算。" />
          <a-alert v-if="generateMode === 'recalculate' && detail" type="warning" show-icon class="tw-mb-4"
            :message="'将覆盖工资表 #' + detail.id + '，已核对 ' + verifiedCount + '/' + items.length + ' 人'"
            description="重算会清除核对标记、手工填写的个税和人工调整，已关联提成按来源重新计入。请先导出需要保留的调整。"
          />
          <a-form-model-item v-if="generateMode !== 'supplement'" label="月度考勤">
            <a-tag v-if="generateForm.attendanceId" color="green">{{ generateForm.period }} · 已确认，已自动关联</a-tag>
            <template v-else>
              <span>暂无可用的月度汇总，请先确认本月考勤。</span>
              <a-button v-if="showModuleAction('attendance')" size="small" type="link" @click="openPayrollSource('attendance')">去考勤管理</a-button>
            </template>
          </a-form-model-item>
          <a-form-model-item v-if="generateMode !== 'generate'" required :label="generateMode === 'recalculate' ? '重算原因' : '补发或扣回原因'">
            <a-textarea v-model="generateForm.reason" :max-length="1000" :placeholder="generateMode === 'recalculate' ? '请填写本次重算原因' : '请填写补发或扣回原因'" />
          </a-form-model-item>
          <template v-if="generateMode !== 'supplement'">
            <a-form-model-item v-if="generateMode === 'recalculate'" label="重新核算使用的计薪规则">
              <a-radio-group v-model="generateForm.ruleSource" @change="applyGenerateRules"><a-radio value="original">沿用原批次规则</a-radio><a-radio value="company">采用本月适用规则</a-radio></a-radio-group>
            </a-form-model-item>
            <template v-if="generateForm.rules && Object.keys(generateForm.rules).length">
              <p>{{ ruleLabel(generateForm.rules) }}</p>
              <a-descriptions bordered :column="2" size="small" class="tw-mb-4"><a-descriptions-item v-for="f in ruleFields" :key="f.key" :label="f.label">{{ generateForm.rules[f.key] }}</a-descriptions-item></a-descriptions>
            </template>
            <a-alert v-else type="warning" show-icon message="本月尚无适用计薪规则。请先设置公司规则和生效月份，再生成工资。" class="tw-mb-4" />
            <a-button v-if="allowed('rule_manage')" type="link" @click="openRules">{{ companyRule ? '维护公司计薪规则' : '设置公司计薪规则' }}</a-button>
          </template>
        </template>
        <a-spin v-else class="tw-w-full" />
      </a-form-model>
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
    generateNeedsCheck: false,
    generateIssues: [],
    loading: false,
    busy: false,
    checking: '',
    generateVisible: false,
    generateMode: 'generate',
    generateForm: { rules: {} },
    companyRule: null,
    generateLoading: false,
    generateLoadFailed: false,
    generateRequest: 0,
    existingRegular: null,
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
    generateButtonLabel() {
      if (this.generateLoading) return '正在查询'
      if (this.generateNeedsCheck) return this.generateMode === 'recalculate' ? '查看最新工资表' : '查看本月工资列表'
      if (this.existingRegular) return this.canRecalculate(this.existingRegular) ? '去重新核算' : '查看工资表'
      if (this.generateMode === 'recalculate') return '确认重新核算'
      return this.generateMode === 'supplement' ? '下一步' : '生成工资'
    },
    generateBlocked() {
      if (this.generateLoading || this.generateLoadFailed) return true
      if (this.generateNeedsCheck || this.existingRegular || this.generateMode === 'supplement') return false
      return !this.generateForm.attendanceId || (this.generateMode === 'recalculate' && !this.generateForm.reason.trim())
    },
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
    accountLabels() {
      return { accountName: '开户人', bankName: '开户银行', bankAccount: '银行卡号' }
    },
    incompleteAccounts() {
      // A completed profile awaiting sync needs a sync, not another edit.
      const changes = new Map(this.accountChanges.map(change => [change.itemId, change.after]))
      return (this.detail?.rows || []).flatMap(row => {
        const snapshot = row.snapshot || {}
        const account = changes.get(row.id) || snapshot
        const missing = Object.keys(this.accountLabels)
          .filter(key => !String(account[key] ?? '').trim())
          .map(key => this.accountLabels[key])
        if (!missing.length) return []
        return [{ id: row.id, userId: row.userId, employeeName: snapshot.nickName || '员工 #' + row.userId, employeeNo: snapshot.employeeNo, missing }]
      })
    },
    accountSyncRows() {
      return this.accountSyncChanges.flatMap(change => Object.entries(this.accountLabels).filter(([key]) => change.before[key] !== change.after[key]).map(([key, label]) => ({ key: change.itemId + '-' + key, employeeName: change.employeeName, employeeNo: change.employeeNo, label, before: change.before[key], after: change.after[key] })))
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
      if (this.busy || this.checking || this.openingId !== null || this.selectedItem || this.generateVisible ||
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
    canRecalculate(row) {
      return !this.financeMode && row?.batchType === 'regular' && ['draft', 'rejected'].includes(row.status) &&
        !Number(row.published) && !Number(row.paidAmount) && this.allowed('generate')
    },
    async openRecalculation(row) {
      if (!this.canRecalculate(row) || this.openingId) return
      this.generateVisible = false
      await this.open(row.id)
      if (this.detail?.id !== row.id) return
      if (!this.canRecalculate(this.detail)) {
        this.$message.warning('工资状态已变化，请查看当前工资表。')
        return
      }
      await this.openGenerate('recalculate')
    },
    viewExistingPayroll() {
      const id = this.existingRegular.id
      this.generateVisible = false
      return this.open(id)
    },
    async openGenerate(mode) {
      if (!(await this.guard('generate', '核算工资'))) return
      this.generateMode = mode
      this.generateForm = {
        period: mode === 'recalculate' ? this.detail.period : this.period || new Date().toLocaleDateString('sv-SE').slice(0, 7),
        rules: { ...(mode === 'recalculate' ? this.detail.rules : {}) },
        ruleSource: mode === 'recalculate' ? 'original' : 'company',
        attendanceId: undefined,
        attendanceRevision: undefined,
        reason: ''
      }
      this.generateVisible = true
      await this.loadGenerateData()
    },
    clearGenerateError() {
      this.generateError = ''
      this.generateNeedsCheck = false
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
      this.existingRegular = null
      if (this.generateMode === 'supplement') {
        this.generateLoading = false
        this.generateLoadFailed = false
        return
      }
      const month = this.generateForm.period
      this.generateLoading = true
      this.generateLoadFailed = false
      this.generateForm.attendanceRevision = undefined
      this.generateForm.attendanceId = undefined
      this.companyRule = null
      try {
        if (this.generateMode === 'generate') {
          const { data } = await hr('/payroll', 'get', { period: month, batchType: 'regular' }, true)
          if (request !== this.generateRequest) return
          this.existingRegular = data.find(row => row.period === month && row.batchType === 'regular' &&
            !['void', 'superseded'].includes(row.status)) || null
          if (this.existingRegular) return
        }
        const [attendance, rules] = await Promise.all([hr('/payroll/attendance-options', 'get', { period: month }), hr('/payroll/rules', 'get', { period: month })])
        if (request !== this.generateRequest) return
        const confirmed = (attendance.data || []).find(a => a.status === 'confirmed' && a.period === month)
        this.generateForm.attendanceId = confirmed?.id
        this.generateForm.attendanceRevision = confirmed?.revision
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
    async checkPayrollResult() {
      this.busy = true
      try {
        this.period = this.generateForm.period
        this.batchType = 'regular'
        if (this.generateMode === 'recalculate') await this.open(this.detail.id)
        else this.detail = null
        await this.load()
        if (this.loadFailed && !this.detail) {
          this.generateError = '无法读取本月工资列表，请检查连接或联系管理员。请勿重复提交核算。'
          return
        }
        this.generateVisible = false
      } catch {
        this.generateError = '暂时无法读取最新工资，请检查连接或联系管理员。请勿重复提交核算。'
      } finally {
        this.busy = false
      }
    },
    async generate() {
      if (this.busy || this.generateLoading || this.generateLoadFailed) return
      if (this.generateNeedsCheck) return this.checkPayrollResult()
      if (!this.generateForm.period) return this.$message.warning('请选择月份')
      if (this.existingRegular) {
        if (this.canRecalculate(this.existingRegular)) return this.openRecalculation(this.existingRegular)
        return this.viewExistingPayroll()
      }
      if (this.generateMode === 'recalculate' && !this.generateForm.reason?.trim()) return this.$message.warning('请填写重算原因')
      if (this.generateMode === 'supplement') {
        if (!this.generateForm.reason) return this.$message.warning('请填写补发扣回原因')
        this.importExtra = { period: this.generateForm.period, reason: this.generateForm.reason }
        this.generateVisible = false
        this.importType = 'supplement'
        return
      }
      if (this.ruleFields.some(f => this.generateForm.rules[f.key] === undefined || this.generateForm.rules[f.key] === null)) return this.$message.warning('请先设置本月适用的公司计薪规则')
      if (!this.generateForm.attendanceId) return this.$message.warning('请先确认本月的月度汇总')
      this.clearGenerateError()
      this.busy = true
      try {
        const response = await hr(this.generateMode === 'recalculate' ? '/payroll/' + this.detail.id + '/recalculate' : '/payroll', 'post', {
          period: this.generateForm.period,
          attendanceId: this.generateForm.attendanceId,
          attendanceRevision: this.generateForm.attendanceRevision,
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
        const code = Number(error.response?.status || error.code)
        const issues = error.response?.data?.data?.issues || error.data?.issues
        this.generateIssues = Array.isArray(issues) ? issues : []
        // Another user may have generated the month's wages since this dialog opened.
        if (this.generateMode === 'generate' && code === 409 && !this.generateIssues.length) {
          await this.loadGenerateData()
          if (this.existingRegular || this.generateLoadFailed) return
        }
        if (this.generateIssues.length) {
          this.generateError = this.generateIssues.length + ' 名员工的核算资料需要处理，未生成或更改工资。'
        } else if ([400, 403, 404, 409, 422].includes(code)) {
          this.generateError = error.response?.data?.msg || error.message
        } else {
          this.generateNeedsCheck = true
          const target = this.generateMode === 'recalculate' ? '工资表 #' + this.detail.id : this.generateForm.period + ' 内部工资'
          this.generateError = code === 500
            ? '核算' + target + '时发生服务器错误。请勿重复提交，请联系管理员检查核算日志。'
            : target + '的核算请求超时或连接中断，结果尚未确认。请查看最新工资，勿重复提交。'
        }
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
      if (this.checking || this.busy) return
      this.checking = 'accounts'
      try {
        if (!(await this.guard('edit', '同步最新收款账户'))) return
        await this.open(this.detail.id)
        if (!this.accountChanges.length) return this.$message.info('收款账户已是最新，无需同步')
        this.accountSyncChanges = this.accountChanges
        this.accountSyncToken = this.detail.accountChangesToken
        this.accountSyncRevision = this.detail.revision
        this.accountSyncVisible = true
      } finally {
        this.checking = ''
      }
    },
    async saveAccountSync() {
      if (this.busy || this.checking) return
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
    async openPayAccount(userId) {
      if (!(await this.checkModuleAction({ module: 'employees', action: 'salary_manage', label: '维护发薪账户' }))) return
      this.detail = null
      return this.$router.push({ path: '/hr/employees', query: { userId: String(userId), tab: 'payAccount' } })
    },
    async submit() {
      if (this.checking || this.busy) return
      this.checking = 'submit'
      try {
        if (!(await this.guard('submit', '提交工资审批'))) return
        await this.open(this.detail.id)
        if (this.incompleteAccounts?.length) {
          this.$nextTick(() => this.$refs.accountIssues?.scrollIntoView({ block: 'nearest' }))
          return
        }
        if (this.accountChanges.length) return this.$message.warning('收款账户已变更，请先同步最新收款账户并重新核对')
        this.$antdconfirm({
          title: '确认提交工资审批？',
          content: '请确认已核对本期个税、个人承担项目及工资调整。确认后系统会记录核对并提交当前工资版本审批。',
          okText: '确认并提交',
          cancelText: '返回核对',
          onOk: () => this.confirmSubmit()
        })
      } finally {
        this.checking = ''
      }
    },
    async confirmSubmit() {
      if (this.busy || this.checking) return
      this.busy = true
      try {
        await hr('/payroll/' + this.detail.id + '/verify', 'post', { revision: this.detail.revision, reason: '提交工资审批前确认已核对个税、个人承担项目及工资调整' })
        await this.open(this.detail.id)
        const response = await this.submitConfiguredAction('submit', { payrollId: this.detail.id, revision: this.detail.revision, title: this.detail.period + '工资审批' }, '提交工资审批')
        if (!response) return
        this.$message.success('已按配置提交审批或批准')
        await this.open(this.detail.id)
        await this.load()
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
.payroll-account-issues { max-height: 120px; overflow-y: auto; margin: 4px 0; line-height: 24px; }
.payroll-row-actions { display: flex; align-items: center; flex-wrap: wrap; gap: 4px; }
.hr-payroll-actions{display:flex;flex-wrap:wrap;justify-content:flex-end;align-items:center;gap:8px}@media(max-width:800px){.hr-payroll-actions{justify-content:flex-start}}
</style>
