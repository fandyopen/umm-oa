<template>
  <a-modal title="修改项目设置" :visible="visible" :confirm-loading="busy" :mask-closable="!busy" @cancel="close" @ok="save">
    <a-spin :spinning="loading">
      <a-form-model layout="vertical">
        <a-form-model-item label="客户／生效合同"><a-input :value="project.customerName + ' / ' + project.contractName" disabled /></a-form-model-item>
        <a-form-model-item label="项目名称" required><a-input v-model="form.name" :max-length="200" /></a-form-model-item>
        <a-form-model-item label="项目服务类型" required
          ><a-select v-model="form.serviceType" :disabled="classificationLocked" show-search option-filter-prop="children"
            ><a-select-option v-for="t in types" :key="t.value" :value="t.value">{{ t.label }}</a-select-option></a-select
          ><small v-if="classificationLocked">交接已提交或确认，服务类型调整请发起项目变更。</small></a-form-model-item
        >
        <a-form-model-item label="项目负责人"
          ><a-select v-model="form.managerUserId" show-search allow-clear option-filter-prop="children" placeholder="选择项目部及其下属部门人员"
            ><a-select-option v-for="u in managers" :key="u.id" :value="u.id" :disabled="u.disabled">{{ u.name }}{{ u.disabled ? '（已不在可选范围，请重新选择）' : u.deptName ? ' · ' + u.deptName : '' }}</a-select-option></a-select
          ></a-form-model-item
        >
        <a-row :gutter="16"
          ><a-col :span="12"
            ><a-form-model-item label="项目开始时间"><a-input :value="project.projectStartDate" disabled /></a-form-model-item></a-col
          ><a-col :span="12"
            ><a-form-model-item label="项目结束时间"><a-input :value="project.projectEndDate" disabled /></a-form-model-item></a-col
        ></a-row>
        <a-form-model-item label="履约期限" required><a-date-picker v-model="form.targetDate" value-format="YYYY-MM-DD" style="width: 100%" /></a-form-model-item>
        <a-form-model-item label="项目要求"><a-textarea v-model="form.requirements" :rows="3" :max-length="4000" placeholder="选填" /></a-form-model-item>
        <project-service-settings v-model="form" :options="options" :recruitment-locked="classificationLocked" :billing-mode="project.billingMode || 'monthly'" />
      </a-form-model>
    </a-spin>
  </a-modal>
</template>
<script>
import { deliveryRequest } from '/src/api/eos/delivery/index.js'
import { withModuleContexts } from '/src/utils/moduleContext.js'
import ProjectServiceSettings from '../../components/ProjectServiceSettings.vue'
export default {
  name: 'ProjectSpaceSettings',
  components: { ProjectServiceSettings },
  props: { visible: Boolean, project: { type: Object, required: true }, classificationLocked: Boolean },
  mixins: [withModuleContexts({ projects: { component: 'eos/delivery/projects/index', label: '项目总览' } })],
  data: () => ({ busy: false, loading: false, form: {}, options: {} }),
  computed: {
    types() {
      const values = [...(this.options.serviceTypes || [])]
      if (this.form.serviceType && !values.some(t => t.value === this.form.serviceType)) values.push({ value: this.form.serviceType, label: this.project.serviceTypeLabel || this.form.serviceType })
      return values
    },
    managers() {
      const values = [...(this.options.managers || [])]
      if (this.form.managerUserId && !values.some(u => u.id === this.form.managerUserId)) values.push({ id: this.form.managerUserId, name: this.project.managerName || '原项目负责人', disabled: true })
      return values
    }
  },
  watch: {
    visible: {
      immediate: true,
      handler(value) {
        if (value) this.open()
      }
    }
  },
  methods: {
    async open() {
      this.form = {
        projectId: this.project.id,
        contractId: this.project.contractId,
        revision: this.project.revision,
        name: this.project.name,
        serviceType: this.project.serviceType,
        managerUserId: this.project.managerUserId || undefined,
        targetDate: this.project.targetDate,
        requirements: this.project.requirements || '',
        serviceConfig: { ...(this.project.serviceConfig || {}) },
        serviceFeeRule: this.project.serviceFeeRule || ''
      }
      this.loading = true
      try {
        this.options = (await deliveryRequest('/options')).data || {}
      } finally {
        this.loading = false
      }
    },
    close() {
      if (!this.busy) this.$emit('close')
    },
    async save() {
      if (this.busy || this.loading) return
      if (!this.form.name?.trim() || !this.form.serviceType || !this.form.targetDate) return this.$message.warning('请填写项目名称、项目服务类型和履约期限')
      if (this.form.managerUserId && !(this.options.managers || []).some(u => u.id === this.form.managerUserId)) return this.$message.warning('请重新选择项目部及其下属部门的在职负责人，或清空负责人')
      this.busy = true
      try {
        const response = await this.submitConfiguredAction('edit', { ...this.form, title: '修改项目：' + this.form.name }, '修改项目设置', 'projects')
        if (!response) return
        this.$message.success(response.data.status === 'pendingApproval' ? '已提交审批，通过后更新项目设置' : '项目设置已更新')
        this.$emit('close')
        this.$emit('changed')
      } finally {
        this.busy = false
      }
    }
  }
}
</script>
<style scoped>
small {
  color: #8590a2;
}
</style>
