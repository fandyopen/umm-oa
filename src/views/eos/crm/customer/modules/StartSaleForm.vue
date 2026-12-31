<template>
  <a-form-model :label-col="{ span: 6 }" :wrapper-col="{ span: 18 }">
    <a-alert class="tw-mb-4" show-icon type="info" :message="editing ? '修改商机信息不会改变当前阶段。' : reactivate ? '保留原来的阶段记录和合同，新一轮从初步接洽开始。' : '沿用客户名称和负责人，确认后可在列表中直接推进。'" />
    <sales-fields v-model="sales" :options="options" :required="!editing || !!(record.opportunityTypes || []).length" @busy="uploading=$event" />
    <div class="tw-flex tw-justify-end tw-gap-2">
      <a-button :disabled="saving" @click="$emit('close')">取消</a-button>
      <a-button type="primary" :loading="saving" :disabled="uploading" @click="submit">{{ reactivate ? '重新激活' : '保存商机' }}</a-button>
    </div>
  </a-form-model>
</template>
<script>
import { loadCustomerDictionaries } from '../customerDictionaries.js'
import SalesFields from './SalesFields.vue'
import { salesDraft } from '../pipeline.js'
import { startCustomerOpportunity } from '/src/api/eos/crm/index.js'

export default {
  components: { SalesFields },
  props: { record: { type: Object, required: true }, reactivate: Boolean, editing: Boolean },
  async created() {
    try { this.options = await loadCustomerDictionaries() }
    catch (e) { this.$message.error('选项加载失败，请重试') }
  },
  data() { return { options:{}, uploading:false, sales: salesDraft(this.editing ? this.record : {}), saving: false } },
  methods: {
    async submit() {
      if (this.saving || this.uploading) return
      if ((!this.editing || this.record.opportunityTypes?.length) && !this.sales.opportunityTypes.length) return this.$message.warning('请至少选择一种商机类型')
      this.saving = true
      try {
        const values = Object.fromEntries(Object.entries(this.sales).map(([key, value]) => [key, value ?? '']))
        const result = await startCustomerOpportunity(this.record.id, { ...values, id: this.record.opportunityId, reactivate: this.reactivate })
        this.$message.success(result.data.status === 'pendingApproval' ? '商机已提交审批' : this.editing ? '商机信息已保存' : '已进入初步接洽，可继续推进')
        this.$emit('ok', result.data)
      } catch (error) {
        this.$message.error(error.message || '商机保存失败')
      } finally { this.saving = false }
    }
  }
}
</script>
