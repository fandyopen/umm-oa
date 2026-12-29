<template>
  <div class="delivery-workspace">
    <a-card :bordered="false">
      <div class="page-heading"><div><h2>{{ pageTitle }}</h2><p>{{ pageDescription }}</p></div><div class="heading-actions"><a-button v-if="isWorkspace && showModuleAction('projects', 'add')" type="primary" icon="plus" @click="openForm('add')">新建项目</a-button><a-button v-if="mode !== 'people'" icon="reload" :loading="loading" @click="load">刷新</a-button></div></div>
      <a-alert v-if="$route.query.returnHandoverId" type="info" show-icon class="space-bottom" message="项目建立完成后，请返回交接办理页面关联项目并提交中后台审核。"><template #description><a @click="returnToHandover">返回交接办理页面</a></template></a-alert>
      <template v-if="isWorkspace">
        <div class="summary-grid">
          <a-card
            v-for="metric in overviewMetrics"
            :key="metric.key"
            size="small"
            class="metric"
            :class="{ selected: metricSelected(metric) }"
            role="button"
            tabindex="0"
            @click="selectMetric(metric)"
            @keydown.enter.native="selectMetric(metric)"
            @keydown.space.prevent.native="selectMetric(metric)"
          >
            <span>{{ metric.label }}</span>
            <strong>{{ summary[metric.key] || 0 }}</strong>
            <small>{{ metricSelected(metric) ? '已筛选，点击取消' : '筛选项目明细' }}</small>
          </a-card>
          <a-card
            v-if="showModuleAction('handovers') && showModuleAction('handovers', 'add')"
            size="small"
            class="metric"
            role="button"
            tabindex="0"
            @click="createHandover"
            @keydown.enter.native="createHandover"
            @keydown.space.prevent.native="createHandover"
          >
            <span>待创建交接单</span>
            <strong>{{ summary.pendingHandover ?? '—' }}</strong>
            <small>按生效合同统计，点击创建交接单</small>
          </a-card>
        </div>
        <div v-if="canViewBusiness||canViewCommission" class="management-metrics"><div v-for="metric in managementMetrics" :key="metric.key" class="management-metric"><span>{{ metric.label }}</span><strong :class="{danger:Number(businessSummary[metric.key])<0}">{{ managementMoney(businessSummary[metric.key]) }}</strong></div></div>
        <p class="filter-note">项目总数与人员统计包含历史，下方项目列表默认履约中。状态、招聘进度与逾期只筛选项目列表；月份只影响金额，不隐藏无账单项目。</p>
        <a-alert v-if="canViewBusiness&&businessSummary.businessProjectCount<businessSummary.projectCount" class="space-bottom" type="info" show-icon :message="`经营金额覆盖 ${businessSummary.businessProjectCount} 个已授权项目，其余项目仅展示业务资料。`" />
        <a-alert v-if="canViewProfit&&businessSummary.pendingCostCount" class="space-bottom" type="warning" show-icon :message="`${businessSummary.pendingCostCount} 个项目成本待核对，毛利汇总仅包含已核对部分。`" />
        <a-alert class="space-bottom" type="info" show-icon message="先指定项目负责人。招聘项目继续准备 JD 并分配交付人员；非招聘项目进入项目空间完成交接、管理外包人员和月度工资。客户结算由财务独立登记。" />
        <a-alert v-if="pendingContracts.length" class="space-bottom" type="warning" show-icon><span slot="message">有 {{ pendingContracts.length }} 份已签约的非招聘合同尚未建立项目 <a @click="pendingVisible=true">查看并建立项目</a></span></a-alert><a-tabs v-if="canViewDepartment" v-model="managementTab"><a-tab-pane key="projects" tab="项目列表"/><a-tab-pane key="people" tab="人员统计"/></a-tabs><h3 v-else>项目列表</h3><a-alert v-if="query.userId" type="info" class="space-bottom" show-icon><template slot="message">当前查看：{{ selectedManagementMember }} 的关联项目 <a @click="clearManagementMember">清除人员筛选</a></template></a-alert>
      </template>
      <delivery-people v-if="mode === 'people'" :can-assign="showModuleAction('projects', 'assign') && showModuleAction('projects')" @assign="chooseProject" @open-project="openDetail" />
      <template v-else>
        <div class="filters">
          <template v-if="isWorkspace">
            <a-select v-model="query.deptId" allow-clear placeholder="全部部门" @change="departmentChanged"><a-select-option v-for="dept in managementDepartments" :key="dept.id" :value="dept.id">{{ dept.name }}</a-select-option></a-select>
            <a-select v-model="query.userId" allow-clear show-search option-filter-prop="children" placeholder="全部关联人员" @change="refresh"><a-select-option v-for="member in managementMembers.filter(m=>!query.deptId||String(m.deptId)===String(query.deptId))" :key="member.userId" :value="member.userId">{{ member.userName }}</a-select-option></a-select>
            <a-select v-model="query.customerId" allow-clear show-search option-filter-prop="children" placeholder="全部客户" @change="refresh"><a-select-option v-for="customer in managementCustomers" :key="customer.id" :value="customer.id">{{ customer.name }}</a-select-option></a-select>
          </template>
          <a-input-search v-model="query.keyword" placeholder="项目 / 客户 / 合同 / 负责人" allow-clear @search="refresh" />
          <a-select v-if="(isWorkspace && managementTab==='projects') || mode==='my'" v-model="query.status" placeholder="项目状态" @change="refresh"><a-select-option v-for="item in availableStatuses" :key="item.value" :value="item.value">{{ item.label }}</a-select-option></a-select>
          <a-select v-if="((isWorkspace && managementTab==='projects') || mode==='my') && query.recruitmentRequired!=='0'" v-model="query.recruitmentStage" allow-clear placeholder="全部招聘进度" @change="refresh"><a-select-option v-for="item in recruitmentStages" :key="item.value" :value="item.value">{{ item.label }}</a-select-option></a-select>
          <a-select v-if="isWorkspace" v-model="query.recruitmentRequired" allow-clear placeholder="全部招聘服务" @change="recruitmentFilterChanged"><a-select-option value="1">招聘服务：是</a-select-option><a-select-option value="0">招聘服务：否</a-select-option></a-select>
          <a-select v-if="isWorkspace" v-model="query.serviceType" allow-clear show-search option-filter-prop="children" placeholder="全部服务类型" @change="refresh"><a-select-option v-for="item in serviceTypes" :key="item.value" :value="item.value">{{ item.label }}</a-select-option></a-select>
          <a-checkbox v-if="isWorkspace" v-model="mine" @change="refresh">我的项目</a-checkbox>
          <a-checkbox v-if="isWorkspace && managementTab==='projects'" v-model="overdue" @change="refresh">仅看逾期</a-checkbox>
          <template v-if="isWorkspace && (canViewBusiness || canViewCommission)">
            <span>统计月份</span><a-input v-model="query.startMonth" type="month" aria-label="开始月份" @change="refresh"/><span>至</span><a-input v-model="query.endMonth" type="month" aria-label="结束月份" @change="refresh"/>
            <a-button @click="clearManagementPeriod">全部期间</a-button>
          </template>
          <a-button icon="reload" @click="reset">重置</a-button>
        </div>
        <p v-if="isWorkspace&&managementTab==='projects'" class="filter-note">当前列表共 {{ total }} 个项目，按创建时间最新排序。项目整体状态与月度履约分别展示。</p>
        <project-department-people v-if="isWorkspace&&managementTab==='people'&&canViewDepartment" :people="managementPeople" :can-view-business="canViewBusiness" :can-view-profit="canViewProfit" :can-view-commission="canViewCommission" @select="selectManagementMember" />
        <div v-else class="management-project-table" :class="{'with-finance':isWorkspace&&(canViewBusiness||canViewCommission)}"><a-table :columns="projectColumns" :data-source="rows" :loading="loading" :pagination="pagination" :scroll="isWorkspace ? undefined : { x: projectTableWidth }" row-key="id" class="project-overview-table" @change="pageChanged">
          <template slot="project" slot-scope="_, row"><a @click="openDetail(row.id)">{{ row.name }}</a><small>{{ row.code }} <a-tag v-if="mode === 'my'">{{ { sales: '销售负责人', owner: '我主负责', manager: '项目经理', collaborator: '我协作', jobOwner: '职位负责 / 协作' }[row.myRole] }}</a-tag></small><small>{{ row.customerName }} · {{ row.contractName }}</small></template>
          <template slot="owners" slot-scope="_, row"><div>销售负责人：{{ row.salesName || '—' }}</div><div>项目负责人：{{ row.managerName || '待指定' }}</div><div v-if="row.handlerUserId">办事负责人：{{ row.handlerName || '—' }}</div><div v-if="!isNonRecruitment(row)">交付负责人：{{ row.ownerName || '待分配' }}</div></template>
          <template slot="progress" slot-scope="_, row"><template v-if="isNonRecruitment(row)"><span>{{ row.projectEmployeeCount || 0 }} 名项目外包人员</span><small>交接：{{ handoverStatusLabels[row.handoverStatus] || "待填写" }}<span v-if="row.confirmedHandoverVersion"> · 执行 V{{ row.confirmedHandoverVersion }}</span></small></template><template v-else><span>{{ row.jobCount }} 个职位 · 需求 {{ row.headcount }} 人</span><small>已入职 {{ row.hired }} / 保证期通过 {{ row.guaranteed }}</small></template></template>
          <template slot="recruitmentService" slot-scope="_, row"><a-tag :color="isNonRecruitment(row) ? undefined : 'blue'">{{ isNonRecruitment(row) ? '否' : '是' }}</a-tag></template>
          <template slot="associatedJobs" slot-scope="_, row"><div v-if="isNonRecruitment(row)" class="service-content"><div><span class="service-content-label">服务类型：</span>{{ row.serviceTypeLabel || row.serviceType || '—' }}</div><div><span class="service-content-label">包含服务内容：</span>{{ serviceContents(row) }}</div><div><span class="service-content-label">服务费规则：</span>{{ row.serviceFeeRuleLabel || '未选择项目规则' }}</div><div><span class="service-content-label">管理费计量单位：</span>{{ row.managementFeeUnitLabel || '—' }}</div></div><div v-else-if="(row.jobs || []).length" class="associated-jobs"><span v-for="job in row.jobs" :key="job.id">{{ job.title }}</span></div><span v-else-if="row.jobCount > 0" class="muted">已关联职位（无查看权限）</span><span v-else class="unlinked-job">未关联职位</span></template>
          <template slot="projectPeriod" slot-scope="_, row"><div class="project-period"><div>开始：{{ row.projectStartDate || '—' }}</div><div>结束：{{ row.projectEndDate || '—' }}</div><div :class="{ danger: row.overdue }">交付期限：{{ row.targetDate || '—' }}</div><small v-if="row.overdue" class="danger">超过交付期限</small></div></template>
          <template slot="createdTime" slot-scope="value">{{ formatTime(value) }}</template>
          <template slot="state" slot-scope="_, row"><a-tag :color="projectState(row).color">{{ projectState(row).label }}</a-tag><pending-workflow :record="row" /><div v-if="row.recruitmentStage"><a-tag :color="recruitmentStageInfo(row.recruitmentStage).color">{{ recruitmentStageInfo(row.recruitmentStage).label }}</a-tag></div><div v-if="row.executionProgress?.label"><a-tag :color="row.executionProgress.status === 'done' ? 'green' : 'orange'">{{ row.executionProgress.label }}</a-tag></div><small v-else-if="row.workflowStatus === 'running'">审批中</small><small v-if="row.monthlyProgress">{{ row.monthlyProgress.month }}：{{ row.monthlyProgress.label }}</small></template>
          <template slot="managementMoney" slot-scope="_,row"><template v-if="canViewBusiness"><div>结算 {{ managementMoney(row.settlementAmount) }}</div><small>净回款 {{ managementMoney(row.netReceivedAmount) }}</small><small>待收 {{ managementMoney(row.outstandingAmount) }}</small></template><template v-if="canViewCommission"><small>人员提成 {{ managementMoney(row.accountedCommission) }}</small><small>待审批 {{ managementMoney(row.pendingApprovalCommission) }}</small></template></template>
          <template slot="managementProfit" slot-scope="_,row"><strong :class="{danger:Number(row.grossMargin)<0}">{{ managementMoney(row.grossMargin) }}</strong><small>成本 {{ managementMoney(row.costAmount) }}</small><small>毛利率 {{ row.grossMarginRate==null?'—':Number(row.grossMarginRate).toFixed(2)+'%' }}</small><a-tag v-if="row.costPending" color="orange">{{ row.costStatus }}</a-tag></template>
          <template slot="projectNetProfit" slot-scope="_,row"><a-tooltip :title="row.netProfitFormula || row.netProfitStatus || '待核定账单与提成公式'"><strong :class="{danger:Number(row.projectNetProfit)<0}">{{ row.projectNetProfit==null?'待核定':managementMoney(row.projectNetProfit) }}</strong></a-tooltip><small>{{ row.netProfitStatus }}</small><small v-if="row.netProfitCommissionAmount!=null">扣应发提成 {{ managementMoney(row.netProfitCommissionAmount) }}</small></template>
          <template slot="actions" slot-scope="_, row">
            <div v-if="showGuidance(row)" class="overview-next-step"><div class="overview-next-step-title"><a-icon type="right-circle" /> 下一步：{{ nextStep(row).title }}</div><a-button v-if="nextStep(row).available" size="small" type="primary" :icon="nextStep(row).icon" @click="runNextStep(row)">{{ nextStep(row).button }}</a-button><small>{{ nextStep(row).hint }}</small></div>
            <div class="row-actions"><a @click="openDetail(row.id)">详情</a><a v-if="mode === 'my' && row.canAccept && canAct('accept', row)" @click="runAction('accept', row)">确认接单</a><a v-if="mode === 'my' && !isNonRecruitment(row)" @click="openDetail(row.id, 'jobs')">查看招聘进度</a><a v-if="row.status === 'draft' && row.canEditDraft" @click="editDraft(row)">编辑并提交</a><a v-else-if="canAct('edit', row)" @click="openForm('edit', row)">修改</a><a v-if="row.canDelete && isWorkspace && !canDeleteProjectTree" class="danger" @click="removeProject(row)">删除</a><a v-if="isWorkspace && !isNonRecruitment(row) && canAct('jobs', row) && (!showGuidance(row) || nextStep(row).action !== 'associateJob')" @click="openForm('jobs', row)">关联招聘职位</a><a-dropdown v-if="tableMoreActions(row).length"><a>更多<a-icon type="down" /></a><a-menu slot="overlay" @click="({ key }) => runAction(key, row)"><a-menu-item v-for="action in tableMoreActions(row)" :key="action.key">{{ action.label }}</a-menu-item></a-menu></a-dropdown></div>
          </template>
        </a-table></div>
      </template>
    </a-card>

    <project-deletion-dialog v-if="deletingProject" :project-id="deletingProject" @close="deletingProject=null" @done="deletingProject=null; load()" />
    <a-modal :visible="pendingVisible" title="已签约待建立项目" :footer="null" width="min(850px,96vw)" @cancel="pendingVisible=false"><p>选择合同建立项目、指定项目负责人，再进入项目空间办理首次交接。</p><a-table :data-source="pendingContracts" row-key="id" :pagination="{pageSize:8}" size="small"><a-table-column title="客户" data-index="customerName" /><a-table-column title="合同" data-index="name" /><a-table-column title="服务期限"><template slot-scope="_,c">{{ c.projectStartDate }} ～ {{ c.projectEndDate }}</template></a-table-column><a-table-column title="操作"><template slot-scope="_,c"><a @click="createPendingProject(c)">建立项目并交接</a></template></a-table-column></a-table></a-modal>
    <a-drawer :visible="detailVisible" :title="detail.name || '项目详情'" :width="drawerWidth" @close="detailVisible = false"><a-spin :spinning="detailLoading"><template v-if="detail.id">
      <a-alert class="space-bottom" type="info" show-icon :message="guidance(detail)" />
      <div class="detail-actions"><a-button v-for="action in detailActions(detail)" :key="action.key" @click="runAction(action.key, detail)">{{ action.label }}</a-button><a-button v-if="canAct('edit', detail)" @click="openForm('edit', detail)">修改项目</a-button><a-button v-if="showModuleAction('commission')" @click="openProjectCommission">提成方案与月度核定</a-button></div>
      <a-tabs v-model="detailTab">
        <a-tab-pane key="overview" tab="项目概况"><a-descriptions bordered size="small" :column="2"><a-descriptions-item label="服务内容">{{ serviceContents(detail) }}</a-descriptions-item><a-descriptions-item label="服务费规则">{{ detail.serviceFeeRuleLabel || '未选择' }}{{ detail.managementFeeUnitLabel ? ' · ' + detail.managementFeeUnitLabel : '' }}</a-descriptions-item><a-descriptions-item label="项目编号">{{ detail.code }}</a-descriptions-item><a-descriptions-item label="项目状态">{{ projectState(detail).label }}</a-descriptions-item><a-descriptions-item v-if="detail.executionProgress?.label" label="办理进度">{{ detail.executionProgress.label }}</a-descriptions-item><a-descriptions-item label="客户">{{ detail.customerName }}</a-descriptions-item><a-descriptions-item label="生效合同">{{ detail.contractName }}（{{ detail.contractCode }}）</a-descriptions-item><a-descriptions-item label="销售负责人">{{ detail.salesName || '—' }}</a-descriptions-item><a-descriptions-item label="项目部负责人">{{ detail.managerName || '未指定' }}</a-descriptions-item><a-descriptions-item v-if="!isNonRecruitment(detail)" label="交付负责人">{{ detail.ownerName || '待分配' }}</a-descriptions-item><a-descriptions-item label="项目开始时间">{{ detail.projectStartDate || '—' }}</a-descriptions-item><a-descriptions-item label="项目结束时间">{{ detail.projectEndDate || '—' }}</a-descriptions-item><a-descriptions-item label="交付期限">{{ detail.targetDate }}</a-descriptions-item><a-descriptions-item v-if="!isNonRecruitment(detail)" label="招聘进展">需求 {{ detail.headcount }} / 入职 {{ detail.hired }} / 保证期通过 {{ detail.guaranteed }}</a-descriptions-item><a-descriptions-item v-if="isRiskService(detail)" label="服务表单">{{ detail.serviceFormCount || 0 }} 份，审批中 {{ detail.serviceFormPendingCount || 0 }} 份</a-descriptions-item><a-descriptions-item v-if="mode !== 'my'" label="交付要求" :span="2"><span class="pre-wrap">{{ detail.requirements || '—' }}</span></a-descriptions-item></a-descriptions></a-tab-pane>
        <a-tab-pane v-if="!isNonRecruitment(detail) || (detail.jobs || []).some(j => j.jobKind === 'service')" key="jobs" :tab="isNonRecruitment(detail) ? '历史服务 JD' : '职位与交付'"><div class="detail-actions"><a-button v-if="mode !== 'my' && !isNonRecruitment(detail) && canAct('jobs', detail) && showModuleAction('jobs', 'add')" type="primary" @click="createJob()">新建 JD 并关联</a-button><a-button v-if="!isNonRecruitment(detail) && canAct('jobs', detail)" @click="openForm('jobs', detail)">关联已有职位</a-button></div><p v-if="mode === 'my'" class="muted">JD 已由项目部准备；展开职位可查看岗位要求，进入招聘流程推进候选人。如需新增或变更岗位，请联系 PM。</p><p v-if="mode !== 'my' && !isNonRecruitment(detail)" class="muted">PM 先新建或关联 JD、确认需求，再统一分配项目交付团队。职位默认跟随项目，无需逐个分配；分配项目后可按需单独指定职位负责人。</p><a-table v-if="isRiskService(detail)" :data-source="detail.jobs || []" row-key="id" :pagination="false" size="small">
          <a-table-column title="服务 JD" data-index="title" />
          <a-table-column title="职位负责人" data-index="ownerName" />
          <a-table-column title="状态"><template slot-scope="job">{{ job.serviceWorkflowStatus === 'running' ? '审批中' : job.status === 'completed' ? '已完成' : job.status === 'active' ? '待办理' : job.demandStatus === 'rejected' ? '已退回' : job.demandStatus === 'withdrawn' ? '已撤回' : '草稿' }}<pending-workflow :record="job" /></template></a-table-column>
          <a-table-column title="创建时间" data-index="createTime" :width="170"><template slot-scope="value">{{ formatTime(value) }}</template></a-table-column><a-table-column title="办事负责人" data-index="handlerName"><template slot-scope="value, job">{{ value || (job.status === 'draft' ? '待流程指定' : '未指定') }}</template></a-table-column>
          <a-table-column title="操作"><template slot-scope="job"><a-space>
            <a v-if="job.status === 'draft' && job.serviceWorkflowStatus !== 'running' && canAct('service_followup', detail)" @click="createJob(job)">修改</a>
            <a v-if="job.status === 'draft' && job.serviceWorkflowStatus !== 'running' && canAct('service_followup', detail)" @click="submitServiceJob(job)">提交服务 JD</a>
            <a v-if="job.status === 'active' && !finished(detail) && detail.status !== 'paused'" @click="finishServiceJob(job)">确认办理完成</a>
          </a-space></template></a-table-column>
          <template slot="expandedRowRender" slot-scope="job"><a-descriptions title="购买说明" :column="1" size="small"><a-descriptions-item label="社保">{{ (job.serviceDetails || {}).socialInsurance || '—' }}</a-descriptions-item><a-descriptions-item label="公积金">{{ (job.serviceDetails || {}).housingFund || '—' }}</a-descriptions-item><a-descriptions-item label="商保">{{ (job.serviceDetails || {}).commercialInsurance || '—' }}</a-descriptions-item></a-descriptions></template>
        </a-table><a-table v-if="!isNonRecruitment(detail)" :columns="jobColumns" :data-source="detail.jobs || []" :pagination="false" row-key="id" size="small"><template slot="job" slot-scope="_, row"><a v-if="showModuleAction('jobs')" @click="viewJob(row)">{{ row.title }}</a><span v-else>{{ row.title }}</span><small>{{ row.code }}</small></template><template slot="jobProgress" slot-scope="_, row"><span>需求 {{ row.headcount }} / 推荐 {{ row.recommended }}</span><small>入职 {{ row.hired }} / 保证期通过 {{ row.guaranteed }}</small></template><template slot="jobOwner" slot-scope="_, row"><span>{{ jobAssignmentInfo(row, detail).ownerName }}</span><small>{{ jobAssignmentInfo(row, detail).label }}</small></template><template slot="jobDemand" slot-scope="value, row">{{ { draft: '待确认', pending: '审批中', approved: '已确认', rejected: '已退回', withdrawn: '已撤回' }[value] || value }}<pending-workflow :record="row" /></template><template slot="expandedRowRender" slot-scope="job"><a-descriptions title="JD 岗位要求" size="small" :column="2"><a-descriptions-item label="地点">{{ job.city || '—' }}</a-descriptions-item><a-descriptions-item label="经验">{{ job.experience || '—' }}</a-descriptions-item><a-descriptions-item label="月薪">{{ job.salaryMin }} ～ {{ job.salaryMax }}</a-descriptions-item><a-descriptions-item label="人数">{{ job.headcount }}</a-descriptions-item><a-descriptions-item label="岗位要求" :span="2"><span class="pre-wrap">{{ job.requirements || '—' }}</span></a-descriptions-item></a-descriptions></template><template slot="jobAction" slot-scope="_, row"><div class="row-actions"><a v-if="mode !== 'my' && ['draft', 'rejected', 'withdrawn'].includes(row.demandStatus) && showModuleAction('jobs', 'demand')" @click="confirmDemand(row)">确认需求</a><a v-if="showModuleAction('pipeline')" @click="viewPipeline(row)">招聘流程</a><a v-if="canAssignJob(row)" @click="openJobAssign(row)">单独分配负责人</a><a-dropdown v-if="(canAssignJob(row) && Number(row.customAssignment) === 1) || canAct('unlink_job', detail)"><a>更多<a-icon type="down" /></a><a-menu slot="overlay"><a-menu-item v-if="canAssignJob(row) && Number(row.customAssignment) === 1" @click="restoreJobAssignment(row)">恢复跟随项目</a-menu-item><a-menu-item v-if="canAct('unlink_job', detail)" @click="unlinkJob(row)">解除关联</a-menu-item></a-menu></a-dropdown></div></template></a-table></a-tab-pane>
        <a-tab-pane v-if="!isNonRecruitment(detail)" key="members" tab="项目成员"><a-table :data-source="detail.members || []" :pagination="false" row-key="id" size="small"><a-table-column title="成员" data-index="userName" /><a-table-column title="分工"><template slot-scope="row">{{ row.memberRole === 'owner' ? '交付主负责人' : '协作人员' }}</template></a-table-column><a-table-column title="创建时间" data-index="createTime" :width="170"><template slot-scope="value">{{ formatTime(value) }}</template></a-table-column><a-table-column title="接单时间"><template slot-scope="row">{{ row.memberRole === 'owner' ? formatTime(row.acceptedAt) : '—' }}</template></a-table-column></a-table><p class="muted">默认职位跟随项目团队，单独指定的职位在项目移交时保留原负责人，可在职位操作的“更多”中恢复跟随项目。历史候选人顾问及提成归属保持原记录。</p></a-tab-pane>
        <a-tab-pane v-if="mode !== 'my'" key="workforce" :tab="isNonRecruitment(detail) ? '服务表单与项目员工' : '项目员工'"><project-workforce v-if="detailTab === 'workforce'" :key="detail.id + workforceInitialTab" :project="detail" :initial-tab="workforceInitialTab" @changed="load" /></a-tab-pane>
        <a-tab-pane key="followups" tab="操作记录"><a-timeline><a-timeline-item v-for="event in visibleEvents(detail)" :key="event.id"><strong>{{ eventLabels[event.eventType] || event.eventType }}</strong> · {{ event.operatorName }} · {{ formatTime(event.createTime) }}<p class="pre-wrap">{{ event.content }}</p><template v-if="event.eventType === 'followup' && mode !== 'my'"><p v-if="payload(event).blocker">遇到的问题：{{ payload(event).blocker }}</p><p>下一步：{{ payload(event).nextAction }} · {{ payload(event).nextDate }}</p></template><template v-if="event.eventType === 'service_followup'"><p>办事负责人：{{ payload(event).handlerUserName || '—' }}</p><p class="pre-wrap">社保购买说明：{{ payload(event).socialInsurance || '—' }}</p><p class="pre-wrap">公积金购买说明：{{ payload(event).housingFund || '—' }}</p><p class="pre-wrap">商保购买说明：{{ payload(event).commercialInsurance || '—' }}</p></template><p v-if="event.eventType === 'assign' && payload(event).ownerUserId">主负责人 ID：{{ payload(event).ownerUserId }}</p></a-timeline-item></a-timeline><a-empty v-if="!visibleEvents(detail).length" description="暂无操作记录" /></a-tab-pane>
      </a-tabs>
    </template></a-spin></a-drawer>

    <a-modal :visible="!!jobEditor" title="为项目新建 JD" :footer="null" :width="720" :mask-closable="!jobSaving" :closable="!jobSaving" @cancel="jobEditor = null"><recruitment-form v-if="jobEditor" :fields="jobEditor.fields" :initial="jobEditor.initial" :saving="jobSaving" :hint="jobEditor && jobEditor.service ? '客户、合同和项目自动带入；先保存服务 JD 草稿，再提交。系统按已发布流程办理审批及负责人指派。' : '客户、合同和项目自动带入，保存后自动关联。完成需求确认后，才能分配交付人员。'" @cancel="jobEditor = null" @submit="saveProjectJob" /></a-modal>
    <a-modal :visible="!!formMode" :title="formMode === 'jobs' ? '新增职位到项目' : formTitle" :width="formMode === 'assign' || formMode === 'jobAssign' ? modalWidth : 640" :confirm-loading="saving" :ok-text="formMode === 'add' ? '创建并提交审批' : '确定'" :ok-button-props="{ props: { disabled: formMode === 'jobs' && !form.jobId } }" :mask-closable="!saving" :closable="!saving" @cancel="closeForm" @ok="save">
      <a-form-model layout="vertical" :model="form">

        <template v-if="['add', 'edit'].includes(formMode)"><a-form-model-item label="已签署生效合同" required><a-select v-model="form.contractId" show-search option-filter-prop="children" :disabled="formMode === 'edit' || !!form.draftProjectId" placeholder="选择合同，自动关联客户" @change="selectProjectContract"><a-select-option v-for="c in options.contracts || []" :key="c.id" :value="c.id">{{ c.customerName }} · {{ c.name }} · {{ c.code }}（已有 {{ c.projectCount }} 个项目）</a-select-option></a-select></a-form-model-item><a-form-model-item label="项目名称" required><a-input v-model="form.name" :max-length="200" /></a-form-model-item><a-form-model-item v-if="formMode === 'add'" label="关联交接单">
          <a-select v-model="form.handoverId" allow-clear show-search option-filter-prop="children" :disabled="!form.contractId || handoversLoading" :loading="handoversLoading" :placeholder="form.contractId ? '可选：选择已审批通过的交接单' : '请先选择合同'" :not-found-content="handoverLoadError ? '交接单加载失败' : '暂无已审批通过的交接单'">
            <a-select-option v-for="h in availableHandovers" :key="h.id" :value="h.id">{{ h.title }} · V{{ h.sourceVersionNo || 1 }} · {{ handoverStatusLabel(h.status) }} · {{ handoverUsage(h) }}</a-select-option>
          </a-select>
          <template slot="extra"><span v-if="handoverLoadError">交接单加载失败，<a @click="loadAvailableHandovers">重新加载</a></span><span v-else-if="handoversLoading">正在加载合同交接单…</span><span v-else-if="form.contractId && !availableHandovers.length">暂无已审批通过的交接单，请先完成交接审批；也可暂不关联。</span><span v-else>已审批交接单可供多个项目使用；每个项目保存自己采用的审批版本。</span> <a v-if="form.contractId && !handoversLoading && !handoverLoadError" @click="loadAvailableHandovers">刷新交接单</a></template>
        </a-form-model-item><a-form-model-item label="项目负责人" required><a-select v-model="form.managerUserId" :disabled="formMode === 'edit' && !!formRow.managerUserId" show-search option-filter-prop="children" placeholder="请选择项目部及其下属部门的在职人员"><a-select-option v-for="u in options.managers || []" :key="u.id" :value="u.id">{{ u.name }}{{ u.deptName ? ' · ' + u.deptName : '' }}</a-select-option></a-select></a-form-model-item><a-alert v-if="formMode === 'add'" type="info" show-icon class="space-bottom" message="负责人随项目一起提交，按已配置的创建项目流程审批或办理，通过后项目生效。" /><a-form-model-item label="项目服务类型" required><a-select v-model="form.serviceType" show-search option-filter-prop="children"><a-select-option v-for="t in options.serviceTypes || []" :key="t.value" :value="t.value">{{ t.label }}</a-select-option></a-select></a-form-model-item>
        <a-form-model-item label="提成方案">
          <a-select v-model="form.commissionSchemeCode" allow-clear show-search option-filter-prop="children" placeholder="选填，不选择则本项目不设提成">
            <a-select-option v-for="scheme in commissionSchemeOptions" :key="scheme.code" :value="scheme.code" :disabled="scheme.disabled">{{ scheme.name }}</a-select-option>
          </a-select>
          <p class="muted">选用公司已启用的基础提成方案；留空表示本项目不设提成，不继承合同默认方案。</p>
          <p v-if="formMode === 'edit'" class="muted">原方案保留已选版本。修改适用于尚未核算的账单，已核算来源及审批记录保留；更换后请核对提成人员和月度草稿。</p>
          <p v-if="formMode === 'edit' && formRow.commissionInherited" class="muted">当前沿用历史合同默认方案，保留原选项不会改变历史配置。</p>
          <p v-if="selectedCommissionScheme?.config" class="muted">销售 {{ selectedCommissionScheme.config.salesRate }}% · PM {{ selectedCommissionScheme.config.pmRate }}% · 商务 {{ selectedCommissionScheme.config.commercialRate }}% · 中后台 {{ selectedCommissionScheme.config.backofficeRate }}%</p>
          <p v-if="selectedCommissionScheme?.netProfitType" class="muted">项目净利润＝{{ selectedCommissionScheme.netProfitFormula }}</p>
        </a-form-model-item><a-row :gutter="16"><a-col :span="12"><a-form-model-item label="项目开始时间"><a-input :value="projectFormPeriod.start" read-only placeholder="选择合同后自动带入" /></a-form-model-item></a-col><a-col :span="12"><a-form-model-item label="项目结束时间"><a-input :value="projectFormPeriod.end" read-only placeholder="选择合同后自动带入" /></a-form-model-item></a-col></a-row><p class="muted">项目起止时间取自合同服务期限。</p><a-form-model-item label="交付期限" required><a-input v-model="form.targetDate" type="date" /></a-form-model-item><a-form-model-item label="交付范围与要求"><a-textarea v-model="form.requirements" :rows="4" :max-length="4000" /></a-form-model-item><project-service-settings v-model="form" :options="options" :billing-mode="selectedFormContract?.billingMode || formRow.billingMode || 'monthly'" /></template>
        <template v-if="formMode === 'assign' || formMode === 'jobAssign'"><a-alert type="info" show-icon class="space-bottom" :message="formMode === 'jobAssign' ? '仅调整当前职位负责人，不改变项目主负责人，也不需要重新接单；后续项目移交会保留该职位分工。' : '选择项目主负责人和协作人员，默认职位统一跟随项目团队，无需逐个分配。单独指定的职位保留原负责人。'" /><delivery-people :key="formMode + '-' + form.projectId" v-model="form.ownerUserId" selectable @loaded="rememberPeople" @open-project="openDetail" /><a-form-model-item v-if="formMode === 'assign'" label="协作人员"><a-select v-model="form.collaborators" mode="multiple" show-search option-filter-prop="children" placeholder="可选多名协作人员"><a-select-option v-for="person in peopleOptions" :key="person.id" :value="person.id" :disabled="person.id === form.ownerUserId">{{ person.name }} · {{ person.employeeNo }}</a-select-option></a-select></a-form-model-item><a-form-model-item label="分配 / 移交说明"><a-textarea v-model="form.reason" :max-length="2000" :rows="2" /></a-form-model-item></template>
        <template v-if="formMode === 'jobs'"><template v-if="availableJobs.length"><a-form-model-item label="选择关联职位" required><a-select v-model="form.jobId" show-search option-filter-prop="children" placeholder="选择同一客户和合同下尚未关联的职位"><a-select-option v-for="job in availableJobs" :key="job.id" :value="job.id">{{ job.title }} · {{ job.code }} · {{ job.ownerName }}</a-select-option></a-select></a-form-model-item><div v-if="showModuleAction('jobs', 'add')" class="association-create"><span>需要增加新的岗位需求？</span><a-button type="link" size="small" @click="prepareJobFromAssociation">新建 JD 并关联</a-button></div><a-form-model-item label="关联说明"><a-textarea v-model="form.reason" :max-length="2000" /></a-form-model-item></template><div v-else class="association-empty"><a-icon type="solution" /><strong>暂无可关联的已有职位</strong><span>可以新建 JD，保存后会自动关联到当前项目。</span><a-button v-if="showModuleAction('jobs', 'add')" type="primary" @click="prepareJobFromAssociation">新建 JD 并关联</a-button></div></template>
        <template v-if="formMode === 'status'"><a-form-model-item label="变更状态" required><a-select v-model="form.status"><a-select-option v-for="item in transitionOptions" :key="item.value" :value="item.value">{{ item.label }}</a-select-option></a-select></a-form-model-item><a-alert type="info" class="space-bottom" show-icon message="项目结案将结束整个项目。请先处理待执行事项、月度履约、工资及人员安排；本月完成请到项目空间的“月度履约”办理。财务回款独立跟踪。" /><a-form-model-item label="变更说明"><a-textarea v-model="form.reason" :rows="3" :max-length="2000" /></a-form-model-item></template>
      </a-form-model>
      <template slot="footer"><a-button :disabled="saving" @click="closeForm">取消</a-button><a-button v-if="formMode === 'add'" :loading="saving" @click="saveProjectDraft">保存草稿</a-button><a-button type="primary" :loading="saving" :disabled="formMode === 'jobs' && !form.jobId" @click="save">{{ formMode === 'add' ? '创建并提交审批' : '确定' }}</a-button></template>
    </a-modal>
    <a-modal :visible="!!assignPerson" title="选择要分配的项目" @cancel="assignPerson = null" @ok="assignSelectedProject"><a-select v-model="selectedProjectId" show-search option-filter-prop="children" style="width:100%" placeholder="选择待分配或需移交的项目"><a-select-option v-for="project in assignableProjects" :key="project.id" :value="project.id">{{ project.name }} · {{ project.customerName }} · {{ statusInfo(project.status).label }}</a-select-option></a-select></a-modal>
  </div>
</template>
<script>
import { withModuleContexts } from '/src/utils/moduleContext.js'
import { deliveryRequest, handoverRequest, saveServiceJob, completeServiceJob } from '/src/api/eos/delivery/index.js'
import DeliveryPeople from './DeliveryPeople.vue'
import ProjectWorkforce from './ProjectWorkforce.vue'
import ProjectDepartmentPeople from './ProjectDepartmentPeople.vue'
import ProjectServiceSettings from './ProjectServiceSettings.vue'
import RecruitmentForm from '../../recruitment/components/RecruitmentForm.vue'
import { jobFields, field } from '../../recruitment/shared.js'
import { previousServiceMonth } from '../../crm/finance/statement.js'
import { recruitmentRequest } from '/src/api/eos/recruitment/index.js'
import ProjectDeletionDialog from './ProjectDeletionDialog.vue'
import { confirmProjectRecordDeletion } from '/src/utils/projectRecordDeletion.js'
import { deliveryModules, projectStatuses, recruitmentStages, recruitmentStageInfo, handoverStatusLabels, projectLifecycleStatus, statusInfo, formatTime, finished, eventLabels, jobAssignmentInfo } from '../shared.js'

export default {
  name: 'DeliveryWorkspace', components: { ProjectDeletionDialog, DeliveryPeople, RecruitmentForm, ProjectWorkforce, ProjectServiceSettings, ProjectDepartmentPeople }, mixins: [withModuleContexts(deliveryModules)],
  props: { mode: { type: String, default: 'projects' } },
  data: () => ({ deletingProject:null,canDeleteProjectTree:false,managementTab:'projects',managementMembers:[],managementCustomers:[],managementPeople:[],businessSummary:{},canViewDepartment:false,canViewBusiness:false,canViewProfit:false,canViewCommission:false,jobEditor: null, jobSaving: false, statuses: projectStatuses, recruitmentStages, handoverStatusLabels, eventLabels, rows: [], summary: {}, serviceTypes: [], pendingContracts: [], pendingVisible:false, query: { keyword: '', status: 'active', recruitmentStage: undefined, recruitmentRequired: undefined, serviceType: undefined, managerUnassigned: undefined }, mine: false, overdue: false, page: 1, pageSize: 10, total: 0, loading: false, options: {}, detail: {}, detailVisible: false, detailLoading: false, detailTab: 'overview', workforceInitialTab: 'employees', formMode: '', form: {}, formRow: {}, saving: false, availableJobs: [], availableHandovers: [], handoversLoading: false, handoverLoadError: false, handoversRequestId: 0, peopleOptions: [], assignPerson: null, selectedProjectId: undefined, assignableProjects: [], requestVersion: 0 }),
  computed: {
    netProfitColumn(){return {title:'项目净利润（元）',key:'projectNetProfit',scopedSlots:{customRender:'projectNetProfit'}}},
    commissionSchemeOptions(){const values=[...(this.options.commissionSchemes || [])];const current=this.formMode==='add'?{}:this.formRow;if(current.commissionSchemeCode&&!values.some(r=>r.code===current.commissionSchemeCode))values.push({...current.commissionSchemeSnapshot,code:current.commissionSchemeCode,name:(current.commissionSchemeName || current.commissionSchemeCode)+'（已停用／删除，可保留）',disabled:true});return values},
    selectedCommissionScheme(){if(this.formMode!=='add'&&this.form.commissionSchemeCode&&this.form.commissionSchemeCode===this.formRow.commissionSchemeCode&&this.formRow.commissionSchemeSnapshot?.config)return this.formRow.commissionSchemeSnapshot;return this.commissionSchemeOptions.find(r=>r.code===this.form.commissionSchemeCode)},
    selectedFormContract(){return (this.options.contracts||[]).find(c=>Number(c.id)===Number(this.form.contractId))},
    isWorkspace() { return ['overview', 'projects'].includes(this.mode) },
    availableStatuses() { return [{ value: 'all', label: '全部状态' }, ...this.statuses] },
    projectModule() { return this.mode === 'my' ? 'my' : 'projects' },
    projectPath() { return this.mode === 'my' ? '/my-projects' : '/projects' },
    pageTitle() { return { my: '我的项目', overview: '项目总览', projects: '项目总览', people: '交付人员' }[this.mode] },
    pageDescription() { return { my: '查看本人作为销售、项目负责人、交付负责人、协作人员或职位负责人参与的项目及招聘进度；按项目去重。', overview: '创建时指定项目负责人并提交审批；按是否需要招聘区分职位交付与项目空间；项目员工、结算和工资按项目分别管理。', projects: '管理已签约项目。项目负责人、交付负责人和办事负责人分工独立。', people: '查看每位交付人员当前主负责、协作的项目和职位负荷，再手动选择分配。' }[this.mode] },
    drawerWidth() { return window.innerWidth < 1000 ? '96%' : '78%' },
    modalWidth() { return window.innerWidth < 1000 ? '96%' : 1050 },
    projectFormPeriod(){const contract=(this.options.contracts||[]).find(c=>String(c.id)===String(this.form.contractId));return {start:contract?.projectStartDate||this.formRow.projectStartDate||'',end:contract?.projectEndDate||this.formRow.projectEndDate||''}},
    managementDepartments(){return [...new Map(this.managementMembers.map(m=>[m.deptId,{id:m.deptId,name:m.deptName}])).values()]},
    selectedManagementMember(){return this.managementMembers.find(m=>String(m.userId)===String(this.query.userId))?.userName||'指定人员'},
    managementMetrics(){return [...(this.canViewBusiness?[{key:'settlementAmount',label:'客户结算总额'},{key:'netReceivedAmount',label:'净回款总额'},{key:'outstandingAmount',label:'待回款总额'}]:[]),...(this.canViewProfit?[{key:'costAmount',label:'已核对成本'},{key:'grossMargin',label:'已核对项目毛利'}]:[]),...(this.canViewCommission?[{key:'accountedCommission',label:'人员已核算提成'},{key:'pendingApprovalCommission',label:'待审批提成'}]:[])]},
    overviewMetrics() {
      return [
        { key: 'total', label: '关联项目总数（含历史）', query: { status: 'all' } },
        { key: 'active', label: '履约中', query: { status: 'active' } },
        { key: 'overdue', label: '履约逾期' }
      ]
    },
    projectColumns() { const columns = [{ title: '项目 / 客户合同', key: 'project', width: 245, scopedSlots: { customRender: 'project' } }, { title: '负责人', key: 'owners', width: 205, scopedSlots: { customRender: 'owners' } }, { title: '岗位 / 服务进度', key: 'progress', width: 155, scopedSlots: { customRender: 'progress' } }, { title: '招聘服务', key: 'recruitmentService', width: 105, scopedSlots: { customRender: 'recruitmentService' } }, { title: '关联职位 / 服务内容', key: 'associatedJobs', width: 245, scopedSlots: { customRender: 'associatedJobs' } }, { title: '项目时间', key: 'projectPeriod', width: 215, scopedSlots: { customRender: 'projectPeriod' } }, { title: '状态', key: 'state', width: 180, scopedSlots: { customRender: 'state' } }, { title: '创建时间', dataIndex: 'createTime', key: 'createTime', width: 180, scopedSlots: { customRender: 'createdTime' } }, { title: '操作', key: 'actions', width: this.isWorkspace ? 230 : 170, fixed: 'right', scopedSlots: { customRender: 'actions' } }];if(this.isWorkspace){if(this.canViewProfit)columns.splice(columns.length-2,0,this.netProfitColumn);if(this.canViewBusiness||this.canViewCommission)columns.splice(columns.length-2,0,{title:'经营情况（元）',key:'managementMoney',scopedSlots:{customRender:'managementMoney'}});if(this.canViewProfit)columns.splice(columns.length-2,0,{title:'毛利 / 成本（元）',key:'managementProfit',scopedSlots:{customRender:'managementProfit'}});return columns.map(({width,fixed,...column})=>column)}return columns },
    projectTableWidth() { return this.projectColumns.reduce((total, column) => total + Number(column.width || 0), 0) },
    jobColumns() { return [{ title: '招聘职位', key: 'job', scopedSlots: { customRender: 'job' } }, { title: '需求确认', dataIndex: 'demandStatus', key: 'demandStatus', scopedSlots: { customRender: 'jobDemand' } }, { title: '执行负责人', key: 'jobOwner', scopedSlots: { customRender: 'jobOwner' } }, { title: '交付进展', key: 'jobProgress', scopedSlots: { customRender: 'jobProgress' } }, { title: '创建时间', dataIndex: 'createTime', key: 'createTime', width: 170, customRender: value => formatTime(value) }, { title: '操作', key: 'jobAction', scopedSlots: { customRender: 'jobAction' } }] },
    pagination() { return { current: this.page, pageSize: this.pageSize, total: this.total, showSizeChanger: true, showTotal: total => `共 ${total} 个项目` } },
    formTitle() { return { add: '新建客户交付项目', edit: '修改项目', assign: '查看负荷并分配项目', jobAssign: '单独分配职位负责人', jobs: '关联已有招聘职位', status: '项目状态与结案' }[this.formMode] || '' },
    transitionOptions() { const state = projectLifecycleStatus(this.formRow); return [...(state === 'active' ? [{ value: 'paused', label: '暂停项目' }] : []), ...(state === 'paused' ? [{ value: 'resume', label: '恢复暂停前状态' }] : []), ...(state === 'active' ? [{ value: 'completed', label: '整个项目验收结案' }] : []), { value: 'cancelled', label: '取消项目（保留历史）' }] }
  },
  watch: { '$route.query': { handler() { this.readRoute() } } },
  methods: {
    statusInfo, recruitmentStageInfo, formatTime, finished, jobAssignmentInfo,
    managementMoney(value){return value==null?'—':Number(value).toLocaleString('zh-CN',{minimumFractionDigits:2,maximumFractionDigits:2})},
    departmentChanged(){this.$set(this.query,'userId',undefined);this.refresh()},
    clearManagementPeriod(){this.$set(this.query,'startMonth',undefined);this.$set(this.query,'endMonth',undefined);this.refresh()},
    selectManagementMember(member){this.$set(this.query,'userId',member.userId);this.query.status='all';this.query.recruitmentStage=undefined;this.overdue=false;this.mine=false;this.managementTab='projects';this.refresh()},
    clearManagementMember(){this.$set(this.query,'userId',undefined);this.refresh()},
    clearManagementResults(){this.canDeleteProjectTree=false;this.rows=[];this.total=0;this.summary={};this.businessSummary={};this.managementPeople=[];this.managementMembers=[];this.managementCustomers=[];this.canViewBusiness=false;this.canViewProfit=false;this.canViewCommission=false;this.canViewDepartment=false;this.pendingContracts=[]},
    async openProjectCommission(){if(await this.checkModuleAction({module:'commission',label:'项目提成方案'})){this.detailVisible=false;await this.$router.push({path:'/finance/commission',query:{projectId:String(this.detail.id),tab:'departments'}})}},
    serviceContents(row) { return [['payrollService','代发工资'],['socialInsuranceService','代缴社保'],['housingFundService','代缴公积金'],['commercialInsuranceService','商业保险']].filter(([key])=>row.serviceConfig?.[key]===true).map(([,label])=>label).join('、') || '未勾选' },
    isRiskService(row) { return row?.serviceJdRequired == null ? row?.serviceFormRequired===true || row?.recruitmentRequired===false : row.serviceJdRequired === true || row.serviceJdRequired === 1 },
    isNonRecruitment(row) { return row?.recruitmentRequired === false || row?.recruitmentRequired === 0 },
    projectState(row) { return statusInfo(projectLifecycleStatus(row)) },
    showGuidance(row) { return this.isWorkspace && row.status !== 'draft' && !finished(row) && row.status!=='paused' && row.workflowStatus!=='running' && (!row.managerUserId || this.isNonRecruitment(row) || row.status==='unassigned') },
    async createHandover() {
      if (await this.checkModuleAction({ module: 'handovers', action: 'add', label: '创建交接单' })) {
        await this.$router.push({ path: '/delivery/handovers', query: { create: '1' } })
      }
    },
    metricSelected(metric) {
      return metric.key === 'overdue' ? this.overdue : this.query.status === metric.query.status && !this.query.recruitmentStage
    },
    selectMetric(metric) {
      this.managementTab = 'projects'
      if (metric.key === 'overdue') this.overdue = !this.overdue
      else {
        this.query.status = this.metricSelected(metric) ? 'active' : metric.query.status
        this.query.recruitmentStage = undefined
        this.query.managerUnassigned = undefined
      }
      this.refresh()
    },
    recruitmentFilterChanged() { if(this.query.recruitmentRequired==='0')this.query.recruitmentStage=undefined;if(!this.availableStatuses.some(item=>item.value===this.query.status))this.query.status='active';this.refresh() },
    error(error) { this.$message.error(error.message || '操作失败，请刷新后重试') },
    payload(event) { try { return event.payloadJson ? JSON.parse(event.payloadJson) : event } catch (_) { return {} } },
    visibleEvents(row) { return (row.events || []).filter(event => this.mode !== 'my' || event.eventType !== 'followup') },
    canAct(action, row) { if (this.mode === 'my' && action !== 'accept') return false; return row.status !== 'draft' && !finished(row) && row.workflowStatus !== 'running' && this.showModuleAction(this.projectModule) && this.showModuleAction(this.projectModule, action) },
    moreActions(row) { if (row.status === 'draft' || finished(row) || row.workflowStatus === 'running') return []; const actions = this.mode === 'my' ? [...(row.canAccept ? [{ key: 'accept', label: '确认接单' }] : [])] : [...(this.isNonRecruitment(row) ? [] : [{ key: 'assign', label: row.ownerUserId ? '调整分配 / 移交' : '分配交付人员' }]), ...(row.canAccept ? [{ key: 'accept', label: '确认接单' }] : []), { key: 'status', label: '暂停 / 恢复 / 结案' }]; return actions.filter(action => this.canAct(action.key, row)) },
    detailActions(row) { return this.moreActions(row).filter(action => action.key !== 'jobs') },
    nextStep(row) {
      if (!row.managerUserId) return { title: '完善历史项目信息', button: '修改项目', hint: '历史项目尚未指定负责人，请在修改项目中补齐。', icon: 'edit', action: 'edit', available: this.canAct('edit', row) }
      if (this.isNonRecruitment(row)) return { title: ['submitted','approving'].includes(row.handoverStatus)?'办理项目交接':Number(row.confirmedHandoverVersion)>0?'维护项目人员与履约':'完善首次交接', button: '进入项目空间', hint: '交接确认后锁定；人员归属项目外包人员，工资与客户结算独立办理。', icon: 'form', action: 'serviceForms', available: true }
      if (Number(row.jobCount || 0) === 0) {
        const canCreate = this.canAct('jobs', row) && this.showModuleAction('jobs', 'add')
        const canAssociate = this.canAct('jobs', row)
        return {
          title: '准备职位',
          button: canCreate ? '新增职位' : canAssociate ? '关联职位' : '职位权限不足',
          hint: '先建立或关联 JD，再确认职位需求。',
          icon: canCreate ? 'plus' : 'link',
          action: canCreate ? 'createJob' : 'associateJob',
          available: canCreate || canAssociate
        }
      }
      if (!row.readyForAssignment) {
        return {
          title: '确认职位需求',
          button: this.showModuleAction('jobs', 'demand') ? '查看并确认' : '等待需求确认',
          hint: '职位需求确认后，才能分配交付人员。',
          icon: 'check-circle',
          action: 'confirmDemand',
          available: this.showModuleAction('jobs', 'demand')
        }
      }
      return {
        title: '分配交付人员',
        button: this.canAct('assign', row) ? '查看负荷并分配' : '等待分配权限',
        hint: '职位需求已确认，可查看人员负荷后分配。',
        icon: 'team',
        action: 'assign',
        available: this.canAct('assign', row)
      }
    },
    async runNextStep(row) {
      const step = this.nextStep(row)
      if (!step.available) return
      if (step.action === 'serviceForms') return this.openWorkforce(row, 'forms')
      if (step.action === 'monthlyStatement') { if (!(await this.checkModuleAction({ module: 'statements', label: '登记项目账单' }))) return; await this.$router.push({ path: '/finance/statements', query: { create: '1', contractId: String(row.contractId), projectId: String(row.id), serviceMonth: previousServiceMonth() } }) } else if (step.action === 'serviceJobs') { await this.openDetail(row.id, 'jobs') } else if (step.action === 'createJob') {
        await this.openProjectJob(row)
      } else if (step.action === 'associateJob') {
        await this.openForm('jobs', row)
      } else if (step.action === 'edit') {
        await this.openForm('edit', row)
      } else if (step.action === 'confirmDemand') {
        await this.openDetail(row.id, 'jobs')
      } else if (step.action === 'assign') {
        await this.openForm('assign', row)
      }
    },
    canAssignJob(job) { return !this.isRiskService(this.detail) && this.canAct('assign_job', this.detail) && Number(this.detail.ownerUserId) > 0 && ['pending', 'active', 'guarantee'].includes(this.detail.status) && !['closed', 'completed', 'deleted'].includes(job.status) },
    tableMoreActions(row) {
      const actions=this.moreActions(row).filter(action=>this.mode==='my'?action.key!=='accept':row.status!=='unassigned'||action.key!=='assign')
      if(this.mode==='my')return actions
      if(this.isWorkspace && this.canDeleteProjectTree)actions.push({key:'deleteProjectTree',label:'删除项目'})
      if(row.status==='active'&&!this.isNonRecruitment(row)&&this.canAct('status',row))actions.push({key:'guarantee',label:'招聘转入保证期跟踪'})
      if(this.showModuleAction('projects')) {
        if(this.isNonRecruitment(row))actions.unshift({key:'serviceForms',label:'项目交接'})
        actions.push({key:'employees',label:'项目员工'})
      }
      if(!this.isNonRecruitment(row)&&this.canAct('jobs',row)) {
        if(this.showModuleAction('jobs','add'))actions.unshift({key:'createJob',label:'新增 JD'})
      }
      const primary=this.showGuidance(row)&&this.nextStep(row).available?this.nextStep(row).action:''
      return actions.filter(action=>action.key!==primary)
    },
    guidance(row) { if (row.workflowStatus === 'running') return '当前项目操作正在审批，请等待审批完成。'; if (this.mode === 'my') { if (row.canAccept) return 'PM 已准备好 JD，确认接单后从职位与招聘进度推进候选人。'; return '展开查看 JD，并从招聘流程办理；岗位新增、需求变更请联系项目部 PM。' } if (this.isNonRecruitment(row)) return !row.managerUserId ? '下一步：指定项目负责人，按合同约定提供服务。' : '下一步：进入项目空间完成交接 → 录入项目外包人员 → 提交月度工资供人事核对。财务独立登记客户账单、开票及回款。'; if (!row.managerUserId) return '下一步：先指定项目负责人，再准备招聘职位。'; return { unassigned: row.readyForAssignment ? 'JD 已确认，下一步：查看人员负荷并分配交付人员。' : '下一步：PM 先新建或关联 JD，完成需求确认，再分配交付人员。', pending: '下一步：交付主负责人在这里确认接单，待办也可直接进入本项目。', active: '下一步：交付人员按已确认 JD 在招聘流程推进候选人；新增岗位由 PM 准备。', paused: '项目已暂停；恢复时保留原交付期限，如需调整请修改项目。', guarantee: '下一步：跟踪候选人保证期，处理补招和异常后办理验收结案。', completed: '项目已结案，历史记录保留；后续财务回款仍在财务模块跟踪。', cancelled: '项目已取消，关联职位和操作历史保留。' }[row.status] || '' },
    handoverUsage(h) { const total = Number(h.projectCount || 0); return total ? `已关联${total}个进行中项目` : '暂无进行中项目' },
    handoverStatusLabel(status) { return handoverStatusLabels[status] || status },
    async loadAvailableHandovers() {
      const form = this.form
      const contractId = form.contractId
      const requestId = ++this.handoversRequestId
      this.availableHandovers = []
      this.handoverLoadError = false
      this.handoversLoading = !!contractId
      if (!contractId) return
      const current = () => requestId === this.handoversRequestId && this.form === form && String(this.form.contractId) === String(contractId)
      try {
        const response = await handoverRequest(`/contracts/${contractId}/handovers/available`)
        if (current()) {
          this.availableHandovers = response.data || []
          if (this.form.handoverId && !this.availableHandovers.some(h => String(h.id) === String(this.form.handoverId))) this.$set(this.form, 'handoverId', undefined)
        }
      } catch (error) {
        if (current()) { this.handoverLoadError = true; this.error(error) }
      } finally {
        if (current()) this.handoversLoading = false
      }
    },
    async selectProjectContract(id) {
      this.$set(this.form, 'contractId', id)
      this.$set(this.form, 'handoverId', undefined)
      const contract = (this.options.contracts || []).find(c => Number(c.id) === Number(id))
      if (contract) {
        if (!this.form.name?.trim()) this.$set(this.form, 'name', contract.name)
        this.$set(this.form, 'targetDate', contract.projectEndDate || '')
        this.$set(this.form, 'serviceType', undefined)
      }
      await this.loadAvailableHandovers()
    },
    async returnToHandover(){const id=Number(this.$route.query.returnHandoverId);if(Number.isSafeInteger(id)&&id>0&&await this.checkModuleAction({module:'handovers',label:'继续办理项目交接'}))return this.$router.push({path:'/delivery/handovers',query:{handleId:String(id)}})},
    async createPendingProject(contract){if(await this.openForm('add')){this.pendingVisible=false;this.selectProjectContract(contract.id)}},
    async readRoute() { if (this.$route.meta?.component !== deliveryModules[this.mode]?.component) return;const q=this.$route.query;if(this.isWorkspace){for(const key of ['deptId','userId','customerId','startMonth','endMonth','keyword'])this.$set(this.query,key,q[key]||undefined);this.managementTab=q.view==='people'?'people':'projects'}this.$set(this.query,'contractId',q.contractId||undefined);if(q.create==='1'){const opened=await this.openForm('add');if(opened&&q.contractId)await this.selectProjectContract(Number(q.contractId));if(opened&&q.handoverId){const handover=this.availableHandovers.find(h=>String(h.id)===String(q.handoverId));if(handover)this.$set(this.form,'handoverId',handover.id);else this.$message.warning('交接单已变更或暂不可关联，请重新选择已审批交接单')}if(opened&&q.managerUserId&&(this.options.managers||[]).some(u=>Number(u.id)===Number(q.managerUserId)))this.$set(this.form,'managerUserId',Number(q.managerUserId));const query={...q};delete query.create;delete query.managerUserId;delete query.handoverId;await this.$router.replace({path:this.$route.path,query});return}this.query.status=this.isWorkspace||this.mode==='my'?(q.managerUnassigned==='1'?'manager_unassigned':q.status||'active'):'active';this.query.recruitmentStage=q.recruitmentStage||undefined;if(['manager_unassigned','unassigned','pending','guarantee'].includes(this.query.status)){this.query.recruitmentStage=this.query.status;this.query.status='active'}this.query.managerUnassigned=undefined;this.query.recruitmentRequired=this.isWorkspace&&['0','1'].includes(q.recruitmentRequired)?q.recruitmentRequired:undefined;this.query.serviceType=this.isWorkspace?q.serviceType||undefined:undefined;if(this.query.recruitmentRequired==='0')this.query.recruitmentStage=undefined;this.overdue=this.isWorkspace&&q.overdue==='1';this.mine=this.isWorkspace&&q.mine==='1';this.page=Math.max(1,Number(q.pageNum)||1);this.pageSize=Math.min(100,Math.max(1,Number(q.pageSize)||this.pageSize));await this.load(); if (['projects', 'my'].includes(this.mode) && q.projectId) { const project = await this.openDetail(Number(q.projectId),q.tab==='handover'?'handover':q.tab==='people'?'workforce':undefined); if(project && q.tab === 'workforce'){this.detailTab='workforce';this.workforceInitialTab='forms'} if (project && q.assign === '1') { await this.openForm('assign', project); if (q.userId) this.form.ownerUserId = Number(q.userId) } } },
    async load() { if (this.mode === 'people') return; const version = ++this.requestVersion; this.loading = true; try { const response = await deliveryRequest(this.projectPath, { ...this.query, pageNum: this.page, pageSize: this.pageSize, mine: this.mine ? '1' : undefined, overdue: this.mode === 'my' ? undefined : this.overdue ? '1' : undefined }); if (version !== this.requestVersion) return; this.rows = response.rows || [];this.pendingContracts=response.pendingContracts||[]; this.summary = response.summary || {};if(this.isWorkspace){this.canDeleteProjectTree=response.canDeleteProjectTree===true;this.businessSummary=response.businessSummary||{};this.managementPeople=response.people||[];this.managementMembers=response.members||[];this.managementCustomers=response.customers||[];this.canViewDepartment=response.canViewDepartment===true;this.canViewBusiness=response.canViewBusiness===true;this.canViewProfit=response.canViewProfit===true;this.canViewCommission=response.canViewCommission===true;if(!this.canViewDepartment)this.managementTab='projects'}this.serviceTypes=response.serviceTypes||this.serviceTypes; this.total = response.total || 0 } catch (error) { if (version === this.requestVersion){this.clearManagementResults();this.error(error)} } finally { if (version === this.requestVersion) this.loading = false } },
    refresh() { this.page = 1; this.load() },
    reset() { this.query = { keyword: '', contractId: undefined, status: 'active', recruitmentStage: undefined, managerUnassigned: undefined, recruitmentRequired: undefined, serviceType: undefined }; this.mine = false; this.overdue = false; this.refresh() },
    pageChanged(page) { this.page = page.current; this.pageSize = page.pageSize; this.load() },
    async goProjects(query = {}) { if (!(await this.checkModuleAction({ module: 'projects', label: '查看项目总览' }))) return; await this.$router.push({ path: '/delivery/projects', query }).catch(() => {}) },
    async openWorkforce(row, tab) { if(this.isNonRecruitment(row))return this.$router.push({path:'/delivery/projects/'+row.id+'/space',query:{tab:tab==='forms'?'handover':'people'}});this.workforceInitialTab = tab; await this.openDetail(row.id, 'workforce') },
    async openDetail(id, tab) { if (!(await this.checkModuleAction({ module: this.projectModule, label: '查看项目详情' }))) return; this.detailLoading = true; try { const detail = (await deliveryRequest(this.projectPath + '/' + id)).data; if(detail.id){await this.$router.push({path:'/delivery/projects/'+id+'/space',query:{tab:tab==='workforce'?'people':tab||'overview',...(this.isWorkspace?{from:'delivery-management',returnState:JSON.stringify({...this.query,mine:this.mine?'1':undefined,overdue:this.overdue?'1':undefined,view:this.managementTab,pageNum:this.page,pageSize:this.pageSize})}:{})}});return detail} this.detail = detail; if (tab) this.detailTab = tab; this.detailVisible = true; return detail } catch (error) { this.error(error) } finally { this.detailLoading = false } },
    async openForm(mode, row = {}) { if (mode === 'assign' && row.status === 'unassigned' && row.readyForAssignment === false) { this.$message.warning(row.assignmentBlockedReason || '请先准备并确认 JD'); this.detailTab = 'jobs'; await this.openDetail(row.id, 'jobs'); return } if (!(await this.checkModuleAction({ module: this.projectModule, action: mode === 'jobAssign' ? 'assign_job' : mode, label: '办理项目操作' }))) return; try { if(mode==='edit') row=(await deliveryRequest(this.projectPath+'/'+row.id)).data || row; this.formRow = row; this.handoversRequestId++; this.availableHandovers = []; this.handoversLoading = false; this.handoverLoadError = false; this.form = { projectId: row.id, revision: row.revision }; if (mode === 'add' || mode === 'edit') { this.options = (await deliveryRequest('/options')).data; if (mode === 'edit' && !(this.options.contracts || []).some(c => c.id === row.contractId)) this.options.contracts.push({ id: row.contractId, name: row.contractName, code: row.contractCode, customerName: row.customerName }); this.form = { ...this.form, name: row.name || '', contractId: row.contractId, managerUserId: row.managerUserId || undefined, targetDate: row.targetDate || '', requirements: row.requirements || '',serviceType:row.serviceType || undefined,serviceConfig:{...(row.serviceConfig || {})},serviceFeeRule:row.serviceFeeRule || '',commissionSchemeCode:row.commissionSchemeCode || undefined }; if(mode==='add'&&row.status==='draft'){this.form={...this.form,...row.draftPayload,draftProjectId:row.id,revision:row.revision};await this.loadAvailableHandovers()}else if(mode==='add'&&row.contractId) await this.selectProjectContract(row.contractId) } if (mode === 'assign') { this.form = { ...this.form, ownerUserId: row.ownerUserId || undefined, collaborators: (row.members || []).filter(m => m.memberRole === 'collaborator').map(m => m.userId), reason: '' }; const response = await deliveryRequest('/people', { pageSize: 200 }); this.peopleOptions = response.rows || [] } if (mode === 'jobs') { this.availableJobs = (await deliveryRequest(this.projectPath + '/' + row.id + '/available-jobs')).data || []; this.form.operation = 'link' } if (mode === 'status') this.$set(this.form, 'status', undefined); this.formMode = mode; return true } catch (error) { this.error(error) } },
    async prepareJobFromAssociation() { const row = this.formRow; if (!row?.id) return; this.formMode = ''; try { this.detail = (await deliveryRequest(this.projectPath + '/' + row.id)).data; await this.createJob() } catch (error) { this.error(error) } },
    closeForm() { if (!this.saving) { this.handoversRequestId++; this.handoversLoading = false; this.formMode = '' } },
    rememberPeople(people) { const map = new Map(this.peopleOptions.map(person => [person.id, person])); people.forEach(person => map.set(person.id, person)); this.peopleOptions = [...map.values()] },
    async runAction(action, row) { if(action==='deleteProjectTree'){this.deletingProject=row.id;return} if(action==='guarantee')return this.$antdconfirm({title:'招聘转入保证期跟踪？',content:'仅调整招聘进度，项目仍保持履约中。',onOk:()=>this.submit('status',{projectId:row.id,revision:row.revision,status:'guarantee'})});if(action==='serviceForms')return this.openWorkforce(row,'forms');if(action==='employees')return this.openWorkforce(row,'employees');if(action==='createJob')return this.openProjectJob(row);if(action==='associateJob')return this.openForm('jobs',row);if (action === 'accept') return this.$antdconfirm({ title: '确认接单？', content: `项目：${row.name}，交付期限：${row.targetDate}。接单后请按已确认 JD 在招聘流程推进候选人。`, onOk: () => this.submit('accept', { projectId: row.id, revision: row.revision }) }); await this.openForm(action, row) },
    async submit(action, body) { const response = await this.submitConfiguredAction(action, { ...body, title: body.title || `${this.formTitle || action}：${this.formRow.name || body.name || this.detail.name || '项目'}` }, '提交项目操作', this.projectModule); if (!response) return false; this.$message.success(response.data.status === 'pendingApproval' ? '已提交审批，通过后生效' : '操作已生效'); await this.load(); const id = response.data.result?.id || body.projectId;if(action==='add'&&response.data.status==='completed'&&id){await this.$router.push({path:'/delivery/projects/'+id+'/space',query:{tab:'handover'}});return true} if (this.detailVisible && id) await this.openDetail(id); return true },
    async editDraft(row) { const detail=(await deliveryRequest('/projects/'+row.id)).data;await this.openForm('add',detail) },
    async saveProjectDraft() { if(this.saving)return;if(!this.form.name?.trim()||!this.form.contractId)return this.$message.warning('请先选择合同并填写项目名称');this.saving=true;try{await handoverRequest('/projects/drafts','post',this.form);this.formMode='';this.query.status='draft';this.query.recruitmentStage=undefined;await this.load();this.$message.success('项目草稿已保存，尚未生效')}catch(error){this.error(error)}finally{this.saving=false} },
    async removeProject(row) { try { await confirmProjectRecordDeletion(this,'/projects/'+row.id,()=>this.load()) } catch(error) { this.error(error) } },
    async save() { if (this.saving) return; if (this.formMode === 'add' && this.handoversLoading) return this.$message.warning('交接单正在加载，请稍候'); if (['add', 'edit'].includes(this.formMode) && !this.form.managerUserId) return this.$message.warning('请选择项目负责人'); if (['add', 'edit'].includes(this.formMode) && this.form.managerUserId && !(this.options.managers || []).some(u => u.id === this.form.managerUserId)) return this.$message.warning('请重新选择项目部及其下属部门的在职负责人'); if (['add', 'edit'].includes(this.formMode) && (!this.form.name?.trim() || !this.form.contractId || !this.form.targetDate)) return this.$message.warning('请填写项目名称、生效合同和交付期限'); if(['add','edit'].includes(this.formMode)&&!this.form.serviceType)return this.$message.warning('请选择项目服务类型'); if (['assign', 'jobAssign'].includes(this.formMode) && !this.form.ownerUserId) return this.$message.warning(this.formMode === 'jobAssign' ? '请选择职位执行负责人' : '请选择交付主负责人'); if (this.formMode === 'jobs' && !this.form.jobId) return this.$message.warning('请选择关联职位'); this.saving = true; try { if (await this.submit(this.formMode === 'jobAssign' ? 'assign_job' : this.formMode, ['add','edit'].includes(this.formMode) ? {...this.form,commissionSchemeCode:this.form.commissionSchemeCode || null} : this.form)) this.formMode = '' } catch (error) { this.error(error) } finally { this.saving = false } },
    async openJobAssign(job) {
      if (!this.canAssignJob(job)) return this.$message.warning('请先分配项目交付人员；暂停或结束的项目及已结束职位不能调整分工')
      if (!(await this.openForm('jobAssign', this.detail))) return
      this.form = { projectId: this.detail.id, revision: this.detail.revision, operation: 'assign', assignmentMode: 'individual', jobId: job.id, jobRevision: job.revision, ownerUserId: job.ownerUserId, reason: '' }
    },
    restoreJobAssignment(job) {
      if (!this.canAssignJob(job) || Number(job.customAssignment) !== 1) return
      this.$antdconfirm({ title: '恢复跟随项目？', content: `职位“${job.title}”将跟随项目负责人 ${this.detail.ownerName || ''} 及协作团队，后续随项目移交更新。已有候选人顾问及提成归属保留。`, onOk: () => this.submit('assign_job', { projectId: this.detail.id, revision: this.detail.revision, operation: 'assign', assignmentMode: 'project', jobId: job.id, jobRevision: job.revision, reason: '职位恢复跟随项目', title: '恢复职位跟随项目：' + job.title }) })
    },
    unlinkJob(job) { this.$antdconfirm({ title: '解除职位关联？', content: '仅允许解除尚无招聘记录的职位，职位本身会保留。', onOk: () => this.submit('unlink_job', { projectId: this.detail.id, revision: this.detail.revision, operation: 'unlink', jobId: job.id, reason: '解除尚无招聘记录的职位关联' }) }) },
    async chooseProject(person) { if (!(await this.checkModuleAction({ module: 'projects', action: 'assign', label: '分配项目' }))) return; try { const response = await deliveryRequest('/assignable-projects'); this.assignableProjects = response.data || []; this.assignPerson = person; this.selectedProjectId = undefined } catch (error) { this.error(error) } },
    async assignSelectedProject() { if (!this.selectedProjectId) return this.$message.warning('请选择项目'); const person = this.assignPerson; this.assignPerson = null; await this.goProjects({ projectId: String(this.selectedProjectId), assign: '1', userId: String(person.id) }) },
    async openProjectJob(row) { await this.$router.push({path:'/delivery/projects/'+row.id+'/space',query:{tab:'jobs'}}) },
    async createJob(existing) {
      if (this.mode === 'my') return
      const service = this.isRiskService(this.detail)
      if (!(await this.checkModuleAction({ module: 'projects', action: service ? 'service_followup' : 'jobs', label: '新建项目 JD' }))) return
      if (!service && !(await this.checkModuleAction({ module: 'jobs', action: 'add', label: '新建项目 JD' }))) return
      try {
        const opts = service ? (await deliveryRequest('/options')).data : (await recruitmentRequest('/options')).data
        opts.users = opts.users || opts.managers || []
        opts.customers = [{ id: this.detail.customerId, name: this.detail.customerName }]
        if (!(opts.contracts || []).some(c => c.id === this.detail.contractId)) (opts.contracts || (opts.contracts = [])).push({ id: this.detail.contractId, customerId: this.detail.customerId, name: this.detail.contractName })
        const owner = this.detail.managerUserId || opts.currentUserId
        const base = jobFields(opts).map(f => ({ ...f, disabled: ['customerId', 'contractId'].includes(f.key) }))
        const fields = service ? [...base.slice(0, 4), field('socialInsurance', '社保购买说明', 'textarea', { max: 4000 }), field('housingFund', '公积金购买说明', 'textarea', { max: 4000 }), field('commercialInsurance', '商保购买说明', 'textarea', { max: 4000 })] : base
        this.jobEditor = { projectId: this.detail.id, projectRevision: this.detail.revision, service, jobId: existing?.id, fields, initial: { customerId: this.detail.customerId, contractId: this.detail.contractId, ownerUserId: owner, headcount: 1, salaryMin: 0, salaryMax: 0, targetDate: this.detail.targetDate, cycleDays: 30, minRecommendations: 3, feedbackDays: 3, collaborators: [], ...(existing || {}), ...(existing?.serviceDetails || {}) } }
      } catch (error) { this.error(error) }
    },
    async saveProjectJob(fields) {
      if (this.jobSaving || !this.jobEditor) return
      this.jobSaving = true
      try {
        const service = this.jobEditor.service
        const response = service ? await saveServiceJob(this.jobEditor.projectId, this.jobEditor.jobId, fields) : await recruitmentRequest('/jobs', 'post', { ...fields, projectId: this.jobEditor.projectId, projectRevision: this.jobEditor.projectRevision })
        const id = this.jobEditor.projectId
        this.jobEditor = null
        this.$message.success(service ? '服务 JD 草稿已保存，请在 JD 列表提交' : response.data?.projectLinkStatus === 'pendingApproval' ? 'JD 已创建，关联申请已提交审批，通过后在项目中确认需求' : 'JD 已创建并自动关联，请完成需求确认后再分配')
        await this.load(); await this.openDetail(id, 'jobs')
      } catch (error) { this.error(error) } finally { this.jobSaving = false }
    },
    async submitServiceJob(job) {
      this.$antdconfirm({ title: '确认提交服务 JD？', content: '系统按按钮已发布的流程处理审批，由配置了办事负责人字段的审批节点指定人员并发送办理待办。', onOk: async () => {
        const response = await this.submitConfiguredAction('service_followup', { projectId: this.detail.id, revision: this.detail.revision, jobId: job.id, jobRevision: job.revision, title: '服务 JD 审批：' + job.title }, '提交服务 JD 审批', 'projects')
        if (response) { this.$message.success(response.data?.status === 'pendingApproval' ? '服务 JD 已提交审批' : '服务 JD 已生效'); await this.load(); await this.openDetail(this.detail.id, 'jobs') }
      } })
    },
    async finishServiceJob(job) {
      this.$antdconfirm({ title: '确认服务 JD 已办理完成？', content: '请确认本岗位的社保、公积金、商保事项已经按审批内容办理。', onOk: async () => { await completeServiceJob(this.detail.id, job.id, { revision: job.revision }); this.$message.success('已确认办理完成'); await this.load(); await this.openDetail(this.detail.id, 'jobs') } })
    },
    async confirmDemand(job) {
      const response = await this.submitConfiguredAction('demand', { entityId: job.id, revision: job.revision, title: 'JD 需求确认：' + job.title }, '确认 JD 需求', 'jobs')
      if (!response) return
      this.$message.success(response.data.status === 'pendingApproval' ? '需求已提交审批，通过后可分配' : 'JD 需求已确认，可分配交付人员')
      await this.load(); await this.openDetail(this.detail.id, 'jobs')
    },
    async viewJob(job) { if (!(await this.checkModuleAction({ module: 'jobs', label: '查看招聘职位' }))) return; this.$router.push({ path: '/delivery/jobs', query: { recordId: String(job.id) } }) },
    async viewPipeline(job) { if (!(await this.checkModuleAction({ module: 'pipeline', label: '查看招聘流程' }))) return; this.$router.push({ path: '/recruitment/pipeline', query: { jobId: String(job.id) } }) }
  },
  async created() { await this.ensureModuleContexts().catch(() => {}); this.readRoute() }
}
</script>
<style scoped>
.page-heading { display: flex; justify-content: space-between; gap: 16px; align-items: flex-start; margin-bottom: 22px; }
.page-heading h2 { margin-bottom: 8px; }
.heading-actions { display: flex; gap: 12px; flex-shrink: 0; }
.page-heading p, .muted, small { color: #8590a2; line-height: 1.7; }
small { display: block; }
.filters, .detail-actions { display: flex; align-items: center; flex-wrap: wrap; gap: 12px; margin-bottom: 18px; }
.filters .ant-input-search { width: 300px; max-width: 100%; }
.filters .ant-select { width: 180px; }
.filter-note { color: #8590a2; font-size: 12px; margin: -6px 0 16px; }
.row-actions { display: flex; flex-wrap: wrap; gap: 10px; }
.overview-next-step { display: flex; flex-direction: column; align-items: flex-start; gap: 6px; min-width: 170px; }
.overview-next-step + .row-actions { margin-top: 8px; }
.overview-next-step-title { color: #34485e; font-weight: 600; }
.overview-next-step-title .anticon { color: #11a99c; margin-right: 4px; }
.overview-next-step small { color: #78879a; line-height: 1.4; }
.overview-secondary-actions { display: flex; gap: 12px; }
.association-create { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin: -4px 0 16px; padding: 10px 12px; border: 1px solid #e8edf3; border-radius: 6px; color: #8590a2; }
.association-create .ant-btn { padding-left: 0; padding-right: 0; }
.association-empty { display: flex; min-height: 220px; flex-direction: column; align-items: center; justify-content: center; gap: 10px; padding: 24px; border: 1px dashed #d9e2ec; border-radius: 8px; background: #fafcfe; text-align: center; }
.association-empty > .anticon { color: #12ad9f; font-size: 28px; }
.association-empty strong { color: #253449; font-size: 15px; }
.association-empty > span { color: #8590a2; }
.summary-grid { display: grid; grid-template-columns: repeat(auto-fit,minmax(140px,1fr)); gap: 16px; margin-bottom: 26px; }
.metric { cursor: pointer; border-radius: 8px; }
.metric.selected { border-color: #12ad9f; background: #f0fbf8; }
.metric strong { display: block; font-size: 30px; margin: 8px 0; color: #12ad9f; }
.metric small { font-size: 12px; }
.danger { color: #e05252; }
.space-bottom { margin-bottom: 16px; }
.pre-wrap { white-space: pre-wrap; overflow-wrap: anywhere; }
.associated-jobs { display: flex; flex-direction: column; gap: 3px; }
.service-content { display: flex; flex-direction: column; gap: 4px; line-height: 1.7; }
.service-content-label { color: #8590a2; }
.project-period > div { white-space: nowrap; }
.unlinked-job { color: #cf1322; font-weight: 600; }
.delivery-workspace ::v-deep .project-overview-table .ant-table-header-column { white-space: nowrap; word-break: keep-all; }
.delivery-workspace ::v-deep .project-overview-table .ant-table-thead > tr > th { white-space: nowrap; word-break: keep-all; }
.delivery-workspace ::v-deep .project-overview-table .ant-table-tbody > tr > td { vertical-align: middle; overflow-wrap: anywhere; }
@media(max-width: 900px) { .page-heading { flex-wrap: wrap; } }
.management-metrics{display:grid;grid-template-columns:repeat(auto-fit,minmax(180px,1fr));gap:12px;margin:12px 0 16px}.management-metric{padding:15px;border:1px solid var(--umm-border-color,#e5e6eb);border-radius:8px;min-width:0}.management-metric span{display:block;font-size:12px;color:var(--umm-text-secondary,#86909c)}.management-metric strong{display:block;font-size:23px;margin-top:10px;overflow-wrap:anywhere}.management-project-table{max-width:100%;overflow-x:auto}.management-project-table /deep/ table{width:100%;min-width:1120px}.management-project-table.with-finance /deep/ table{min-width:1420px}.management-project-table /deep/ th,.management-project-table /deep/ td{white-space:normal;overflow-wrap:anywhere}.filters input[type=month]{width:150px}@media(max-width:700px){.management-metrics{grid-template-columns:repeat(2,minmax(0,1fr))}.management-metric strong{font-size:19px}}
</style>
