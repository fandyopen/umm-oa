<template>
  <a-modal
    :visible="true" :title="handoverId ? '删除交接单及关联业务' : '删除项目'" width="min(640px, 96vw)" :mask-closable="false"
    :closable="!saving" :keyboard="!saving" :confirm-loading="saving"
    :ok-text="mode === 'physical' ? '永久删除' : '确认软删除'" ok-type="danger"
    :ok-button-props="{ props: { disabled: !ready } }" @ok="submit" @cancel="close">
    <a-spin :spinning="loading">
      <a-alert v-if="error" type="error" show-icon :message="error" />
      <template v-if="plan">
        <h3>{{ plan.name }}</h3>
        <p>{{ handoverId ? '交接单确认编号' : '项目编号' }} {{ plan.code }} · 涉及 {{ plan.tables.length }} 张表，共 {{ plan.total }} 条记录</p>
        <template v-if="handoverId">
          <a-alert
            type="warning" show-icon
            :message="'涉及这份交接单的全部 ' + plan.versions + ' 个版本和 ' + plan.projects.length + ' 个关联项目'"
            description="范围包含各项目专属的人员关联、招聘、工资、开票、回款、提成、流程与待办。保留客户、合同、员工主档和未关联的项目。"
          />
          <ul v-if="plan.projects.length" class="records">
            <li v-for="p in plan.projects" :key="p.id">{{ p.name }} · {{ p.code }}</li>
          </ul>
        </template>
        <details><summary>查看关联数据</summary><ul class="records"><li v-for="row in plan.tables" :key="row.table">{{ row.label }} · {{ row.count }} 条</li></ul></details>
        <p class="choice"><a-radio-group v-model="mode" :disabled="saving" @change="code = ''">
          <a-radio value="soft" :disabled="plan.hidden">软删除</a-radio><a-radio value="physical">物理删除</a-radio>
        </a-radio-group></p>
        <p v-if="plan.sharedPayrollItems || plan.sharedCommissionBatches">涉及 {{ plan.sharedPayrollItems }} 条共享工资明细、{{ plan.sharedCommissionBatches }} 个共享提成批次，仅处理所列项目的份额。未发放的共享工资可能退回草稿，需重新核对。</p>
        <p v-if="plan.sharedReceipts">其中 {{ plan.sharedReceipts }} 笔回款由多个项目共用，将保留资金流水并移除所列项目的分摊。</p>
        <template v-if="mode === 'physical'">
          <a-alert type="error" show-icon message="预览范围内的数据将永久删除，包括已发工资、已开票和回款记录。没有自动备份，无法撤销。" />
        </template>
        <a-alert v-else type="info" show-icon message="预览范围内的数据将从列表、待办和统计中隐藏，可在业务数据清理的清理记录中恢复。" />
        <label v-if="handoverId || mode === 'physical'" class="confirm-code">
          输入{{ handoverId ? '交接单确认编号' : '项目编号' }} {{ plan.code }} 确认{{ mode === 'physical' ? '永久删除' : '软删除' }}
          <a-input v-model="code" :disabled="saving" autocomplete="off" />
        </label>
      </template>
      <a-button v-if="error && !plan" :loading="loading" @click="load">重新预览</a-button>
    </a-spin>
  </a-modal>
</template>
<script>
import { previewProjectDeletion, executeProjectDeletion, previewHandoverDeletion, executeHandoverDeletion } from '/src/api/system/businessCleanup.js'
export default {
  name: 'ProjectDeletionDialog',
  props: { projectId: { type: [String, Number], default: null }, handoverId: { type: [String, Number], default: null } },
  data: () => ({ plan: null, loading: false, saving: false, mode: 'soft', code: '', error: '' }),
  computed: {
    ready() {
      if (!this.plan || this.loading || this.saving || (this.plan.hidden && this.mode === 'soft')) return false
      return (this.mode === 'soft' && !this.handoverId) || this.code === this.plan.code
    }
  },
  mounted() { this.load() },
  methods: {
    async load() {
      this.loading = true
      this.error = ''
      this.code = ''
      try {
        this.plan = (await (this.handoverId ? previewHandoverDeletion(this.handoverId) : previewProjectDeletion(this.projectId))).data
        this.mode = this.plan.hidden ? 'physical' : 'soft'
      } catch (e) { this.error = e.message || '无法读取删除范围' }
      finally { this.loading = false }
    },
    close() { if (!this.saving) this.$emit('close') },
    async submit() {
      if (!this.ready) return
      this.saving = true
      try {
        const execute = this.handoverId ? executeHandoverDeletion : executeProjectDeletion
        await execute(this.handoverId || this.projectId, { mode: this.mode, code: this.code, signature: this.plan.signature })
        this.$message.success((this.handoverId ? '交接单' : '项目') + (this.mode === 'soft' ? '及关联业务已隐藏' : '及专属业务已永久删除'))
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
