<template>
  <div class="handover-management">
    <handover-handling v-if="handlingTask" :key="handlingTask.taskId" :task="handlingTask" @back="leaveHandling" @done="leaveHandling" />
    <a-card v-else :bordered="false">
      <div class="heading"><div><h2>项目交接单管理</h2><p>维护交接资料并提交审批，项目负责人在创建项目时指定。</p></div><a-space><a-button icon="reload" :loading="loading" @click="load">刷新</a-button><a-button v-if="showModuleAction('handovers', 'add')" type="primary" icon="plus" @click="create">新建交接单</a-button></a-space></div>
      <a-alert class="hint" type="info" show-icon message="点击交接主题查看交接单。先提交交接审批，通过后再创建项目。其他操作可在「更多」中找到。" />
      <p v-if="filterContractId || focusHandoverId">{{ focusHandoverId ? '当前仅显示所选交接单。' : '当前仅显示本合同的交接单。' }}<a @click="clearContractFilter">查看全部交接单</a></p>
      <div class="filters"><a-input-search v-model="query.keyword" placeholder="交接主题 / 项目 / 客户 / 合同" allow-clear @search="load" /><a-select v-model="query.status" allow-clear placeholder="全部交接单状态" @change="load"><a-select-option v-for="item in handoverStatuses" :key="item.value" :value="item.value">{{ item.label }}</a-select-option></a-select><a-select v-model="query.projectStatus" placeholder="关联项目状态" @change="load"><a-select-option value="all">全部项目状态</a-select-option><a-select-option v-for="item in projectStatuses" :key="item.value" :value="item.value">{{ item.label }}</a-select-option></a-select><a-select v-model="query.executionStatus" allow-clear placeholder="全部执行进度" @change="load"><a-select-option value="pending">本次待执行</a-select-option><a-select-option value="done">本次办理完成</a-select-option><a-select-option value="flow_completed">流程已完成</a-select-option></a-select><a-button @click="resetFilters">重置</a-button></div>
      <p class="muted">项目行默认显示履约中；未关联项目的交接资料保留办理入口。交接资料生效、本次执行完成及项目结案分别记录。</p>
      <a-table :loading="loading" :data-source="tableRows" row-key="rowKey" :pagination="{ pageSize: 10 }" :scroll="{ x: 1050 }">
        <a-table-column title="交接主题" :width="210">
          <template slot-scope="_,r">
            <a href="#" title="查看交接单" @click.prevent="showHandover(r)">{{ r.title || '查看交接单' }}</a>
            <a-tag>V{{ r.sourceVersionNo || 1 }}</a-tag>
          </template>
        </a-table-column>
        <a-table-column title="项目" :width="210"><template slot-scope="_,r"><template v-if="r.projectId"><a @click="openProject({id:r.projectId})">{{ r.projectName }}</a><small>{{ r.projectCode }} · {{ statusInfo(r.projectStatus).label }}</small></template><span v-else>尚未关联项目</span></template></a-table-column>
        <a-table-column title="客户" data-index="customerName" :width="180" />
        <a-table-column title="合同" :width="240"><template slot-scope="_,r">{{ r.contractName }}<small>{{ r.contractCode }}</small></template></a-table-column>
        <a-table-column title="服务类型" :width="150"><template slot-scope="_,r">{{ r.projectId ? r.projectServiceTypeLabel || r.projectServiceType || '—' : r.data.serviceTypeLabel || r.data.serviceType || '—' }}</template></a-table-column>
        <a-table-column title="提交人" data-index="submitName" :width="100"><template slot-scope="v,r">{{ v || r.createByName || '—' }}</template></a-table-column>
        <a-table-column title="交接单状态 / 执行进度" :width="180"><template slot-scope="_,r"><a-tag :color="statusColor(r.displayStatus || r.status)">{{ statusLabel(r.displayStatus || r.status) }}</a-tag><pending-workflow :record="r" /><small v-if="r.flowProgress">当前节点：{{ r.flowProgress }}</small><div v-if="r.executionProgress?.label" class="responsibility"><a-tag :color="r.executionProgress.status === 'done' ? 'green' : 'orange'">{{ r.executionProgress.label }}</a-tag></div></template></a-table-column>
        <a-table-column title="项目负责人" :width="120"><template slot-scope="_,r">{{ r.operatorName || (r.projectId ? '未指定' : '待项目关联') }}</template></a-table-column>
        <a-table-column title="办事负责人" :width="120"><template slot-scope="_,r">{{ r.handlerName || (r.projectId ? '未指定' : '待项目关联') }}</template></a-table-column>
        <a-table-column title="操作" fixed="right" :width="196">
          <template slot-scope="_,r">
            <div class="handover-actions">
              <a-button v-if="r.actions.primary" size="small" :type="r.actions.primary.readOnly ? 'default' : 'primary'" @click="r.actions.primary.run()">
                {{ r.actions.primary.label }}
              </a-button>
              <span v-else-if="!r.actions.more.length" class="muted">—</span>
              <a-dropdown v-if="r.actions.more.length" :trigger="['click']" placement="bottomRight">
                <a-button size="small" type="link">更多<a-icon type="down" /></a-button>
                <a-menu slot="overlay">
                  <a-menu-item v-for="item in r.actions.more" :key="item.key" @click="item.run()">
                    <span :class="{ danger: item.danger }">{{ item.label }}</span>
                  </a-menu-item>
                </a-menu>
              </a-dropdown>
            </div>
          </template>
        </a-table-column>
      </a-table>
    </a-card>
    <a-modal :visible="visible" :title="changeSource ? '变更项目交接单' : editing?.id ? '修改项目交接单' : '新建项目交接单'" width="min(1100px,96vw)" :footer="null" :mask-closable="!saving" :closable="!saving" :keyboard="!saving" @cancel="cancelEditor">
      <a-form-model layout="vertical">
        <a-form-model-item label="已签署生效合同" required><a-select v-model="contractId" show-search option-filter-prop="children" :disabled="!!editing?.id || !!changeSource" placeholder="选择合同，客户和合同信息自动带入" @change="selectContract"><a-select-option v-for="c in contractChoices" :key="c.id" :value="c.id">{{ c.customerName }} · {{ c.name }} · {{ c.code }}{{ c.pendingHandover ? ' · 待创建交接单' : '' }}</a-select-option></a-select></a-form-model-item>
        <a-form-model-item label="交接主题" required><a-input v-model="title" :max-length="200" placeholder="例如：成都门店人员外包交接" /></a-form-model-item>
      </a-form-model>
      <handover-editor v-if="contract" :key="contract.id" v-model="form" :project="contract" :is-change="!!changeSource || Number(editing?.sourceVersionNo)>1" :service-types="options.serviceTypes || []" />
      <div class="footer"><a-button :disabled="saving" @click="cancelEditor">取消</a-button><a-button type="primary" :loading="saving" @click="save">保存草稿</a-button></div>
    </a-modal>
    <project-deletion-dialog v-if="deletingHandover" :handover-id="deletingHandover" @close="deletingHandover=null" @done="deletingHandover=null; load()" />
    <a-modal :visible="!!viewing" title="交接资料" width="min(1100px,96vw)" :footer="null" @cancel="viewing=null"><handover-view v-if="viewing" :data="viewing.data || {}" :project="viewing" /></a-modal>
  </div>
</template>
<script>
import { handoverStatusLabels, handoverStatuses, projectStatuses, statusInfo } from '../shared.js'
import { handoverProjectCreateLocation } from '/src/utils/projectPortfolio.js'
import { confirmProjectRecordDeletion } from '/src/utils/projectRecordDeletion.js'
import { deliveryRequest, handoverRequest } from '/src/api/eos/delivery/index.js'
import HandoverEditor from '../space/modules/HandoverEditor.vue'
import HandoverView from '../space/modules/HandoverView.vue'
import HandoverHandling from '../components/HandoverHandling.vue'
import BusDetail from '../../todoItem/todo/busDetail.vue'
import { handoverDraft } from '../space/handoverFields.js'
import { withModuleContexts } from '/src/utils/moduleContext.js'
export default {
  name: 'ProjectHandoverManagement', components: { HandoverEditor, HandoverView, HandoverHandling, ProjectDeletionDialog: () => import('../components/ProjectDeletionDialog.vue') },
  mixins: [withModuleContexts({ handovers: { component: 'eos/delivery/handovers/index', label: '项目交接' },projects:{component:'eos/delivery/projects/index',label:'项目总览'} })],
  data: () => ({ deletingHandover: null, query:{keyword:'',status:undefined,projectStatus:'active',executionStatus:undefined},handoverStatuses,projectStatuses, rows: [], options: { contracts: [], serviceTypes: [] }, loading: false, saving: false, visible: false, viewing: null, editing: null,changeSource:null, handlingTask: null, contractId: undefined, title: '', form: {} }),
  computed: {
    contractChoices() {
      const contracts = this.options.contracts || []
      return [...contracts.filter(c => c.pendingHandover), ...contracts.filter(c => !c.pendingHandover)]
    },
    contract() { return (this.options.contracts || []).find(c => Number(c.id) === Number(this.contractId)) },
    filterContractId() { const id = Number(this.$route.query.contractId); return Number.isSafeInteger(id) && id > 0 ? id : null },
    focusHandoverId() { const id = Number(this.$route.query.focusHandoverId); return Number.isSafeInteger(id) && id > 0 ? id : null },
    filteredRows() {
      return this.rows.filter(row => (!this.filterContractId || Number(row.contractId) === this.filterContractId)
        && (!this.focusHandoverId || Number(row.id) === this.focusHandoverId)
        && (!this.$route.query.projectId || String(row.projectId) === String(this.$route.query.projectId)))
    },
    tableRows() { return this.filteredRows.map(row => ({ ...row, actions: this.rowActions(row) })) }
  },
  created() { this.load() },
  watch: { '$route.query': { deep: true, handler(query, previous) {
    if (this.$route.meta?.component !== 'eos/delivery/handovers/index') return
    if (query.focusHandoverId && query.focusHandoverId !== previous?.focusHandoverId) this.query = { keyword: '', projectStatus: 'all' }
    if (!this.loading) this.load()
  } } },
  methods: {
    statusInfo,
    showHandover(row) { this.viewing = row },
    rowActions(row) {
      const editable = ['draft', 'rejected', 'withdrawn'].includes(row.status)
      const effective = ['approved', 'confirmed'].includes(row.status)
      const actions = []
      const inProgress = row.flowProgress || ['approving', 'handling', 'backoffice', 'processing', 'submitted'].includes(row.status)
      if (row.workflowRequestId && row.status !== 'draft') {
        const userId = this.$store.getters.userInfo?.userId
        const mine = inProgress && userId && row.pendingWorkflows?.find(flow =>
          !flow.issue && flow.people?.some(person => !person.unavailable && String(person.userId) === String(userId))
        )
        const record = row.assignmentRequestId ? '办理记录' : row.reviewRequestId ? '审批记录' : '流程详情'
        const progress = mine ? (mine.nodeType === 'handling' ? '去办理' : '去审批') : '查看进度'
        actions.push({ key: 'workflow', label: inProgress ? progress : record, readOnly: !mine, run: () => this.view(row) })
      }
      if (row.reviewRequestId && row.assignmentRequestId) {
        actions.push({ key: 'review', label: '审批记录', readOnly: true, run: () => this.view(row, 'review') })
      }
      if (editable && this.showModuleAction('handovers', 'edit')) {
        actions.push({ key: 'edit', label: row.status === 'rejected' ? '修改交接单' : '修改', run: () => this.edit(row) })
      }
      if ((editable || (row.status === 'submitted' && !row.workflowRequestId)) && this.showModuleAction('handovers', 'submit')) {
        actions.push({ key: 'submit', label: ['rejected', 'withdrawn'].includes(row.status) ? '重新提交' : '提交审批', run: () => this.submit(row) })
      }
      if (effective && this.showModuleAction('handovers', 'edit')) {
        actions.push({ key: 'change', label: '发起变更', run: () => this.change(row) })
      }
      if (effective && row.projectId) {
        actions.push({ key: 'project', label: '进入项目', run: () => this.openProject({ id: row.projectId }) })
      } else if (effective && this.showModuleAction('projects', 'add')) {
        actions.push({ key: 'project', label: '去创建项目', run: () => this.createProject(row) })
      }
      if (row.canCancel) actions.push({ key: 'cancel', label: '取消交接单', danger: true, run: () => this.cancelHandover(row) })
      if (row.canDeleteHandoverTree) {
        actions.push({ key: 'deleteHandoverTree', label: '删除交接单及关联业务', danger: true, run: () => { this.deletingHandover = row.id } })
      } else if (row.canDelete) actions.push({ key: 'delete', label: '删除', danger: true, run: () => this.removeHandover(row) })

      const priority = row.status === 'rejected' ? ['edit', 'submit'] : ['submit', 'edit']
      if (inProgress || row.status === 'assign_rejected' || row.status === 'assignment_withdrawn') priority.unshift('workflow')
      const primary = [...priority, 'project', 'workflow'].map(key => actions.find(item => item.key === key)).find(Boolean)
      return { primary, more: actions.filter(item => item !== primary) }
    },
    resetFilters(){this.query={keyword:'',status:undefined,projectStatus:'active',executionStatus:undefined};this.load()},
    async removeHandover(row){try{await confirmProjectRecordDeletion(this,'/handovers/'+row.id,()=>this.load())}catch(e){this.$message.error(e.message||'删除失败')}},
    cancelHandover(row){this.$antdconfirm({title:'确认取消这份交接单？',content:'仅取消尚未生效的交接资料，不会取消合同或其他项目。',onOk:async()=>{await handoverRequest('/handovers/'+row.id+'/cancel','post',{revision:row.revision});await this.load()}})},
    async load() {
      if(this.$route.query.create==='1'||this.$route.query.editDraft==='1')this.query={keyword:'',status:undefined,projectStatus:'all',executionStatus:undefined}
      this.loading = true
      try {
        const [rows, options] = await Promise.all([deliveryRequest('/handovers', {...this.query,contractId:this.filterContractId,projectId:this.$route.query.projectId}), deliveryRequest('/handovers/options')])
        this.rows = rows.data || []
        this.options = options.data || this.options
      } catch (e) {
        this.$message.error(e.message || '交接单加载失败')
        return
      } finally {
        this.loading = false
      }
      await this.readRoute()
    },
    async readRoute() {
      if (this.$route.meta?.component && this.$route.meta.component !== 'eos/delivery/handovers/index') return
      if (this.$route.query.handleId) {
        try { this.handlingTask = (await deliveryRequest(`/handovers/${Number(this.$route.query.handleId)}/task`)).data } catch (e) { this.$message.error(e.message || '办理任务加载失败'); this.handlingTask = null }
        return
      }
      this.handlingTask = null
      if(this.$route.query.editDraft==='1'){
        const row=this.filteredRows.find(row=>String(row.id)===String(this.$route.query.handoverId))
        if(!row||row.status!=='draft')this.$message.warning('交接草稿已提交、删除或不在权限范围内，请刷新列表核对')
        else if(!(this.options.contracts||[]).some(contract=>Number(contract.id)===Number(row.contractId)))this.$message.warning('合同暂不可交接，请核对合同状态和数据权限')
        else if(await this.checkModuleAction({module:'handovers',action:'edit',label:'继续填写交接草稿'})){this.edit(row);this.visible=true}
        const query={...this.$route.query};delete query.editDraft;delete query.handoverId
        await this.$router.replace({path:this.$route.path,query});return
      }
      if (this.$route.query.handoverId) {
        const row = this.filteredRows.find(row => String(row.id) === String(this.$route.query.handoverId))
        if (row) await this.view(row)
        const query = { ...this.$route.query }; delete query.handoverId
        await this.$router.replace({ path: this.$route.path, query })
      }
      if (this.$route.query.create !== '1') return
      const contractId = Number(this.$route.query.contractId)
      if (this.$route.query.contractId === undefined) {
        const pending = (this.options.contracts || []).filter(c => c.pendingHandover)
        if (await this.create() && pending.length === 1) this.selectContract(pending[0].id)
      } else if (!(this.options.contracts || []).some(contract => Number(contract.id) === contractId)) this.$message.warning('该合同暂不可交接，请核对合同状态和数据权限')
      else if (await this.create()) this.selectContract(contractId)
      const query = { ...this.$route.query }
      delete query.create
      await this.$router.replace({ path: this.$route.path, query })
    },
    clearContractFilter() { const query = { ...this.$route.query }; delete query.contractId; delete query.focusHandoverId; delete query.create; return this.$router.replace({ path: this.$route.path, query }) },
    cancelEditor() { if(this.saving)return;this.visible=false;this.changeSource=null;this.editing=null;this.form=handoverDraft({});this.title='' },
    async create() { if (!(await this.checkModuleAction({ module: 'handovers', action: 'add', label: '新建交接单' }))) return false; this.changeSource=null;this.editing = null; this.contractId = undefined; this.title = ''; this.form = handoverDraft({}); this.visible = true; return true },
    edit(row) { this.changeSource=null;this.editing = row; this.contractId = row.contractId; this.title = row.title; this.form = handoverDraft(row.data || {}, this.contract); this.visible = true },
    selectContract(id) {
      this.contractId = id
      const contract = this.contract
      this.form = handoverDraft(contract?.defaults || {}, contract)
      this.title = this.title || `${contract?.customerName || ''}项目交接`
    },
    async save() {
      if (this.saving) return
      if (!this.contractId || !this.title.trim()) return this.$message.warning('请选择合同并填写交接主题')
      if (!this.form.serviceType) return this.$message.warning('请选择合作类型')
      this.saving = true
      try {
        const source = this.changeSource
        await handoverRequest(source ? `/handovers/${source.id}/change` : `/handovers/contracts/${this.contractId}`, 'post', {
          ...(source ? {} : { id: this.editing?.id }),
          revision: source ? source.revision : this.editing?.revision,
          title: this.title.trim(),
          data: this.form
        })
        this.$message.success(source ? '变更草稿已保存' : '交接草稿已保存')
        this.visible = false
        this.changeSource = null
        this.editing = null
        await this.load()
      } catch (e) { this.$message.error(e.message || '保存失败') }
      finally { this.saving = false }
    },
    async submit(row) { this.$antdconfirm({ title: '提交项目交接审批？', content: '按当前已发布流程发起交接审批，审批人和办理人由流程配置确定。', onOk: async () => { try { await handoverRequest(`/handovers/${row.id}/submit`, 'post', { revision: row.revision }); this.$message.success('已发起审批，当前审批人可在待办中处理'); await this.load() } catch (e) { this.$message.error(e.message || '提交失败') } } }) },
    async view(row, phase = 'current') {
      if (phase === 'current' && (!row.workflowRequestId || row.status === 'draft')) return this.showHandover(row)
      const { data: task } = await deliveryRequest(`/handovers/${row.id}/task`, { phase })
      if (task.canHandle && task.businessPage !== 'business_form') { await this.$router.push({ path: '/delivery/handovers', query: { ...this.$route.query, handleId: String(row.id) } }); return }
      this.$createAntdDrawer({ drawerProps: { title: task.canHandle ? '项目交接办理' : task.canApprove ? '项目交接审批' : '交接流程详情', width: 'min(1200px,96vw)' }, content: { template: BusDetail, props: { todoItem: task, row: task.form || {}, detailCompName: 'WorkflowActionTodoDetail', isOnlyShowProcess: !task.canApprove && !task.canHandle }, on: { getList: () => this.load() } } })
    },
    async leaveHandling() { this.handlingTask = null; const query = { ...this.$route.query }; delete query.handleId; await this.$router.replace({ path: '/delivery/handovers', query }); await this.load() },
    async change(row) { if(!(await this.checkModuleAction({module:'handovers',action:'edit',label:'发起交接变更'})))return;if(!['approved','confirmed'].includes(row.status))return this.$message.warning('仅已审批通过的交接单可发起变更');if(!(this.options.contracts||[]).some(contract=>Number(contract.id)===Number(row.contractId)))return this.$message.warning('合同暂不可变更交接资料，请核对合同状态和数据权限');this.changeSource={id:row.id,revision:row.revision};this.editing=null;this.contractId=row.contractId;this.title=row.title;this.form=handoverDraft({...row.data,changeSummary:''},this.contract);this.visible=true },
    async createProject(row) { if(!(await this.checkModuleAction({module:'projects',action:'add',label:'创建交付项目'})))return;const target=handoverProjectCreateLocation(this.$store.getters.addRouters,row);if(!target||this.$router.resolve(target).route.path==='/404')return this.$message.warning('项目创建入口不可用，请核对交接审批状态和项目权限');try{await this.$router.push(target)}catch(error){if(error.name!=='NavigationDuplicated')this.$message.error(error.message||'项目创建页面打开失败')} },
    openProject(row) { if (row.id) this.$router.push(`/delivery/projects/${row.id}/space?tab=handover`) },
    statusLabel(s) { return handoverStatusLabels[s] || s },
    statusColor(s) { return ({ processing:'orange', effective:'green', approving:'orange', approved:'green', confirmed:'green', handling:'orange', backoffice:'orange', rejected:'red', assign_rejected:'red' })[s] }
  }
}
</script>
<style scoped>
.handover-actions{display:flex;align-items:center;gap:8px;white-space:nowrap}
.handover-actions > .ant-btn:first-child{min-width:88px}
.filters{display:flex;gap:12px;flex-wrap:wrap;margin:16px 0}.filters .ant-input-search{width:260px}.filters .ant-select{min-width:170px}.muted{color:#8590a2}.danger{color:#cf1322}.heading{display:flex;justify-content:space-between;align-items:flex-start;gap:16px;margin-bottom:16px}.heading h2{margin:0 0 6px}.heading p{margin:0;color:#7b8494}.hint{margin:12px 0 18px}.footer{display:flex;justify-content:flex-end;gap:8px;margin-top:18px}small{display:block;color:#87909e}.responsibility{margin-top:6px;overflow-wrap:anywhere}
</style>
