<template>
  <page-header-wrapper :breadcrumb="$store.getters.breadcrumb">
    <a-card :bordered="false" class="workflow-management">
      <div class="workflow-heading">
        <div>
          <h2>{{ activeTab === 'approval' ? '审批流程' : activeTab === 'todo' ? '待办消息流程' : '审批工单' }}</h2>
          <p>{{ activeTab === 'approval' ? '待配置的申请可先设计节点，再到「基础设置」中手动开启。仅保留开始和结束时，开启后提交即自动通过。' : activeTab === 'todo' ? '查看审批节点和业务事件会向成员生成的待办消息。' : '查看全系统当前审批工单、发起人、当前节点与实际审批人。' }}</p>
        </div>
        <a-space>
          <a-button v-if="activeTab === 'approval' && canDesign" type="primary" icon="plus" @click="openCreate">新增审批流程</a-button>
          <a-button icon="reload" :loading="activeTab === 'approval' ? loading : activeTab === 'todo' ? todoLoading : ordersLoading" @click="refreshCurrent">刷新</a-button>
        </a-space>
      </div>
      <a-tabs v-model="activeTab" @change="tabChanged">
        <a-tab-pane key="approval" tab="审批流程">
      <div class="workflow-stats workflow-quick-filters" role="group" aria-label="按流程状态快速筛选">
        <button
          v-for="item in quickFilters"
          :key="item.value || 'total'"
          type="button"
          :aria-pressed="(query.state || '') === item.value"
          :title="item.hint"
          @click="filterByState(item.value)"
        >
          {{ item.label }} <strong :class="{ 'workflow-stats__active': item.value === 'active' }">{{ item.count }}</strong>
        </button>
      </div>
      <div class="workflow-filters">
        <a-input v-model="query.keyword" allow-clear placeholder="搜索流程用途、名称、分类或原按钮" class="workflow-search" @pressEnter="search" />
        <a-select v-model="query.department" show-search allow-clear option-filter-prop="children" placeholder="可见部门" class="workflow-select" @change="search">
          <a-select-option v-for="item in departments" :key="item.deptId" :value="item.deptId">{{ item.deptName }}</a-select-option>
        </a-select>
        <a-select v-model="query.startEnabled" allow-clear placeholder="开启状态" class="workflow-select" @change="search">
          <a-select-option value="true">开启</a-select-option><a-select-option value="false">关闭</a-select-option>
        </a-select>
        <a-select v-model="query.showCenter" allow-clear placeholder="发起申请" class="workflow-select" @change="search">
          <a-select-option value="true">设为展示</a-select-option><a-select-option value="false">隐藏</a-select-option>
        </a-select>
        <a-select v-model="query.mode" allow-clear placeholder="流转方式" class="workflow-select" @change="search">
          <a-select-option v-for="item in ['自动通过','需要审批','需要办理','审批及办理','提醒后通过']" :key="item" :value="item">{{ item }}</a-select-option>
        </a-select>
        <a-select v-model="query.module" allow-clear show-search option-filter-prop="children" placeholder="所属模块" class="workflow-module-filter" @change="search">
          <a-select-option v-for="item in modules" :key="item.value" :value="item.value">{{ item.label }}</a-select-option>
        </a-select>
        <a-select v-model="query.source" allow-clear placeholder="流程来源" class="workflow-select" @change="search">
          <a-select-option value="catalog">独立配置流程</a-select-option>
          <a-select-option value="button">模块按钮流程</a-select-option>
          <a-select-option value="form">低代码表单流程</a-select-option>
        </a-select>
        <a-select v-model="query.state" allow-clear placeholder="流程状态" class="workflow-select" @change="search">
          <a-select-option v-for="item in states" :key="item.value" :value="item.value">{{ item.label }}</a-select-option>
        </a-select>
        <a-button type="primary" icon="search" @click="search">查询</a-button>
        <a-button @click="reset">重置</a-button>
      </div>
      <a-alert v-if="loadError" type="error" show-icon :message="loadError" class="workflow-error" />
      <a-spin :spinning="loading">
      <nav v-if="groups.length" class="category-bar" aria-label="流程分类">
        <button type="button" :aria-pressed="!activeCategory" @click="selectCategory('')">全部 <span>{{ rows.length }}</span></button>
        <button v-for="group in groups" :key="group.name" type="button" :aria-pressed="activeCategory === group.name" @click="selectCategory(group.name)">
          {{ group.name }} <span>{{ group.rows.length }}</span>
        </button>
        <a-button v-if="!activeCategory && groups.length > 1" type="link" size="small" @click="toggleAll">{{ allCollapsed ? '全部展开' : '全部收起' }}</a-button>
      </nav>
      <a-empty v-if="!loading && !loadError && !groups.length" description="暂无符合条件的流程配置" class="workflow-empty">
        <a-button size="small" @click="reset">清除筛选</a-button>
      </a-empty>
      <section v-for="group in visibleGroups" :key="group.name" class="workflow-group">
        <button type="button" class="group-heading" :aria-expanded="!collapsed.includes(group.name)" @click="toggleGroup(group.name)">
          <a-icon :type="collapsed.includes(group.name) ? 'right' : 'down'" />
          <strong>{{ group.name }}</strong><span>{{ group.rows.length }} 项</span>
          <span v-if="group.pending" class="group-pending">{{ group.pending }} 项待配置</span>
        </button>
      <a-table
        v-if="!collapsed.includes(group.name)"
        row-key="key"
        size="small"
        :columns="columns"
        :data-source="group.rows"
        :scroll="{ x: 1210 }"
        :pagination="false"
      >
        <div slot="flow" slot-scope="text, row" class="flow-cell">
          <a-tooltip :title="row.description || text"><b>{{ text }}</b></a-tooltip>
          <small :title="row.entryLocation || row.modulePath">{{ row.entryOnly ? '待办 / 发起申请 · 复用签署生效流程' : row.modulePath }}</small>
        </div>
        <span slot="enabled" slot-scope="enabled"><a-badge :status="enabled ? 'success' : 'default'" :text="enabled ? '开启' : '关闭'" /></span>
        <span slot="center" slot-scope="show, row">{{ row.hasApplicationEntry ? '独立入口' : !show ? '隐藏' : row.state === 'active' ? '展示' : '暂不展示' }}</span>
        <span slot="mode" slot-scope="text, row">{{ row.state === 'unconfigured' ? '—' : text }}</span>
        <code slot="code" slot-scope="text">{{ text }}</code>
        <span slot="source" slot-scope="text">{{ sourceLabel(text) }}</span>
        <span slot="state" slot-scope="text, row">
          <a-tag :color="stateColors[row.state]">{{ row.stateLabel }}</a-tag><pending-workflow :record="row" />
          <a-tag v-if="row.hasDraft" color="orange">{{ row.published ? '有未发布修改' : '草稿' }}</a-tag>
        </span>
        <span slot="time" slot-scope="text">{{ dateTime(text) }}</span>
        <span slot="operation" slot-scope="text, row">
          <a @click="view(row)">查看</a>
          <template v-if="canDesign"><a-divider type="vertical" /><a @click="settingsRow = row">基础设置</a></template>
          <template v-if="canDesign && row.moduleEnabled && (row.workflowId || (row.flowDesignEnabled && row.actionStatus === '0'))">
            <a-divider type="vertical" /><a @click="design(row)">流程设计</a>
          </template>
          <template v-if="canDesign && !row.entryOnly && row.workflowId && row.published && row.moduleEnabled">
            <a-divider type="vertical" /><a @click="openAssociate(row)">{{ row.bound ? '查看关联' : '关联按钮' }}</a>
          </template>
        </span>
      </a-table>
      </section>
      </a-spin>
        </a-tab-pane>
        <a-tab-pane key="todo" tab="待办消息流程">
          <a-alert type="info" show-icon class="workflow-error" message="审批待办按已发布并启用的流程配置展示；业务提醒按实际触发条件自动生成，不代表每条记录当前都有待办。" />
          <a-table
            row-key="key"
            size="small"
            :loading="todoLoading"
            :columns="todoColumns"
            :data-source="todoRows"
            :scroll="{ x: 1650 }"
            :pagination="{ pageSize: 15, showTotal: total => '共 ' + total + ' 项' }"
          >
            <span slot="module" slot-scope="text"><a-tooltip :title="text">{{ text }}</a-tooltip></span>
            <code slot="code" slot-scope="text">{{ text }}</code>
            <span slot="type" slot-scope="text"><a-tag :color="text === '审批待办' ? 'blue' : text === '风险提醒' ? 'orange' : 'green'">{{ text }}</a-tag></span>
            <div slot="trigger" slot-scope="text" class="todo-trigger">{{ text }}</div>
            <span slot="reminderOperation" slot-scope="_, row"><a v-if="canDesign && row.configurationSource === 'workflow'" @click="designReminder(row)">配置提醒节点</a><a v-else-if="canDesign && row.eventKey" @click="configureReminder(row)">配置接收人</a><span v-else>—</span></span>
            <div slot="emptyText" class="workflow-empty">暂无会生成待办消息的流程或业务事件</div>
          </a-table>
        </a-tab-pane>
        <a-tab-pane v-if="canManageOrders" key="orders" tab="审批工单">
          <div class="workflow-stats">
            <span>全部 <strong>{{ orderStatistics.total || 0 }}</strong></span>
            <span>审批中 <strong class="workflow-stats__active">{{ orderStatistics.running || 0 }}</strong></span>
            <span>已通过 <strong>{{ orderStatistics.approved || 0 }}</strong></span>
            <span>已驳回 <strong>{{ orderStatistics.rejected || 0 }}</strong></span>
            <span>已撤销 <strong>{{ orderStatistics.cancelled || 0 }}</strong></span>
          </div>
          <div class="workflow-filters">
            <a-input v-model="orderQuery.keyword" allow-clear placeholder="搜索标题、模块、发起人或审批人" class="workflow-search" @pressEnter="searchOrders" />
            <a-select v-model="orderQuery.moduleId" allow-clear show-search option-filter-prop="children" placeholder="所属模块" class="workflow-module-filter" @change="searchOrders">
              <a-select-option v-for="item in orderModules" :key="item.moduleId" :value="item.moduleId">{{ item.moduleName }}</a-select-option>
            </a-select>
            <a-select v-model="orderQuery.state" class="workflow-select" @change="searchOrders">
              <a-select-option value="running">审批中</a-select-option>
              <a-select-option value="approved">已通过</a-select-option>
              <a-select-option value="rejected">已驳回</a-select-option>
              <a-select-option value="cancelled">已撤销</a-select-option>
              <a-select-option value="all">全部状态</a-select-option>
            </a-select>
            <a-date-picker v-model="orderQuery.startDate" value-format="YYYY-MM-DD" placeholder="发起开始日期" @change="searchOrders" />
            <a-date-picker v-model="orderQuery.endDate" value-format="YYYY-MM-DD" placeholder="发起结束日期" @change="searchOrders" />
            <a-button type="primary" icon="search" @click="searchOrders">查询</a-button>
            <a-button @click="resetOrders">重置</a-button>
          </div>
          <a-alert v-if="ordersError" type="error" show-icon :message="ordersError" class="workflow-error" />
          <a-table
            row-key="instanceId" size="small" :loading="ordersLoading" :columns="orderColumns" :data-source="orderRows"
            :scroll="{ x: 1500 }" :pagination="orderPagination" @change="ordersChanged">
            <span slot="orderTitle" slot-scope="text, row"><a @click="viewOrder(row)">{{ text }}</a><small class="order-subline">{{ row.moduleName }}<span v-if="row.actionName"> · {{ row.actionName }}</span></small></span>
            <span slot="starter" slot-scope="_, row">{{ row.starterName || '—' }}<small class="order-subline">{{ row.starterAccount }}<span v-if="row.starterDeptName"> · {{ row.starterDeptName }}</span></small></span>
            <span slot="assignee" slot-scope="_, row">{{ row.assigneeName || '—' }}<small class="order-subline">{{ row.approverAccount }}<span v-if="row.approverDeptName"> · {{ row.approverDeptName }}</span></small></span>
            <span slot="state" slot-scope="_, row"><a-tag :color="{ running: 'blue', approved: 'green', rejected: 'red', cancelled: undefined }[row.instanceStatus]">{{ row.stateLabel }}</a-tag></span>
            <span slot="time" slot-scope="text">{{ dateTime(text) }}</span>
            <span slot="orderOperation" slot-scope="_, row">
              <a @click="viewOrder(row)">详情</a>
              <a-divider v-if="row.canCancel" type="vertical" />
              <a-popconfirm v-if="row.canCancel" title="撤销此审批工单？撤销后待办会关闭，申请人可修正后重新提交。" ok-text="撤销" cancel-text="取消" @confirm="cancelOrder(row)">
                <a class="order-cancel">撤销</a>
              </a-popconfirm>
            </span>
            <div slot="emptyText" class="workflow-empty">暂无审批工单</div>
          </a-table>
        </a-tab-pane>
      </a-tabs>
    </a-card>
    <a-modal title="业务提醒接收人配置" :visible="reminderVisible" :confirm-loading="reminderSaving" :ok-button-props="{ props: { disabled: reminderLoading } }" :mask-closable="!reminderSaving" @ok="saveReminder" @cancel="closeReminder">
      <a-spin :spinning="reminderLoading"><template v-if="reminderConfig"><p>{{ reminderRow && reminderRow.flowName }}</p><reminder-recipients v-model="reminderConfig" :event-key="reminderRow.eventKey" /><a-alert type="info" show-icon message="旧配置已按原接收规则默认选中。保存后用于后续业务触发，历史消息保留；审批待办仍按流程节点配置流转。" /></template></a-spin>
    </a-modal>
    <workflow-settings v-if="settingsRow" :row="settingsRow" :departments="departments" :categories="categories" @close="settingsRow = null" @saved="settingsSaved" />
    <a-modal title="新增审批流程" :visible="createVisible" :confirm-loading="saving" @ok="create" @cancel="createVisible = false">
      <a-form layout="vertical">
        <a-form-item label="流程名称"><a-input v-model="newFlow.flowName" :max-length="120" placeholder="例如：新增商机审批" /></a-form-item>
        <a-form-item label="所属模块">
          <a-select v-model="newFlow.moduleId" show-search option-filter-prop="children" placeholder="请选择所属页面模块" :loading="optionsLoading">
            <a-select-option v-for="item in catalogModules" :key="item.moduleId" :value="item.moduleId">{{ item.moduleName }}（{{ item.moduleId }}）</a-select-option>
          </a-select>
        </a-form-item>
      </a-form>
      <a-alert type="info" show-icon message="创建后进入流程设计。发布并关联按钮后，按钮才使用此审批配置。原模块管理配置方式继续保留。" />
    </a-modal>
    <a-modal title="关联模块按钮" :visible="associateVisible" :confirm-loading="saving" @ok="associate" @cancel="associateVisible = false">
      <p>{{ associateRow && associateRow.flowName }}</p>
      <a-select v-model="selectedButton" style="width:100%" placeholder="请选择按钮" :loading="optionsLoading" :disabled="!!(associateRow && associateRow.bound)">
        <a-select-option v-for="item in buttons" :key="item.actionCode" :value="item.actionCode" :disabled="!item.ready">
          {{ item.actionName }}（{{ item.actionCode }}） · {{ item.integrationLabel }}
        </a-select-option>
      </a-select>
      <a-alert v-if="associateRow && associateRow.bound" class="workflow-detail-hint" type="info" show-icon :message="'已关联：' + associateRow.actionName + '；从模块按钮或此页面设计均会修改同一份流程。'" />
      <a-alert v-else-if="replacement" class="workflow-detail-hint" type="warning" show-icon message="该按钮已有流程，确认关联将替换其当前配置；进行中的审批仍按发起时的版本处理。" />
      <p class="workflow-draft-setting">只有已接入统一提交、已配置业务执行且启用的按钮可以关联。关联时会开启该按钮的流程设计。</p>
    </a-modal>
    <a-drawer title="审批流程详情" width="min(880px, 100vw)" :visible="detailVisible" :destroy-on-close="true" @close="closeDetail">
      <a-spin :spinning="detailLoading">
        <a-alert v-if="detailError" type="error" show-icon :message="detailError" />
        <template v-if="detail">
          <a-descriptions bordered size="small" :column="2" class="workflow-detail-info">
            <a-descriptions-item label="流程名称" :span="2">{{ detail.flowName }}</a-descriptions-item>
            <a-descriptions-item label="流程分类">{{ detail.category }}</a-descriptions-item>
            <a-descriptions-item label="发起状态">{{ detail.startEnabled ? '开启' : '关闭' }}</a-descriptions-item>
            <a-descriptions-item label="可见范围" :span="2">{{ detail.scopeLabel }}</a-descriptions-item>
            <a-descriptions-item label="说明" :span="2">{{ detail.description || '—' }}</a-descriptions-item>
            <a-descriptions-item label="所属模块" :span="2">{{ detail.modulePath }}</a-descriptions-item>
            <a-descriptions-item label="流程来源">{{ sourceLabel(detail.source) }}</a-descriptions-item>
            <a-descriptions-item label="关联按钮 / 表单">{{ detail.actionName || '—' }}</a-descriptions-item>
            <a-descriptions-item label="动作编码"><code>{{ detail.actionCode }}</code></a-descriptions-item>
            <a-descriptions-item label="实际业务位置">{{ detail.entryLocation || detail.modulePath + ' → ' + detail.actionName }}</a-descriptions-item>
            <a-descriptions-item label="流程状态"><a-tag :color="stateColors[detail.state]">{{ detail.stateLabel }}</a-tag></a-descriptions-item>
            <a-descriptions-item label="流程设计">{{ detail.flowDesignEnabled ? '已开启' : '已关闭' }}</a-descriptions-item>
            <a-descriptions-item label="发布状态">{{ detail.published ? '已发布' : '未发布' }}</a-descriptions-item>
            <a-descriptions-item label="已发布版本审批">{{ detail.published ? detail.approvalEnabled ? '已启用' : '未启用' : '—' }}</a-descriptions-item>
            <a-descriptions-item label="最近修改" :span="2">{{ dateTime(detail.updateTime) }}</a-descriptions-item>
          </a-descriptions>
          <a-alert v-if="detail.hasDraft" type="info" show-icon message="存在未发布草稿" description="草稿不改变当前已发布流程；发布后的新申请使用新配置，进行中的审批继续按发起时的配置处理。" class="workflow-detail-hint" />
          <a-tabs v-model="previewVersion">
            <a-tab-pane key="published" tab="当前发布版本" :disabled="!detail.published">
              <workflow-preview :nodes="detail.publishedNodes || []" />
            </a-tab-pane>
            <a-tab-pane v-if="detail.hasDraft" key="draft" tab="未发布草稿">
              <p class="workflow-draft-setting">草稿审批开关：{{ detail.draftApprovalEnabled ? '启用审批' : '未启用审批' }}</p>
              <workflow-preview :nodes="detail.draftNodes || []" />
            </a-tab-pane>
          </a-tabs>
          <a-empty v-if="!detail.published && !detail.hasDraft" description="尚未保存或发布流程，可从流程设计开始配置" />
        </template>
      </a-spin>
    </a-drawer>
    <a-drawer title="审批工单详情" width="min(820px, 100vw)" :visible="orderDetailVisible" :destroy-on-close="true" @close="closeOrderDetail">
      <a-spin :spinning="orderDetailLoading">
        <a-alert v-if="orderDetailError" type="error" show-icon :message="orderDetailError" />
        <template v-if="orderDetail">
          <a-descriptions bordered size="small" :column="2" class="workflow-detail-info">
            <a-descriptions-item label="标题" :span="2">{{ orderDetail.title }}</a-descriptions-item>
            <a-descriptions-item label="所属模块">{{ orderDetail.moduleName }}</a-descriptions-item>
            <a-descriptions-item label="业务动作">{{ orderDetail.actionName || orderDetail.actionCode || '—' }}</a-descriptions-item>
            <a-descriptions-item label="发起人">{{ orderDetail.starterName }}（{{ orderDetail.starterAccount || '—' }}）</a-descriptions-item>
            <a-descriptions-item label="发起时间">{{ dateTime(orderDetail.startTime) }}</a-descriptions-item>
            <a-descriptions-item label="当前节点">{{ orderDetail.currentNode || '流程已结束' }}</a-descriptions-item>
            <a-descriptions-item label="当前审批人">{{ orderDetail.assigneeName || '—' }}（{{ orderDetail.approverAccount || '—' }}）</a-descriptions-item>
            <a-descriptions-item label="节点到达时间">{{ dateTime(orderDetail.nodeReceivedAt) }}</a-descriptions-item>
            <a-descriptions-item label="流程状态">{{ orderDetail.stateLabel }}</a-descriptions-item>
            <a-descriptions-item v-if="orderDetail.cancellationOperatorName" label="撤销人">{{ orderDetail.cancellationOperatorName }} · {{ orderDetail.cancellationOperatorType === 'admin' ? '超级管理员' : '提交人' }}</a-descriptions-item>
            <a-descriptions-item v-if="orderDetail.cancelledAt" label="撤销时间">{{ dateTime(orderDetail.cancelledAt) }}</a-descriptions-item>
            <a-descriptions-item v-if="orderDetail.cancellationReason" label="撤销原因" :span="2">{{ orderDetail.cancellationReason }}</a-descriptions-item>
          </a-descriptions>
          <h3 class="order-history-title">审批节点记录</h3>
          <a-timeline>
            <a-timeline-item v-for="item in orderDetail.approvalHistory || []" :key="item.taskId" :color="item.taskStatus === 'done' ? 'green' : item.taskStatus === 'todo' ? 'blue' : 'gray'">
              <strong>{{ item.taskName || '审批节点' }}</strong> · {{ item.assigneeName || '未分配审批人' }} · {{ item.taskStatus === 'done' ? '已处理' : item.taskStatus === 'todo' ? '待处理' : '已取消' }}
              <div class="order-subline">到达 {{ dateTime(item.createTime) }}<span v-if="item.decisionTime"> · 处理 {{ dateTime(item.decisionTime) }}</span></div>
              <div v-if="item.operatorName">处理人：{{ item.operatorName }} · {{ item.decision === 'approved' ? '同意' : '驳回' }}</div>
              <div v-if="item.comment">意见：{{ item.comment }}</div>
            </a-timeline-item>
          </a-timeline>
        </template>
      </a-spin>
    </a-drawer>
  </page-header-wrapper>
</template>

<script>
import moment from 'moment'
import { listWorkflowConfigurations, listTodoMessageFlows, getWorkflowConfiguration, getWorkflowCatalogOptions, createWorkflowCatalog, associateWorkflowCatalog, listWorkflowOrders, getWorkflowOrder, cancelWorkflowOrder } from '/src/api/system/workflow.js'
import WorkflowPreview from './WorkflowPreview.vue'
import ReminderRecipients from './ReminderRecipients.vue'
import { getBusinessReminder, saveBusinessReminder } from '/src/api/workflow/reminders.js'

export default {
  name: 'WorkflowManage',
  components: { WorkflowPreview, ReminderRecipients, WorkflowSettings: () => import('./WorkflowSettings.vue') },
  data: () => ({
    settingsRow: null, departments: [], categories: [],
    activeCategory: '', collapsed: [],
    reminderVisible: false, reminderLoading: false, reminderSaving: false, reminderConfig: null, reminderRow: null, reminderSequence: 0,
    activeTab: 'approval', todoRows: [], todoLoading: false, todoLoaded: false,
    canManageOrders: false, ordersLoading: false, ordersError: '', orderRows: [], orderModules: [], orderStatistics: {},
    orderPage: 1, orderTotal: 0, orderSequence: 0, orderQuery: { keyword: '', state: 'running', moduleId: undefined, startDate: undefined, endDate: undefined },
    orderDetail: null, orderDetailVisible: false, orderDetailLoading: false, orderDetailError: '', orderDetailSequence: 0,
    query: { keyword: '', module: undefined, source: undefined, state: undefined },
    rows: [], modules: [], statistics: { total: 0, active: 0, draft: 0, closed: 0 },
    createVisible: false, associateVisible: false, saving: false, optionsLoading: false, optionSequence: 0,
    newFlow: { flowName: '', moduleId: undefined }, catalogModules: [], buttons: [], selectedButton: undefined, associateRow: null,
    canDesign: false, loading: false, loadError: '', sequence: 0, page: 1,
    detail: null, detailVisible: false, detailLoading: false, detailError: '', detailSequence: 0, previewVersion: 'published',
    states: [
      { value: 'unconfigured', label: '待配置', stat: 'pending' },
      { value: 'active', label: '已生效' },
      { value: 'draft', label: '含未发布草稿', hint: '包含已生效但还有修改未发布的流程' },
      { value: 'closed', label: '已关闭' },
      { value: 'disabled', label: '未启用', hideWhenEmpty: true },
      { value: 'unbound', label: '待关联', hideWhenEmpty: true },
      { value: 'integration', label: '待接入', hideWhenEmpty: true },
      { value: 'unpublished', label: '未发布', hideWhenEmpty: true }
    ],
    stateColors: { unbound: 'blue', active: 'green', unconfigured: undefined, integration: 'orange', unpublished: 'blue', disabled: 'orange', closed: undefined },
    columns: [
      { title: '流程名称 / 所属模块', dataIndex: 'flowName', width: 235, scopedSlots: { customRender: 'flow' } },
      { title: '可见范围', dataIndex: 'scopeLabel', width: 158, ellipsis: true },
      { title: '发起申请', dataIndex: 'showCenter', width: 94, scopedSlots: { customRender: 'center' } },
      { title: '开启状态', dataIndex: 'startEnabled', width: 88, scopedSlots: { customRender: 'enabled' } },
      { title: '流程状态', dataIndex: 'state', width: 120, scopedSlots: { customRender: 'state' } },
      { title: '流转方式', dataIndex: 'mode', width: 100, scopedSlots: { customRender: 'mode' } },
      { title: '最近修改时间', dataIndex: 'updateTime', width: 155, scopedSlots: { customRender: 'time' } },
      { title: '操作', key: 'operation', width: 260, align: 'center', fixed: 'right', scopedSlots: { customRender: 'operation' } }
    ],
    todoColumns: [
      { title: '所属模块', dataIndex: 'modulePath', width: 220, ellipsis: true, scopedSlots: { customRender: 'module' } },
      { title: '流程 / 事件', dataIndex: 'flowName', width: 190, ellipsis: true },
      { title: '触发入口', dataIndex: 'entryName', width: 160, ellipsis: true },
      { title: '动作编码', dataIndex: 'actionCode', width: 110, scopedSlots: { customRender: 'code' } },
      { title: '消息类型', dataIndex: 'messageType', width: 110, scopedSlots: { customRender: 'type' } },
      { title: '触发方式', dataIndex: 'triggerMethod', width: 130 },
      { title: '接收人', dataIndex: 'recipient', width: 150, ellipsis: true },
      { title: '处理方式', dataIndex: 'handlingMode', width: 145 },
      { title: '触发条件与处理', dataIndex: 'trigger', scopedSlots: { customRender: 'trigger' } },
      { title: '操作', key: 'reminderOperation', width: 120, scopedSlots: { customRender: 'reminderOperation' } }
    ],
    orderColumns: [
      { title: '工单标题 / 模块', dataIndex: 'title', width: 250, ellipsis: true, scopedSlots: { customRender: 'orderTitle' } },
      { title: '发起人', dataIndex: 'starterName', width: 175, scopedSlots: { customRender: 'starter' } },
      { title: '当前节点', dataIndex: 'currentNode', width: 145, ellipsis: true },
      { title: '实际审批人', dataIndex: 'assigneeName', width: 175, scopedSlots: { customRender: 'assignee' } },
      { title: '状态', dataIndex: 'instanceStatus', width: 105, scopedSlots: { customRender: 'state' } },
      { title: '发起时间', dataIndex: 'startTime', width: 165, scopedSlots: { customRender: 'time' } },
      { title: '节点到达', dataIndex: 'nodeReceivedAt', width: 165, scopedSlots: { customRender: 'time' } },
      { title: '操作', key: 'orderOperation', fixed: 'right', width: 120, align: 'center', scopedSlots: { customRender: 'orderOperation' } }
    ]
  }),
  computed: {
    quickFilters() {
      return [{ value: '', label: '全部配置', stat: 'total' }, ...this.states]
        .map(item => ({ ...item, count: this.statistics[item.stat || item.value] || 0 }))
        .filter(item => !item.hideWhenEmpty || item.count || this.query.state === item.value)
    },
    groups() {
      const grouped = new Map(this.categories.map(name => [name, []]))
      for (const row of this.rows) {
        const name = row.category || '其他业务'
        if (!grouped.has(name)) grouped.set(name, [])
        grouped.get(name).push(row)
      }
      return [...grouped].filter(([, rows]) => rows.length).map(([name, rows]) => ({
        name, pending: rows.filter(row => row.state === 'unconfigured').length,
        rows: rows.sort((a, b) => (a.sortOrder ?? 100) - (b.sortOrder ?? 100) || (a.flowName || '').localeCompare(b.flowName || '', 'zh-CN'))
      }))
    },
    visibleGroups() { return this.groups.filter(group => !this.activeCategory || group.name === this.activeCategory) },
    allCollapsed() { return this.groups.every(group => this.collapsed.includes(group.name)) },
    replacement() { return !!this.buttons.find(item => item.actionCode === this.selectedButton)?.currentProcessId },
    orderPagination() {
      return { current: this.orderPage, pageSize: 15, total: this.orderTotal, showSizeChanger: false, showTotal: total => '共 ' + total + ' 条', onChange: page => { this.orderPage = page; this.loadOrders() } }
    }
  },
  created() { this.load() },
  activated() { if (this.rows.length) this.load(); if (this.todoLoaded) this.loadTodoMessages() },
  beforeDestroy() { this.sequence++; this.detailSequence++; this.optionSequence++ },
  methods: {
    selectCategory(name) {
      this.activeCategory = name
      this.collapsed = []
    },
    toggleGroup(name) {
      this.collapsed = this.collapsed.includes(name) ? this.collapsed.filter(item => item !== name) : [...this.collapsed, name]
    },
    toggleAll() { this.collapsed = this.allCollapsed ? [] : this.groups.map(group => group.name) },
    filterByState(state) {
      // Top-level counts are company totals, independent of the search and category.
      this.query = { keyword: '', module: undefined, source: undefined, state: state || undefined }
      return this.search()
    },
    settingsSaved() {
      this.settingsRow = null
      this.todoLoaded = false
      this.load()
    },
    designReminder(row) {
      if (!this.canDesign || !row.moduleEnabled) return
      if (row.source === 'form') return this.$router.push({ name: 'processFormDesign', params: { id: row.tenantAppId || 1, formid: row.formId }, query: { nodeId: row.nodeId } })
      return this.$router.push({ path: '/processDesign', query: { ...(row.workflowId ? { workflowId: row.workflowId } : { tenantAppId: row.tenantAppId }), menuId: row.moduleId, menuName: row.moduleName, actionCode: row.actionCode, nodeId: row.nodeId } })
    },
    async configureReminder(row) { const sequence=++this.reminderSequence;this.reminderRow=row;this.reminderConfig=null;this.reminderVisible=true;this.reminderLoading=true;try{const response=await getBusinessReminder(row.eventKey);if(sequence===this.reminderSequence)this.reminderConfig=response.data}catch(error){if(sequence===this.reminderSequence){this.$message.error(error.message||'配置加载失败');this.reminderVisible=false}}finally{if(sequence===this.reminderSequence)this.reminderLoading=false} },
    closeReminder() { if(this.reminderSaving)return;this.reminderSequence++;this.reminderVisible=false;this.reminderConfig=null },
    async saveReminder() { if(this.reminderSaving||this.reminderLoading||!this.reminderConfig)return;this.reminderSaving=true;try{await saveBusinessReminder(this.reminderRow.eventKey,this.reminderConfig);this.reminderVisible=false;this.$message.success('业务提醒配置已保存');await this.loadTodoMessages()}catch(error){this.$message.error(error.message||'保存失败')}finally{this.reminderSaving=false} },
    sourceLabel(source) { return { catalog: '独立配置流程', form: '低代码表单流程', button: '模块按钮流程' }[source] || source },
    tabChanged(key) {
      if (key === 'todo' && !this.todoLoaded) this.loadTodoMessages()
      if (key === 'orders' && this.canManageOrders && !this.orderRows.length) this.loadOrders()
    },
    refreshCurrent() { return this.activeTab === 'approval' ? this.load() : this.activeTab === 'todo' ? this.loadTodoMessages() : this.loadOrders() },
    async loadTodoMessages() {
      this.todoLoading = true
      try {
        const response = await listTodoMessageFlows()
        this.todoRows = response.data.rows || []
        this.todoLoaded = true
      } catch (error) { this.$message.error(error.message || '待办消息流程加载失败') }
      finally { this.todoLoading = false }
    },
    async openCreate() {
      this.newFlow = { flowName: '', moduleId: undefined }
      this.createVisible = true
      const sequence = ++this.optionSequence
      this.optionsLoading = true
      try {
        const response = await getWorkflowCatalogOptions()
        if (sequence === this.optionSequence) this.catalogModules = response.data.modules
      } catch (error) { this.$message.error(error.message || '模块加载失败') }
      finally { if (sequence === this.optionSequence) this.optionsLoading = false }
    },
    async create() {
      if (this.saving) return
      if (!this.newFlow.flowName.trim() || !this.newFlow.moduleId) return this.$message.warning('请填写流程名称并选择所属模块')
      this.saving = true
      try {
        const response = await createWorkflowCatalog({ ...this.newFlow })
        this.createVisible = false
        this.$router.push({ path: '/processDesign', query: { workflowId: response.data.id, menuId: response.data.moduleId } })
      } catch (error) { this.$message.error(error.message || '创建失败') }
      finally { this.saving = false }
    },
    async openAssociate(row) {
      this.associateRow = { ...row }
      this.buttons = []; this.selectedButton = row.bound ? row.actionCode : undefined
      this.associateVisible = true
      const sequence = ++this.optionSequence
      this.optionsLoading = true
      try {
        const response = await getWorkflowCatalogOptions({ moduleId: row.moduleId })
        if (sequence !== this.optionSequence) return
        this.buttons = response.data.buttons
        const current = response.data.workflows.find(item => item.id === row.workflowId)
        if (!current) throw new Error('流程已变化，请刷新列表')
        this.associateRow.workflowRevision = current.revision
      } catch (error) { this.$message.error(error.message || '按钮加载失败'); this.associateVisible = false }
      finally { if (sequence === this.optionSequence) this.optionsLoading = false }
    },
    async associate() {
      if (this.saving || this.optionsLoading) return
      if (this.associateRow?.bound) { this.associateVisible = false; return }
      const button = this.buttons.find(item => item.actionCode === this.selectedButton)
      if (!button?.ready) return this.$message.warning('请选择已接入的按钮')
      this.saving = true
      try {
        await associateWorkflowCatalog(this.associateRow.workflowId, {
          moduleId: this.associateRow.moduleId, actionCode: button.actionCode,
          workflowRevision: this.associateRow.workflowRevision, expectedProcessId: button.currentProcessId
        })
        this.$message.success('按钮已关联，两种入口共用此流程配置')
        this.associateVisible = false
        await this.load()
      } catch (error) { this.$message.error(error.message || '关联失败，请刷新后重试') }
      finally { this.saving = false }
    },
    async load() {
      const sequence = ++this.sequence
      this.loading = true
      this.loadError = ''
      try {
        const params = { ...this.query }
        if (params.state === 'draft') {
          delete params.state
          params.hasDraft = 'true'
        }
        const response = await listWorkflowConfigurations(params)
        if (sequence !== this.sequence) return
        this.rows = response.data.rows
        this.departments = response.data.departments || []
        this.categories = response.data.categories || []
        if (!this.groups.some(group => group.name === this.activeCategory)) this.activeCategory = ''
        this.modules = response.data.modules
        this.statistics = response.data.statistics
        this.canDesign = response.data.canDesign === true
        this.canManageOrders = response.data.canManageOrders === true
        if (!this.canManageOrders && this.activeTab === 'orders') this.activeTab = 'approval'
      } catch (error) {
        if (sequence !== this.sequence) return
        this.rows = []
        this.loadError = error.message || '流程配置加载失败，请点击刷新重试'
      } finally {
        if (sequence === this.sequence) this.loading = false
      }
    },
    async loadOrders() {
      if (!this.canManageOrders) return
      const sequence = ++this.orderSequence
      this.ordersLoading = true
      this.ordersError = ''
      try {
        const response = await listWorkflowOrders({ ...this.orderQuery, pageNum: this.orderPage, pageSize: 15 })
        if (sequence !== this.orderSequence) return
        this.orderRows = response.data.rows || []
        this.orderTotal = Number(response.data.total || 0)
        this.orderModules = response.data.modules || []
        this.orderStatistics = response.data.statistics || {}
      } catch (error) {
        if (sequence !== this.orderSequence) return
        this.orderRows = []
        this.orderTotal = 0
        this.ordersError = error.message || '审批工单加载失败，请刷新重试'
      } finally {
        if (sequence === this.orderSequence) this.ordersLoading = false
      }
    },
    searchOrders() { this.orderPage = 1; return this.loadOrders() },
    resetOrders() {
      this.orderQuery = { keyword: '', state: 'running', moduleId: undefined, startDate: undefined, endDate: undefined }
      return this.searchOrders()
    },
    ordersChanged(pagination) {
      if (pagination.current !== this.orderPage) { this.orderPage = pagination.current; this.loadOrders() }
    },
    async viewOrder(row) {
      const sequence = ++this.orderDetailSequence
      this.orderDetail = null
      this.orderDetailVisible = true
      this.orderDetailLoading = true
      this.orderDetailError = ''
      try {
        const response = await getWorkflowOrder({ instanceId: row.instanceId })
        if (sequence === this.orderDetailSequence) this.orderDetail = response.data
      } catch (error) {
        if (sequence === this.orderDetailSequence) this.orderDetailError = error.message || '审批详情加载失败'
      } finally {
        if (sequence === this.orderDetailSequence) this.orderDetailLoading = false
      }
    },
    closeOrderDetail() { this.orderDetailVisible = false; this.orderDetailSequence++ },
    async cancelOrder(row) {
      if (this.saving || !row.canCancel) return
      this.saving = true
      try {
        await cancelWorkflowOrder(row.instanceId, { reason: '' })
        this.$message.success('审批工单已撤销，待办已关闭')
        await this.loadOrders()
      } catch (error) { this.$message.error(error.message || '撤销失败，请刷新后重试') }
      finally { this.saving = false }
    },
    search() { this.page = 1; this.selectCategory(''); return this.load() },
    reset() { return this.filterByState('') },
    dateTime(value) { return value && moment(value).isValid() ? moment(value).format('YYYY-MM-DD HH:mm:ss') : '—' },
    async view(row) {
      const sequence = ++this.detailSequence
      this.detail = null
      this.detailVisible = true
      this.detailLoading = true
      this.detailError = ''
      try {
        const response = await getWorkflowConfiguration({ key: row.key })
        if (sequence !== this.detailSequence) return
        this.detail = response.data
        this.previewVersion = this.detail.published ? 'published' : this.detail.hasDraft ? 'draft' : 'none'
      } catch (error) {
        if (sequence === this.detailSequence) this.detailError = error.message || '流程详情加载失败，请重试'
      } finally {
        if (sequence === this.detailSequence) this.detailLoading = false
      }
    },
    closeDetail() { this.detailVisible = false; this.detailSequence++ },
    design(row) {
      if (!this.canDesign || !row.moduleEnabled) return
      if (row.workflowId) return this.$router.push({ path: '/processDesign', query: { workflowId: row.workflowId, menuId: row.moduleId, actionCode: row.actionCode } })
      if (!row.flowDesignEnabled || row.actionStatus !== '0') return
      if (row.source === 'form') {
        return this.$router.push({ name: 'processFormDesign', params: { id: row.tenantAppId || 1, formid: row.formId } })
      }
      return this.$router.push({ path: '/processDesign', query: { tenantAppId: row.tenantAppId, menuId: row.moduleId, menuName: row.moduleName, actionCode: row.actionCode } })
    }
  }
}
</script>

<style lang="less" scoped>
.category-bar { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin-bottom: 18px; }
.category-bar button:not(.ant-btn) { border: 1px solid #e1e7ef; border-radius: 6px; background: #fff; padding: 6px 12px; color: #48596d; cursor: pointer; }
.category-bar button:not(.ant-btn):hover, .category-bar button[aria-pressed="true"]:not(.ant-btn) { border-color: #5acbc0; background: #e9faf7; color: #007c72; }
.category-bar button span { margin-left: 4px; font-size: 12px; }
.category-bar .ant-btn { margin-left: auto; }
.workflow-group { margin: 0 0 18px; border: 1px solid #e4eaf0; border-radius: 8px; overflow: hidden; }
.group-heading { display: flex; align-items: center; gap: 10px; width: 100%; border: 0; background: #f6f9fb; color: #687d90; padding: 12px 16px; cursor: pointer; font-size: 13px; }
.group-heading:hover { background: #edf7f7; }
.group-heading strong { font-size: 15px; color: #23384c; }
.group-pending { color: #a26008; margin-left: auto; }
.flow-cell b, .flow-cell small { display: block; overflow: hidden; white-space: nowrap; text-overflow: ellipsis; }
.flow-cell b { font-weight: 500; color: #243649; }
.flow-cell small { margin-top: 4px; font-size: 12px; color: #748397; }
.workflow-heading { display: flex; align-items: center; justify-content: space-between; gap: 16px; }
.workflow-heading h2 { margin: 0 0 8px; font-size: 20px; color: #263445; }
.workflow-heading p { margin: 0; color: #8a94a2; font-size: 13px; }
.workflow-stats { display: flex; flex-wrap: wrap; gap: 16px 32px; padding: 18px 0; margin-bottom: 18px; border-bottom: 1px solid #edf0f5; color: #758195; font-size: 13px; }
.workflow-stats strong { margin-left: 8px; color: #263445; font-size: 19px; font-weight: 600; }
.workflow-stats .workflow-stats__active { color: #389e68; }
.workflow-quick-filters { gap: 8px 12px; padding: 10px 0; }
.workflow-quick-filters button { display: inline-flex; align-items: center; padding: 6px 12px; border: 1px solid transparent; border-radius: 6px; background: transparent; color: #53647c; cursor: pointer; }
.workflow-quick-filters button:hover { background: #f1f9f9; color: #007c72; }
.workflow-quick-filters button[aria-pressed="true"] { background: #e9faf7; border-color: #5acbc0; color: #007c72; }
.workflow-quick-filters button[aria-pressed="true"] strong { color: inherit; }
.workflow-quick-filters button:focus-visible { outline: 2px solid #008c81; outline-offset: 2px; }
.workflow-filters { display: flex; flex-wrap: wrap; align-items: center; gap: 10px; margin-bottom: 20px; }
.workflow-search { width: 280px; }
.workflow-module-filter { width: 240px; }
.workflow-select { width: 145px; }
.workflow-management code { font-size: 12px; overflow-wrap: anywhere; }
.workflow-error, .workflow-detail-hint { margin-bottom: 18px; }
.workflow-empty { padding: 32px 0; color: #8a94a2; }
.todo-trigger { white-space: normal; line-height: 1.6; color: #667085; }
.workflow-detail-info { margin-bottom: 20px; }
.workflow-draft-setting { color: #758195; font-size: 13px; }
.order-subline { display: block; color: #8994a3; font-size: 12px; line-height: 1.5; }
.order-cancel { color: #d4380d; }
.order-history-title { margin: 22px 0 16px; font-size: 15px; color: #263445; }
@media (max-width: 768px) {
  .workflow-search, .workflow-module-filter { width: 100%; }
  .workflow-select { flex: 1; min-width: 130px; }
  .workflow-heading { align-items: flex-start; }
}
</style>
