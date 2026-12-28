<template>
  <a-modal :visible="true" title="删除项目" width="min(600px, 96vw)" :mask-closable="false"
    :closable="!saving" :keyboard="!saving" :confirm-loading="saving"
    :ok-text="mode === 'physical' ? '永久删除' : '确认软删除'" ok-type="danger"
    :ok-button-props="{ props: { disabled: !ready } }" @ok="submit" @cancel="close">
    <a-spin :spinning="loading">
      <a-alert v-if="error" type="error" show-icon :message="error" />
      <template v-if="plan">
        <h3>{{ plan.name }}</h3>
        <p>项目编号 {{ plan.code }} · 涉及 {{ plan.tables.length }} 张表，共 {{ plan.total }} 条记录</p>
        <details><summary>查看关联数据</summary><ul class="records"><li v-for="row in plan.tables" :key="row.table">{{ row.label }} · {{ row.count }} 条</li></ul></details>
        <p class="choice"><a-radio-group v-model="mode" :disabled="saving">
          <a-radio value="soft" :disabled="plan.hidden">软删除</a-radio><a-radio value="physical">物理删除</a-radio>
        </a-radio-group></p>
        <p v-if="plan.sharedPayrollItems || plan.sharedCommissionBatches">涉及 {{ plan.sharedPayrollItems }} 条共享工资明细、{{ plan.sharedCommissionBatches }} 个共享提成批次，仅处理本项目的份额。</p>
        <p v-if="plan.sharedReceipts">其中 {{ plan.sharedReceipts }} 笔回款由多个项目共用，将保留资金流水并移除本项目的分摊。</p>
        <template v-if="mode === 'physical'">
          <a-alert type="warning" show-icon message="项目专属数据将永久删除，包括已发工资、已开票和回款记录。此次操作没有自动备份。" />
          <label class="confirm-code">输入项目编号确认永久删除<a-input v-model="code" :disabled="saving" autocomplete="off" /></label>
        </template>
        <a-alert v-else type="info" show-icon message="项目及专属业务将从列表、待办和统计中隐藏，可在业务数据清理的清理记录中恢复。" />
      </template>
      <a-button v-if="error && !plan" :loading="loading" @click="load">重新预览</a-button>
    </a-spin>
  </a-modal>
</template>
<script>
import { previewProjectDeletion, executeProjectDeletion } from '/src/api/system/businessCleanup.js'
export default {
  name: 'ProjectDeletionDialog',
  props: { projectId: { type: [String, Number], required: true } },
  data: () => ({ plan: null, loading: false, saving: false, mode: 'soft', code: '', error: '' }),
  computed: {
    ready() { return !!this.plan && !this.loading && !this.saving && (this.mode === 'physical' ? this.code === this.plan.code : !this.plan.hidden) }
  },
  mounted() { this.load() },
  methods: {
    async load() {
      this.loading = true
      this.error = ''
      this.code = ''
      try {
        this.plan = (await previewProjectDeletion(this.projectId)).data
        this.mode = this.plan.hidden ? 'physical' : 'soft'
      } catch (e) { this.error = e.message || '无法读取删除范围' }
      finally { this.loading = false }
    },
    close() { if (!this.saving) this.$emit('close') },
    async submit() {
      if (!this.ready) return
      this.saving = true
      try {
        await executeProjectDeletion(this.projectId, { mode: this.mode, code: this.code, signature: this.plan.signature })
        this.$message.success(this.mode === 'soft' ? '项目及关联业务已隐藏' : '项目及专属业务已永久删除')
        this.$emit('done')
      } catch (e) { this.plan = null; this.error = e.message || '删除失败，请重新预览' }
      finally { this.saving = false }
    }
  }
}
</script>
<style scoped>
.choice,.confirm-code { display:block; margin:16px 0 8px; }
.records { max-height:190px; overflow:auto; margin-top:8px; }
summary {cursor:pointer;}
</style>
