<template>
  <a-button v-if="allowed" type="link" size="small" class="business-record-delete" :loading="busy" @click.stop="preview">删除</a-button>
</template>
<script>
import { deletionCapability, deletionPreview, deleteBusinessRecord } from '/src/api/businessDeletion.js'
export default {
  name: 'BusinessRecordDelete',
  props: { kind: { type: String, required: true }, record: { type: Object, required: true }, recordId: { type: [String, Number], default: undefined } },
  data: () => ({ allowed: false, busy: false, version: 0 }),
  computed: { id() { return this.recordId || this.record.id }, stateKey() { return [this.kind, this.id, this.record.revision, this.record.status, this.record.stage].join(':') }, eligible() { const state = this.kind === 'application' ? this.record.stage : this.record.status; return ['draft', 'cancelled', 'canceled', 'void', 'voided'].includes(state) || this.kind === 'job' && state === 'closed' || this.kind === 'contract' && state === 'completed' } },
  watch: { stateKey: { immediate: true, handler() { this.check() } } },
  beforeDestroy() { this.version++; this.destroyed = true },
  methods: {
    async check() { const version = ++this.version; this.allowed = false; if (!this.id || !this.eligible) return; try { const result = await deletionCapability(this.kind, this.id); if (version === this.version) this.allowed = result.allowed === true } catch (_) { if (version === this.version) this.allowed = false } },
    async preview() {
      if (this.busy) return
      this.busy = true
      const kind = this.kind, id = this.id, key = this.stateKey
      try {
        const { data: plan } = await deletionPreview(kind, id)
        if (this.destroyed || this.stateKey !== key) return
        const references = (plan.references || []).map(r => `${r.label || r.table}（${r.count}条）`).join('、')
        this.$antdconfirm({ title: plan.mode === 'physical' ? '确认永久删除这条记录？' : plan.mode === 'discard_correction' ? '确认删除本次薪资草稿更正？' : '确认删除并保留历史？',
          content: plan.mode === 'physical' ? '该记录无关联业务或审批历史，删除后无法恢复。' : plan.mode === 'discard_correction' ? '撤销本次未生效的更正，恢复原生效薪资标准，历史工资保留。' : `当前单据将从日常列表隐藏，审批与关联业务保留。${references ? '关联：' + references : '已有操作历史。'}`,
          okText: '确认删除', okType: 'danger', onOk: async () => { if (this.destroyed || this.stateKey !== key) throw new Error('记录已变化，请重新点击删除'); await deleteBusinessRecord(kind, id, plan); this.allowed = false; this.$message.success(plan.mode === 'physical' ? '已永久删除' : plan.mode === 'discard_correction' ? '草稿更正已删除，原生效标准已恢复' : '已删除，历史记录已保留'); this.$emit('deleted', { id, kind, mode: plan.mode }) }
        })
      } catch (error) { this.$message.error(error.message || '删除预览失败，请刷新重试') } finally { this.busy = false }
    }
  }
}
</script>
<style scoped>.business-record-delete{color:#cf1322}</style>
