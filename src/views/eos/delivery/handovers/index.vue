<template>
  <div class="handover-management">
    <a-card :bordered="false">
      <div class="heading"><div><h2>项目交接单管理</h2><p>销售按已签署合同填写交接资料；项目部建项目时关联交接单，后续确认与审批仍在项目空间办理。</p></div><a-button type="primary" icon="plus" @click="create">新建交接单</a-button></div>
      <a-alert class="hint" type="info" show-icon message="先保存并提交交接单，待项目部建立项目后选择同一合同下的交接单进行关联。交接单关联项目后，版本由项目空间维护。" />
      <a-table :loading="loading" :data-source="rows" row-key="id" :pagination="{ pageSize: 10 }" :scroll="{ x: 1050 }">
        <a-table-column title="交接主题" data-index="title" :width="190" />
        <a-table-column title="客户" data-index="customerName" :width="180" />
        <a-table-column title="合同" :width="240"><template slot-scope="_,r">{{ r.contractName }}<small>{{ r.contractCode }}</small></template></a-table-column>
        <a-table-column title="服务类型" :width="150"><template slot-scope="_,r">{{ r.data.serviceTypeLabel || r.data.serviceType || '—' }}</template></a-table-column>
        <a-table-column title="提交人" data-index="submitName" :width="100"><template slot-scope="v,r">{{ v || r.createByName || '—' }}</template></a-table-column>
        <a-table-column title="状态" :width="120"><template slot-scope="_,r"><a-tag :color="statusColor(r.status)">{{ statusLabel(r.status) }}</a-tag></template></a-table-column>
        <a-table-column title="关联项目" data-index="projectName" :width="180"><template slot-scope="v">{{ v || '待项目关联' }}</template></a-table-column>
        <a-table-column title="操作" fixed="right" :width="150"><template slot-scope="_,r"><a-space><a v-if="['draft','rejected','withdrawn'].includes(r.status) && !r.projectId" @click="edit(r)">修改</a><a v-if="['draft','rejected','withdrawn'].includes(r.status) && !r.projectId" @click="submit(r)">提交</a><a v-else @click="openProject(r)">查看项目</a></a-space></template></a-table-column>
      </a-table>
    </a-card>
    <a-modal :visible="visible" :title="editing?.id ? '修改项目交接单' : '新建项目交接单'" width="min(1100px,96vw)" :footer="null" :mask-closable="!saving" @cancel="visible=false">
      <a-form-model layout="vertical">
        <a-form-model-item label="已签署生效合同" required><a-select v-model="contractId" show-search option-filter-prop="children" :disabled="!!editing?.id" placeholder="选择合同，客户和合同信息自动带入" @change="selectContract"><a-select-option v-for="c in options.contracts || []" :key="c.id" :value="c.id">{{ c.customerName }} · {{ c.name }} · {{ c.code }}</a-select-option></a-select></a-form-model-item>
        <a-form-model-item label="交接主题" required><a-input v-model="title" :max-length="200" placeholder="例如：成都门店人员外包交接" /></a-form-model-item>
      </a-form-model>
      <handover-editor v-if="contract" v-model="form" :project="contract" :service-types="options.serviceTypes || []" />
      <div class="footer"><a-button @click="visible=false">取消</a-button><a-button type="primary" :loading="saving" @click="save">保存草稿</a-button></div>
    </a-modal>
  </div>
</template>
<script>
import { deliveryRequest, handoverRequest } from '/src/api/eos/delivery/index.js'
import HandoverEditor from '../space/modules/HandoverEditor.vue'
import { handoverDraft } from '../space/handoverFields.js'
export default {
  name: 'ProjectHandoverManagement', components: { HandoverEditor },
  data: () => ({ rows: [], options: { contracts: [], serviceTypes: [] }, loading: false, saving: false, visible: false, editing: null, contractId: undefined, title: '', form: {} }),
  computed: { contract() { return (this.options.contracts || []).find(c => Number(c.id) === Number(this.contractId)) } },
  created() { this.load() },
  methods: {
    async load() { this.loading = true; try { const [rows, options] = await Promise.all([deliveryRequest('/handovers'), deliveryRequest('/handovers/options')]); this.rows = rows.data || []; this.options = options.data || this.options } catch (e) { this.$message.error(e.message || '交接单加载失败') } finally { this.loading = false } },
    create() { this.editing = null; this.contractId = undefined; this.title = ''; this.form = handoverDraft({}); this.visible = true },
    edit(row) { this.editing = row; this.contractId = row.contractId; this.title = row.title; this.form = handoverDraft(row.data || {}); this.visible = true },
    selectContract(id) { const c = this.options.contracts.find(x => Number(x.id) === Number(id)); this.form = handoverDraft(c?.defaults || {}); this.title = this.title || `${c?.customerName || ''}项目交接` },
    async save() { if (!this.contractId || !this.title.trim()) return this.$message.warning('请选择合同并填写交接主题'); this.saving = true; try { await handoverRequest(`/handovers/contracts/${this.contractId}`, 'post', { id: this.editing?.id, revision: this.editing?.revision, title: this.title.trim(), data: this.form }); this.$message.success('交接草稿已保存'); this.visible = false; await this.load() } catch (e) { this.$message.error(e.message || '保存失败') } finally { this.saving = false } },
    async submit(row) { this.$antdconfirm({ title: '提交交接单？', content: '提交后项目部在建立项目时即可关联；审批和项目负责人确认将在关联项目后按原流程办理。', onOk: async () => { try { await handoverRequest(`/handovers/${row.id}/submit`, 'post', { revision: row.revision }); this.$message.success('已提交，等待项目部关联'); await this.load() } catch (e) { this.$message.error(e.message || '提交失败') } } }) },
    openProject(row) { if (row.projectId) this.$router.push(`/delivery/projects/${row.projectId}/space?tab=handover`) },
    statusLabel(s) { return ({ draft: '草稿', submitted: '待项目关联', approving: '审批中', confirmed: '已确认', rejected: '已退回', withdrawn: '已撤回' })[s] || s },
    statusColor(s) { return ({ draft: 'default', submitted: 'blue', approving: 'orange', confirmed: 'green', rejected: 'red', withdrawn: 'default' })[s] || 'default' }
  }
}
</script>
<style scoped>
.heading{display:flex;justify-content:space-between;align-items:flex-start;gap:16px;margin-bottom:16px}.heading h2{margin:0 0 6px}.heading p{margin:0;color:#7b8494}.hint{margin:12px 0 18px}.footer{display:flex;justify-content:flex-end;gap:8px;margin-top:18px}small{display:block;color:#87909e}
</style>
