<template>
  <div class="handover-management">
    <handover-handling v-if="handlingTask" :key="handlingTask.taskId" :task="handlingTask" @back="leaveHandling" @done="leaveHandling" />
    <a-card v-else :bordered="false">
      <div class="heading"><div><h2>项目交接单管理</h2><p>交接审批与分配办理分成两条流程，共用同一张交接单。</p></div><a-space><a-button icon="reload" :loading="loading" @click="load">刷新</a-button><a-button v-if="showModuleAction('handovers', 'add')" type="primary" icon="plus" @click="create">新建交接单</a-button></a-space></div>
      <a-alert class="hint" type="info" show-icon message="流程一：销售提交 → 项目经理审批 → 待分配。流程二：项目经理确认分配后启动 → 项目负责人确认 → 中后台指定执行人 → 发送业务提醒。" />
      <p v-if="filterContractId">当前仅显示本合同的交接单。<a @click="clearContractFilter">查看全部交接单</a></p>
      <a-table :loading="loading" :data-source="filteredRows" row-key="id" :pagination="{ pageSize: 10 }" :scroll="{ x: 1050 }">
        <a-table-column title="交接主题" data-index="title" :width="190" />
        <a-table-column title="客户" data-index="customerName" :width="180" />
        <a-table-column title="合同" :width="240"><template slot-scope="_,r">{{ r.contractName }}<small>{{ r.contractCode }}</small></template></a-table-column>
        <a-table-column title="服务类型" :width="150"><template slot-scope="_,r">{{ r.data.serviceTypeLabel || r.data.serviceType || '—' }}</template></a-table-column>
        <a-table-column title="提交人" data-index="submitName" :width="100"><template slot-scope="v,r">{{ v || r.createByName || '—' }}</template></a-table-column>
        <a-table-column title="状态" :width="120"><template slot-scope="_,r"><a-tag :color="statusColor(r.status)">{{ statusLabel(r.status) }}</a-tag></template></a-table-column>
        <a-table-column title="项目负责人" data-index="operatorName" :width="120" />
        <a-table-column title="办事负责人" data-index="handlerName" :width="120" />
        <a-table-column title="关联项目" data-index="projectName" :width="180"><template slot-scope="v">{{ v || '待项目关联' }}</template></a-table-column>
        <a-table-column title="操作" fixed="right" :width="320"><template slot-scope="_,r"><a-space><a v-if="r.canAssign && showModuleAction('handovers','assign')" @click="assign(r)">分配项目负责人</a><a @click="view(r)">{{ r.assignmentRequestId ? (['handling','backoffice'].includes(r.status) ? '进入办理／查看' : '办理记录') : r.reviewRequestId ? '审批记录' : r.workflowRequestId ? '流程详情' : '查看交接单' }}</a><a v-if="['draft','rejected','withdrawn'].includes(r.status) && showModuleAction('handovers','edit')" @click="edit(r)">修改</a><a v-if="(['draft','rejected','withdrawn'].includes(r.status) || r.status === 'submitted' && !r.workflowRequestId) && showModuleAction('handovers','submit')" @click="submit(r)">提交审批</a><a v-if="r.reviewRequestId && r.assignmentRequestId" @click="view(r,'review')">审批记录</a><a v-if="r.status === 'confirmed' && showModuleAction('handovers','edit')" @click="change(r)">发起变更</a></a-space></template></a-table-column>
      </a-table>
    </a-card>
    <a-modal :visible="visible" :title="editing?.id ? '修改项目交接单' : '新建项目交接单'" width="min(1100px,96vw)" :footer="null" :mask-closable="!saving" @cancel="visible=false">
      <a-form-model layout="vertical">
        <a-form-model-item label="已签署生效合同" required><a-select v-model="contractId" show-search option-filter-prop="children" :disabled="!!editing?.id" placeholder="选择合同，客户和合同信息自动带入" @change="selectContract"><a-select-option v-for="c in options.contracts || []" :key="c.id" :value="c.id">{{ c.customerName }} · {{ c.name }} · {{ c.code }}</a-select-option></a-select></a-form-model-item>
        <a-form-model-item label="交接主题" required><a-input v-model="title" :max-length="200" placeholder="例如：成都门店人员外包交接" /></a-form-model-item>
      </a-form-model>
      <handover-editor v-if="contract" v-model="form" :project="contract" :service-types="options.serviceTypes || []" />
      <div class="footer"><a-button @click="visible=false">取消</a-button><a-button type="primary" :loading="saving" @click="save">保存草稿</a-button></div>
    </a-modal>
    <a-modal :visible="!!assigning" title="分配项目负责人 · 启动流程二" width="min(1100px,96vw)" ok-text="确认分配并启动办理" :confirm-loading="assignmentLoading" @ok="confirmAssignment" @cancel="assigning=null">
      <a-alert type="info" show-icon message="交接审批已完成。选择负责人并确认后，才创建第二条办理流程，待办发给选中的具体人员。" />
      <handover-view v-if="assigning" :data="assigning.data || {}" :project="assigning"><template #responsibilities>
        <a-descriptions-item label="项目负责人（项目部）"><a-select v-model="assignmentOwner" show-search option-filter-prop="children" placeholder="请选择项目负责人（必填）" style="width:100%"><a-select-option v-for="p in assignmentPeople" :key="p.id" :value="p.id">{{ p.name }} · {{ p.deptName }}</a-select-option></a-select></a-descriptions-item>
        <a-descriptions-item label="执行人">待中后台办理时指定</a-descriptions-item>
      </template></handover-view>
    </a-modal>
    <a-modal :visible="!!viewing" title="交接资料" width="min(1100px,96vw)" :footer="null" @cancel="viewing=null"><handover-view v-if="viewing" :data="viewing.data || {}" :project="viewing" /></a-modal>
  </div>
</template>
<script>
import { deliveryRequest, handoverRequest } from '/src/api/eos/delivery/index.js'
import HandoverEditor from '../space/modules/HandoverEditor.vue'
import HandoverView from '../space/modules/HandoverView.vue'
import HandoverHandling from '../components/HandoverHandling.vue'
import BusDetail from '../../todoItem/todo/busDetail.vue'
import { handoverDraft } from '../space/handoverFields.js'
import { withModuleContexts } from '/src/utils/moduleContext.js'
export default {
  name: 'ProjectHandoverManagement', components: { HandoverEditor, HandoverView, HandoverHandling },
  mixins: [withModuleContexts({ handovers: { component: 'eos/delivery/handovers/index', label: '项目交接' } })],
  data: () => ({ rows: [], options: { contracts: [], serviceTypes: [] }, loading: false, saving: false, visible: false, viewing: null, assigning: null, assignmentPeople: [], assignmentOwner: undefined, assignmentLoading: false, editing: null, handlingTask: null, contractId: undefined, title: '', form: {} }),
  computed: {
    contract() { return (this.options.contracts || []).find(c => Number(c.id) === Number(this.contractId)) },
    filterContractId() { const id = Number(this.$route.query.contractId); return Number.isSafeInteger(id) && id > 0 ? id : null },
    filteredRows() { return this.rows.filter(row => (!this.filterContractId || Number(row.contractId) === this.filterContractId) && (!this.$route.query.projectId || String(row.projectId) === String(this.$route.query.projectId))) }
  },
  created() { this.load() },
  watch: { '$route.query': { deep: true, handler() { if (!this.loading) this.readRoute() } } },
  methods: {
    async load() {
      this.loading = true
      try {
        const [rows, options] = await Promise.all([deliveryRequest('/handovers'), deliveryRequest('/handovers/options')])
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
      if (this.$route.query.handoverId) {
        const row = this.rows.find(row => String(row.id) === String(this.$route.query.handoverId))
        if (row) await this.view(row)
        const query = { ...this.$route.query }; delete query.handoverId
        await this.$router.replace({ path: this.$route.path, query })
      }
      if (this.$route.query.create !== '1') return
      const contractId = Number(this.$route.query.contractId)
      if (!(this.options.contracts || []).some(contract => Number(contract.id) === contractId)) this.$message.warning('该合同暂不可交接，请核对合同状态和数据权限')
      else if (await this.create()) this.selectContract(contractId)
      const query = { ...this.$route.query }
      delete query.create
      await this.$router.replace({ path: this.$route.path, query })
    },
    clearContractFilter() { const query = { ...this.$route.query }; delete query.contractId; delete query.create; return this.$router.replace({ path: this.$route.path, query }) },
    async create() { if (!(await this.checkModuleAction({ module: 'handovers', action: 'add', label: '新建交接单' }))) return false; this.editing = null; this.contractId = undefined; this.title = ''; this.form = handoverDraft({}); this.visible = true; return true },
    edit(row) { this.editing = row; this.contractId = row.contractId; this.title = row.title; this.form = handoverDraft(row.data || {}); this.visible = true },
    selectContract(id) { this.contractId = id; const c = this.options.contracts.find(x => Number(x.id) === Number(id)); this.form = handoverDraft(c?.defaults || {}); this.title = this.title || `${c?.customerName || ''}项目交接` },
    async save() { if (!this.contractId || !this.title.trim()) return this.$message.warning('请选择合同并填写交接主题'); this.saving = true; try { await handoverRequest(`/handovers/contracts/${this.contractId}`, 'post', { id: this.editing?.id, revision: this.editing?.revision, title: this.title.trim(), data: this.form }); this.$message.success('交接草稿已保存'); this.visible = false; await this.load() } catch (e) { this.$message.error(e.message || '保存失败') } finally { this.saving = false } },
    async submit(row) { this.$antdconfirm({ title: '提交项目交接审批？', content: '仅发起交接审批；项目经理审批通过后停在待分配，由项目经理另行确认分配并启动办理流程。', onOk: async () => { try { await handoverRequest(`/handovers/${row.id}/submit`, 'post', { revision: row.revision }); this.$message.success('已发起审批，当前审批人可在待办中处理'); await this.load() } catch (e) { this.$message.error(e.message || '提交失败') } } }) },
    async view(row, phase = 'current') {
      if (phase === 'current' && (!row.workflowRequestId || row.status === 'draft')) { this.viewing = row; return }
      const { data: task } = await deliveryRequest(`/handovers/${row.id}/task`, { phase })
      if (task.canHandle) { await this.$router.push({ path: '/delivery/handovers', query: { ...this.$route.query, handleId: String(row.id) } }); return }
      this.$createAntdDrawer({ drawerProps: { title: task.canHandle ? '项目交接办理' : task.canApprove ? '项目交接审批' : '交接流程详情', width: 'min(1200px,96vw)' }, content: { template: BusDetail, props: { todoItem: task, row: task.form || {}, detailCompName: 'WorkflowActionTodoDetail', isOnlyShowProcess: !task.canApprove && !task.canHandle }, on: { getList: () => this.load() } } })
    },
    async leaveHandling() { this.handlingTask = null; const query = { ...this.$route.query }; delete query.handleId; await this.$router.replace({ path: '/delivery/handovers', query }); await this.load() },
    async assign(row) {
      if (!(await this.checkModuleAction({ module: 'handovers', action: 'assign', label: '分配项目负责人' }))) return
      this.assignmentLoading = true
      try { this.assignmentPeople = (await deliveryRequest(`/handovers/${row.id}/assignment-options`)).data || []; this.assignmentOwner = row.operatorUserId || undefined; this.assigning = row } catch (e) { this.$message.error(e.message || '负责人选项加载失败') } finally { this.assignmentLoading = false }
    },
    async confirmAssignment() {
      if (!this.assignmentOwner) return this.$message.warning('请选择项目负责人')
      this.assignmentLoading = true
      try { await handoverRequest(`/handovers/${this.assigning.id}/assign`, 'post', { revision: this.assigning.revision, projectOperatorUserId: this.assignmentOwner }); this.assigning = null; this.$message.success('已确认分配，第二条办理流程已启动'); await this.load() } catch (e) { this.$message.error(e.message || '分配失败') } finally { this.assignmentLoading = false }
    },
    async change(row) { const { data } = await handoverRequest(`/handovers/${row.id}/change`, 'post'); await this.load(); const draft = this.rows.find(r => r.id === data.id); if (draft) this.edit(draft) },
    openProject(row) { if (row.projectId) this.$router.push(`/delivery/projects/${row.projectId}/space?tab=handover`) },
    statusLabel(s) { return ({ draft: '草稿', submitted: '待发起审批', approving: '待项目经理审批', approved: '待分配负责人', assign_rejected: '待重新分配', assignment_withdrawn: '办理已撤回', handling: '待项目人员办理', backoffice: '待中后台办理', confirmed: '交接完成', rejected: '已退回', withdrawn: '已撤回' })[s] || s },
    statusColor(s) { return ({ draft: 'default', submitted: 'blue', approving: 'orange', confirmed: 'green', rejected: 'red', withdrawn: 'default' })[s] || 'default' }
  }
}
</script>
<style scoped>
.heading{display:flex;justify-content:space-between;align-items:flex-start;gap:16px;margin-bottom:16px}.heading h2{margin:0 0 6px}.heading p{margin:0;color:#7b8494}.hint{margin:12px 0 18px}.footer{display:flex;justify-content:flex-end;gap:8px;margin-top:18px}small{display:block;color:#87909e}
</style>
