<template>
  <div>
    <handover-view :data="row.handoverData || {}">
      <template #responsibilities>
        <a-descriptions-item label="项目负责人（项目部）">
          <template v-if="editable.includes('projectOperatorUserId')">
            <a-select v-model="form.projectOperatorUserId" :loading="loading" show-search option-filter-prop="children" style="width:100%" placeholder="请选择项目部人员" @change="emit"><a-select-option v-for="p in projectPeople" :key="p.id" :value="p.id">{{ p.name }} · {{ p.deptName }}</a-select-option></a-select>
            <small>流程流转到对应办理节点后，由指定人员进入业务表单办理。</small>
          </template>
          <span v-else>{{ row.projectOperatorName || '尚未指定' }}</span>
        </a-descriptions-item>
        <a-descriptions-item label="执行人">
          <template v-if="editable.includes('handlerUserId')">
            <a-select v-model="form.handlerUserId" :loading="loading" show-search option-filter-prop="children" style="width:100%" placeholder="请选择后续执行人" @change="emit"><a-select-option v-for="p in handlerPeople" :key="p.id" :value="p.id">{{ p.name }} · {{ p.deptName }}</a-select-option></a-select>
            <small>由获授权的流程节点指定，全部流程通过后生效并生成对应待办。</small>
          </template>
          <span v-else>{{ row.handlerName || '待流程指定' }}</span>
        </a-descriptions-item>
      </template>
    </handover-view>
    <a-descriptions v-if="row.projectName || row.completionNote" bordered :column="1" size="small" class="tw-mt-4">
      <a-descriptions-item v-if="row.projectName" label="关联项目">{{ row.projectName }}</a-descriptions-item>
      <a-descriptions-item v-if="row.completionNote" label="办理意见">{{ row.completionNote }}</a-descriptions-item>
    </a-descriptions>
    <a-alert v-if="showHandlingEntry && task.canHandle && task.businessPage !== 'business_form'" type="info" show-icon class="tw-my-4" message="当前是办理环节，请进入交接办理页面操作，提交后按已配置流程继续流转。" />
    <a-button v-if="showHandlingEntry && task.canHandle && task.businessPage !== 'business_form'" type="primary" @click="enterHandling">进入办理页面</a-button>
  </div>
</template>
<script>
import { deliveryRequest } from '/src/api/eos/delivery/index.js'
import { handoverHandlingLocation } from '/src/utils/handoverWorkflow.js'
import HandoverView from '../space/modules/HandoverView.vue'
export default {
  components: { HandoverView },
  props: { row: { type: Object, required: true }, task: { type: Object, required: true }, showHandlingEntry: { type: Boolean, default: true } },
  data() { return { form: { projectOperatorUserId: this.row.projectOperatorUserId, handlerUserId: this.row.handlerUserId }, projectPeople: [], handlerPeople: [], loading: false } },
  computed: { editable() { return this.task.canApprove ? this.task.approvalEditableFields || [] : this.task.canHandle ? (this.task.handlingEditableFields || []).filter(field => field === 'handlerUserId') : [] } },
  created() { this.load() },
  methods: {
    async load() {
      this.loading = true
      try {
        const params = { instanceId: this.task.instanceId, taskId: this.task.taskId }
        if (this.editable.includes('projectOperatorUserId')) this.projectPeople = (await deliveryRequest('/handovers/assignees', { ...params, project: true })).data.rows || []
        if (this.editable.includes('handlerUserId')) this.handlerPeople = (await deliveryRequest('/handovers/assignees', { ...params, project: false })).data.rows || []
        this.emit()
      } catch (e) { this.$message.error(e.message || '交接负责人加载失败') } finally { this.loading = false }
    },
    emit() { const fields = {}; for (const field of this.editable) fields[field] = this.form[field]; this.$emit('approval-fields-change', fields) },
    enterHandling() { this.$router.push(handoverHandlingLocation(this.task)); this.$emit('close') }
  }
}
</script>
<style scoped>small{display:block;margin-top:6px;color:#7b8190}</style>
