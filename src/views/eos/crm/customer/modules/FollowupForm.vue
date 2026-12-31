<template>
  <a-form-model :label-col="{ span: 5 }" :wrapper-col="{ span: 19 }">
    <a-alert v-if="days" class="tw-mb-4" type="info" show-icon :message="frequencyLabel+' · 建议 '+days+' 天后跟进，可调整下次时间。'" />
    <a-form-model-item label="跟进时间" required>
      <a-date-picker v-model="form.followupTime" show-time value-format="YYYY-MM-DD HH:mm:ss" class="tw-w-full" />
    </a-form-model-item>
    <a-form-model-item label="跟进方式">
      <a-select v-model="form.method">
        <a-select-option v-for="item in methods" :key="item" :value="item">{{ item }}</a-select-option>
      </a-select>
    </a-form-model-item>
    <a-form-model-item label="跟进结果">
      <a-textarea v-model="form.content" :auto-size="{ minRows: 4, maxRows: 8 }" placeholder="记录客户需求、反馈和沟通结论" />
    </a-form-model-item>
    <a-form-model-item label="下一步计划">
      <a-textarea v-model="form.nextPlan" :auto-size="{ minRows: 3, maxRows: 6 }" placeholder="下一步要做什么、何时跟进" />
    </a-form-model-item>
    <a-form-model-item label="下次跟进">
      <a-date-picker v-model="form.nextFollowupTime" @change="manual=true" show-time value-format="YYYY-MM-DD HH:mm:ss" class="tw-w-full" />
    </a-form-model-item>
    <a-form-model-item v-if="nextStage && canModule('opportunity','track')" label="商机阶段">
      <a-checkbox v-model="advance">同时推进至「{{ nextStage }}」</a-checkbox>
      <div class="tw-text-gray-500">不勾选只记录跟进。需要审批时，审批通过后两项一起生效。</div>
    </a-form-model-item>
    <div class="followup-actions">
      <a-button :disabled="saving" @click="$emit('close')">取消</a-button>
      <a-button type="primary" :loading="saving" :disabled="submitted" @click="submit">保存跟进</a-button>
    </div>
  </a-form-model>
</template>

<script>
import { getDicts } from '/src/api/system/dict/data.js'
import moment from 'moment'
import { followupTarget } from '../pipeline.js'
import { withModuleContexts } from '/src/utils/moduleContext.js'
import { crmModules } from '/src/views/eos/crm/moduleContexts.js'

export default {
  name: 'FollowupForm',
  mixins: [withModuleContexts({ customer: crmModules.customer, opportunity: crmModules.opportunity })],
  computed: { nextStage() { return followupTarget(this.record) } },
  props: {
    record: { type: Object, default: () => ({}) },
    customerId: { type: Number, required: true },
    customerName: { type: String, default: '' }
  },
  data() {
    return {
      advance: false, days:0, manual:false, frequencyLabel:'',
      saving: false,
      submitted: false,
      methods: ['电话', '微信', '邮件', '拜访', '会议', '其他'],
      form: {
        followupTime: moment().format('YYYY-MM-DD HH:mm:ss'),
        method: '电话',
        content: '',
        nextPlan: '',
        nextFollowupTime: ''
      }
    }
  },
  async created() {
    if (!this.record.opportunityId || ['赢单','输单','已签约'].includes(this.record.pipelineStage)) return
    try {
      const options = (await getDicts('OpportunityFollowupFrequency')).data || []
      const item = options.find(i => i.dictValue === (this.record.frequency || 'normal'))
      if (!item || item.dictSort < 1 || item.dictSort > 365) return
      this.frequencyLabel = item.dictLabel
      this.days = Number(item.dictSort)
      this.suggest()
    } catch (e) { this.$message.warning('未读取到跟进节奏，请手动设置下次时间') }
  },
  watch: { 'form.followupTime'() { this.suggest() } },
  methods: {
    suggest() {
      if (this.days && this.form.followupTime && !this.manual) this.form.nextFollowupTime = moment(this.form.followupTime).add(this.days, 'days').format('YYYY-MM-DD HH:mm:ss')
    },
    async submit() {
      if (this.saving || this.submitted) return
      this.saving = true
      try {
        const progress = this.advance && this.nextStage ? { advanceTo: this.nextStage, opportunityId: this.record.opportunityId } : {}
        const response = await this.submitConfiguredAction('track', { ...this.form, ...progress, customerId: this.customerId, customerName: this.customerName }, '保存跟进')
        if (!response) return
        this.$message.success(response.data.status === 'pendingApproval' ? '跟进已提交审批，通过后正式保存' : '跟进记录已保存')
        this.submitted = true
        this.$emit('ok', response.data)
      } catch (error) {
        this.$message.error(error.message || String(error))
      } finally {
        this.saving = false
      }
    }
  }
}
</script>

<style scoped>
.followup-actions {
  display: flex;
  gap: 10px;
  justify-content: flex-end;
  padding-top: 12px;
}
</style>
