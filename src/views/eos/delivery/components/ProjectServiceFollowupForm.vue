<template>
  <div>
    <a-form-model-item v-if="value.jobTitle" label="服务 JD"><a-input :value="value.jobTitle" disabled /></a-form-model-item>
    <a-form-model-item label="办事负责人">
      <a-select style="width: 100%" v-if="mode === 'approval' && canEditHandler" v-model="form.handlerUserId" show-search option-filter-prop="children" :loading="loading" placeholder="选择办事负责人" @change="emitApproval">
        <a-select-option v-for="person in assignees" :key="person.id" :value="person.id"
          >{{ person.name }}<template v-if="person.deptName"> · {{ person.deptName }}</template></a-select-option
        >
      </a-select>
      <a-input v-else :value="mode === 'submit' ? '由审批人指定' : form.handlerUserName || '尚未指定'" disabled />
    </a-form-model-item>
    <a-alert v-if="mode === 'submit'" type="info" show-icon message="办事负责人由审批人指定；审批通过后，该成员会收到项目待办提醒。" class="tw-mb-4" />
    <template v-if="showNotes">
    <a-form-model-item label="社保购买说明"><a-textarea v-model="form.socialInsurance" :rows="3" :max-length="4000" :readonly="mode !== 'submit'" @input="emitInput" /></a-form-model-item>
    <a-form-model-item label="公积金购买说明"><a-textarea v-model="form.housingFund" :rows="3" :max-length="4000" :readonly="mode !== 'submit'" @input="emitInput" /></a-form-model-item>
    <a-form-model-item label="商保购买说明"><a-textarea v-model="form.commercialInsurance" :rows="3" :max-length="4000" :readonly="mode !== 'submit'" @input="emitInput" /></a-form-model-item>
    </template>
  </div>
</template>

<script>
import { deliveryRequest } from '/src/api/eos/delivery/index.js'

export default {
  name: 'ProjectServiceFollowupForm',
  props: {
    value: { type: Object, default: () => ({}) },
    mode: { type: String, default: 'readonly' },
    canEditHandler: { type: Boolean, default: false },
    assigneePath: {type:String,default:'/followup-assignees'},
    showNotes: { type: Boolean, default: true },
    instanceId: { type: String, default: '' },
    taskId: { type: String, default: '' }
  },
  data() {
    return { form: { ...this.value }, assignees: [], loading: false }
  },
  watch: {
    value: {
      deep: true,
      handler(value) {
        this.form = { ...value }
      }
    },
    mode(value) {
      if (value === 'approval' && this.canEditHandler) this.loadAssignees()
    }
  },
  created() {
    if (this.mode === 'approval' && this.canEditHandler) this.loadAssignees()
  },
  methods: {
    emitInput() {
      if (this.mode === 'submit') this.$emit('input', { ...this.form })
    },
    emitApproval() {
      this.$emit('approval-fields-change', { handlerUserId: this.form.handlerUserId })
    },
    async loadAssignees() {
      this.loading = true
      try {
        this.assignees = (await deliveryRequest(this.assigneePath, { instanceId: this.instanceId, taskId: this.taskId })).data.rows || []
      } catch (error) {
        this.$message.error(error.message || '办事负责人列表加载失败')
      } finally {
        this.loading = false
      }
    }
  }
}
</script>
