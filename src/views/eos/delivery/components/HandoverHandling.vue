<template>
  <div>
    <a-page-header :title="task.taskName || '项目交接办理'" :sub-title="row.title" @back="$emit('back')" />
    <a-card :bordered="false">
      <a-alert show-icon :type="task.canHandle ? 'info' : 'warning'" :message="task.canHandle ? (isExecutor ? '核对交接内容，选择执行人后确认提交。随后向执行人发送业务提醒，无须执行人审批。' : '核对交接内容并关联项目，确认后提交中后台办理。办理意见可选填。') : '当前已不在你的办理环节，以下资料仅供查看。'" class="tw-mb-4" />
      <handover-workflow-fields :row="row" :task="task" :show-handling-entry="false" @approval-fields-change="updateFields" />
      <a-divider>{{ isExecutor ? '中后台办理' : '项目负责人确认' }}</a-divider>
      <a-form-model layout="vertical">
        <a-form-model-item v-if="!isExecutor" label="关联项目" required>
          <a-select v-model="form.projectId" :disabled="!task.canHandle || !!row.projectId" :loading="loading" show-search option-filter-prop="children" placeholder="选择本合同下的项目" style="width:100%"><a-select-option v-for="p in projectChoices" :key="p.id" :value="p.id">{{ p.name }} · {{ p.code }}</a-select-option></a-select>
          <p v-if="task.canHandle" class="project-actions"><a @click="loadProjects">刷新项目</a><a v-if="showModuleAction('projects','add')" @click="createProject">新建项目</a><a v-if="form.projectId" @click="openProject">进入项目完善资料</a></p>
          <small>项目实际负责人须与本交接单指定的项目负责人一致；未指定时提交后自动同步。新建项目后，返回本页刷新并选择。</small>
        </a-form-model-item>
        <a-form-model-item label="办理意见（选填）"><a-textarea v-model="form.completionNote" :disabled="!task.canHandle" :rows="4" :max-length="4000" placeholder="可补充资料核对情况和需中后台关注的事项" /></a-form-model-item>
      </a-form-model>
      <a-space v-if="task.canHandle"><a-button type="primary" :loading="submitting" @click="submit">{{ isExecutor ? '确认提交并通知执行人' : '确认提交中后台' }}</a-button><a-button :disabled="submitting" @click="returnVisible=true">{{ isExecutor ? '退回项目负责人' : '退回项目经理重新分配' }}</a-button><a-button :disabled="submitting" @click="$emit('back')">返回列表</a-button></a-space>
      <a-divider>流程记录</a-divider>
      <process-history :instance-id="task.instanceId" :is-show-process-pic="false" :is-show-close-btn="false" />
    </a-card>
    <a-modal :title="isExecutor ? '退回项目负责人' : '退回项目经理重新分配'" :visible="returnVisible" :confirm-loading="submitting" @ok="send(false)" @cancel="returnVisible=false"><a-textarea v-model="returnReason" :rows="4" :max-length="2000" placeholder="请说明需要项目经理调整的事项（必填）" /></a-modal>
  </div>
</template>
<script>
import { deliveryRequest, handoverRequest } from '/src/api/eos/delivery/index.js'
import { withModuleContexts } from '/src/utils/moduleContext.js'
import HandoverWorkflowFields from './HandoverWorkflowFields.vue'
import ProcessHistory from '/src/components/Activiti/HistoryG6Pro.vue'
export default {
  components: { HandoverWorkflowFields, ProcessHistory },
  mixins: [withModuleContexts({ projects: { component: 'eos/delivery/projects/index', label: '项目总览' } })],
  props: { task: { type: Object, required: true } },
  data() { const row = this.task.form || this.task.data || {}; return { form: { projectId: row.projectId || undefined, completionNote: this.task.handlingAction === 'assign_executor' ? '' : row.completionNote || '', handlerUserId: row.handlerUserId }, projects: [], loading: false, submitting: false, returnVisible: false, returnReason: '' } },
  computed: { projectChoices(){return this.row.projectId&&!this.projects.some(p=>Number(p.id)===Number(this.row.projectId))?[...this.projects,{id:this.row.projectId,name:this.row.projectName||'原关联项目',code:this.row.projectCode||''}]:this.projects},row() { return this.task.form || this.task.data || {} }, isExecutor() { return this.task.handlingAction === 'assign_executor' } },
  created() { if (!this.isExecutor) this.loadProjects() },
  methods: {
    updateFields(fields) { if ('handlerUserId' in fields) this.$set(this.form, 'handlerUserId', fields.handlerUserId) },
    async loadProjects() { this.loading = true; try { this.projects = (await deliveryRequest(`/handovers/${this.row.handoverId}/projects`)).data || [] } catch (e) { this.$message.error(e.message || '项目加载失败') } finally { this.loading = false } },
    async createProject() { if (await this.checkModuleAction({ module: 'projects', action: 'add', label: '新建项目' })) this.$router.push({ path: '/delivery/projects', query: { create: '1', contractId: String(this.row.contractId), managerUserId: String(this.row.projectOperatorUserId), returnHandoverId: String(this.row.handoverId) } }) },
    async openProject() { if (await this.checkModuleAction({ module: 'projects', label: '完善项目资料' })) this.$router.push({ path: `/delivery/projects/${this.form.projectId}/space` }) },
    submit() { if (this.isExecutor && !this.form.handlerUserId) return this.$message.warning('请选择执行人'); if (!this.isExecutor && !this.form.projectId) return this.$message.warning('请先建立或选择关联项目'); this.$antdconfirm({ title: this.isExecutor ? '确认完成办理并通知执行人？' : '确认提交中后台办理？', content: this.isExecutor ? '执行人和销售将收到业务提醒，无须再审批。' : '提交后交由中后台办理并指定执行人。', onOk: () => this.send(true) }) },
    async send(pass) {
      if (this.submitting || !this.task.canHandle) return
      if (!pass && !this.returnReason.trim()) return this.$message.warning('请填写退回原因')
      this.submitting = true
      try { await handoverRequest(`/handovers/${this.row.handoverId}/handle`, 'post', { taskId: this.task.taskId, instanceId: this.task.instanceId, pass, ...this.form, comment: this.returnReason.trim() }); this.returnVisible = false; this.$message.success(pass ? (this.isExecutor ? '办理已完成，已发送业务提醒' : '已提交中后台办理') : '已退回上一办理环节'); this.$emit('done') } catch (e) { this.$message.error(e.message || '办理提交失败，请刷新后重试') } finally { this.submitting = false }
    }
  }
}
</script>
<style scoped>.project-actions{display:flex;gap:16px;margin:10px 0}small{color:#7b8190}</style>
