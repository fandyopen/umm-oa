<template>
  <div class="workflow-handling-form"><pending-workflow :record="task" />
    <a-alert type="info" show-icon class="tw-mb-4" :message="readonly || !task.canHandle ? '以下为本节点的办理表单与已保存结果，当前仅供查看。' : '请核对业务资料并填写办理表单。提交后保存办理结果，继续下一节点。'" />
    <component :is="detailCompName" :row="row" :form-id="task.formId" :form-key="task.formKey" :todo-item="businessTask" @approval-fields-change="approvalFields = $event" />
    <a-divider>{{ task.taskName || '业务办理' }}</a-divider>
    <a-form-model layout="vertical">
      <a-form-model-item v-if="task.assignExecutor" label="执行人" :required="task.canHandle && !readonly">
        <a-select v-if="task.canHandle && !readonly" v-model="executorUserId" :loading="executorsLoading" show-search option-filter-prop="children" placeholder="请选择具体执行人" style="width:100%"><a-select-option v-for="person in executors" :key="person.id" :value="person.id">{{ person.name }}{{ person.deptName ? ' · ' + person.deptName : '' }}{{ person.phone ? ' · ' + person.phone : '' }}</a-select-option></a-select>
        <span v-else>{{ task.handlingData?._executorName || row.handlerUserName || row.handlerName || '未指定' }}</span>
        <small>整个流程通过后生效，并向执行人发送业务待办。</small>
      </a-form-model-item>
      <a-form-model-item v-for="field in task.handlingFields || []" :key="field.key" :label="field.label" :required="!!field.required">
        <a-textarea v-if="field.type === 'textarea'" v-model="form[field.key]" :rows="4" :max-length="4000" :disabled="!task.canHandle || readonly" />
        <a-input-number v-else-if="field.type === 'number'" v-model="form[field.key]" :disabled="!task.canHandle || readonly" style="width:100%" />
        <a-input v-else v-model="form[field.key]" :type="field.type === 'date' ? 'date' : 'text'" :max-length="4000" :disabled="!task.canHandle || readonly" />
      </a-form-model-item>
      <a-form-model-item v-if="task.canHandle && !readonly" label="补充说明"><a-textarea v-model="comment" :rows="2" :max-length="2000" placeholder="选填" /></a-form-model-item>
    </a-form-model>
    <a-space v-if="task.canHandle && !readonly"><a-button type="primary" :loading="submitting" @click="submit(true)">提交办理</a-button><a-button :disabled="submitting" @click="returnVisible=true">退回</a-button><a-button :disabled="submitting" @click="$emit('close')">取消</a-button></a-space>
    <a-modal :visible="returnVisible" title="退回办理" :confirm-loading="submitting" @ok="submit(false)" @cancel="returnVisible=false"><a-textarea v-model="returnComment" :max-length="2000" :rows="4" placeholder="请说明需要调整的事项" /></a-modal>
  </div>
</template>
<script>
import { completeTask } from '/src/api/activiti/process.js'
import WorkflowActionTodoDetail from './todoDetail.vue'
import LowCodeTodoDetail from '/src/views/lowCode/todoDetail.vue'
import { getHandlingExecutors } from '/src/api/workflow/action.js'
export default {
  components: { WorkflowActionTodoDetail, LowCodeTodoDetail },
  props: { task: { type: Object, required: true }, row: { type: Object, default: () => ({}) }, detailCompName: { type: String, default: 'WorkflowActionTodoDetail' }, readonly: { type: Boolean, default: false } },
  data() { const form = { ...(this.task.handlingData || {}) }; delete form._executorUserId; delete form._executorName; return { form, executorUserId: this.task.handlingData?._executorUserId || this.row.handlerUserId || undefined, executors: [], executorsLoading: false, approvalFields: {}, comment: '', returnComment: '', returnVisible: false, submitting: false } },
  computed: { businessTask() { return this.task.assignExecutor ? { ...this.task, approvalEditableFields: (this.task.approvalEditableFields || []).filter(key => key !== 'handlerUserId'), handlingEditableFields: (this.task.handlingEditableFields || []).filter(key => key !== 'handlerUserId') } : this.task } },
  created() { if (this.task.assignExecutor && this.task.canHandle && !this.readonly) this.loadExecutors() },
  methods: {
    async loadExecutors() { this.executorsLoading = true; try { this.executors = (await getHandlingExecutors(this.task.taskId)).data || [] } catch (error) { this.$message.error(error.message || '执行人列表加载失败') } finally { this.executorsLoading = false } },
    async submit(pass) {
      if (this.submitting || !this.task.canHandle || this.readonly) return
      if (pass && this.task.assignExecutor && !this.executorUserId) return this.$message.warning('请选择执行人')
      if (pass) for (const field of this.task.handlingFields || []) if (field.required && (this.form[field.key] == null || String(this.form[field.key]).trim() === '')) return this.$message.warning('请填写' + field.label)
      if (!pass && this.task.rejectionCommentRequired !== false && !this.returnComment.trim()) return this.$message.warning('请填写退回说明')
      this.submitting = true
      try {
        const fields = { ...this.approvalFields, ...(this.task.assignExecutor ? { handlerUserId: this.executorUserId } : {}) }
        await completeTask({ taskId: this.task.taskId, instanceId: this.task.instanceId, type: this.task.businessType, dataId: this.task.formId, variablesStr: JSON.stringify({ pass, comment: pass ? this.comment.trim() || '办理完成' : this.returnComment.trim(), approvalFields: pass ? fields : {}, handlingData: pass ? this.form : {} }) })
        this.$message.success(pass ? '办理结果已保存，已继续流转' : '已退回')
        this.returnVisible = false
        this.$emit('changed'); this.$emit('close')
      } catch (error) { this.$message.error(error.message || '办理提交失败') } finally { this.submitting = false }
    }
  }
}
</script>
<style scoped>small{display:block;margin-top:6px;color:#7b8190}</style>
