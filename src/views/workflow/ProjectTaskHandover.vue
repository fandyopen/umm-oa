<template>
  <section class="task-handover">
    <a-alert v-if="notice" class="task-notice" type="info" show-icon :message="notice.message || '仅需知悉，无需审批或办理。'" />
    <header>
      <strong>项目交接单</strong>
      <span v-if="sheet.title">{{ sheet.title }}</span>
      <a-tag v-if="sheet.versionNo" color="blue">V{{ sheet.versionNo }}</a-tag>
    </header>
    <p v-if="instruction" class="task-instruction">{{ instruction }}</p>
    <a-alert v-if="sheet.missing || !sheet.data" type="warning" show-icon message="未找到本次申请对应的交接单，请联系项目负责人核对交接资料。" />
    <template v-else>
      <template v-if="sheet.summaryOnly">
        <a-descriptions title="交接摘要" bordered size="small" :column="1">
          <a-descriptions-item v-if="sheet.data.serviceTypeLabel" label="合作类型">{{ sheet.data.serviceTypeLabel }}</a-descriptions-item>
          <a-descriptions-item v-if="sheet.data.location" label="人员所在地">{{ sheet.data.location }}</a-descriptions-item>
          <a-descriptions-item v-if="sheet.data.positions?.length" label="岗位需求">
            <div v-for="(position, index) in sheet.data.positions" :key="index">{{ position.name }}<span v-if="position.count"> · {{ position.count }} 人</span></div>
          </a-descriptions-item>
          <a-descriptions-item label="项目需求摘要">{{ sheet.data.requirements || '未填写' }}</a-descriptions-item>
        </a-descriptions>
        <p class="task-note">当前仅展示交接摘要。查看完整交接单需要对应的项目交接查看权限。</p>
      </template>
      <handover-view v-else :data="sheet.data" :project="sheet.project || {}" />
    </template>
    <a-button v-if="notice?.link?.path" class="task-link" icon="link" @click="openBusiness">查看关联业务</a-button>
  </section>
</template>

<script>
import HandoverView from '/src/views/eos/delivery/space/modules/HandoverView.vue'

export default {
  name: 'ProjectTaskHandover',
  components: { HandoverView },
  props: {
    sheet: { type: Object, required: true },
    task: { type: Object, default: () => ({}) },
    notice: { type: Object, default: null }
  },
  computed: {
    instruction() {
      if (this.task.nodeType === 'execution' && this.task.canCompleteExecution) return '请按交接单和办理说明完成本次工作，完成后点击下方「确认本次办理完成」。'
      if (this.task.nodeType === 'handling' && this.task.canHandle) return this.task.assignExecutor
        ? '请核对交接要求，在下方指定执行人并提交办理。'
        : '请核对交接要求，完成下方办理表单后提交。'
      if (this.task.canApprove) return '请核对交接单与本次申请，确认服务要求和关键约定后填写审批意见。'
      if (this.task.nodeType === 'notify') return '本次为业务提醒，仅需知悉，无需审批或办理。'
      return ''
    }
  },
  methods: {
    async openBusiness() {
      try {
        await this.$router.push(this.notice.link)
        this.$emit('close')
      } catch (error) {
        if (error.name !== 'NavigationDuplicated') this.$message.warning('当前账号无法打开该业务，请检查页面权限')
      }
    }
  }
}
</script>

<style scoped>
.task-handover { margin: 16px 0; overflow-wrap: anywhere; }
.task-handover header { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin: 0 0 12px; }
.task-handover header strong { font-size: 16px; color: var(--umm-text-primary, #243b53); }
.task-notice { white-space: pre-line; margin-bottom: 16px; }
.task-instruction { padding: 10px 12px; background: #effaf8; border-left: 3px solid #11a99c; color: #13685f; }
.task-note { margin-top: 8px; font-size: 13px; color: var(--umm-text-secondary, #66778a); }
.task-link { margin-top: 12px; }
</style>
