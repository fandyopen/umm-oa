<template>
  <div><div class="history-toolbar"><a-select v-model="kind" style="width:190px"><a-select-option value="all">全部清理记录</a-select-option><a-select-option value="business">按业务列表清理</a-select-option><a-select-option value="customer">按客户整链清理</a-select-option></a-select><a-button icon="reload" :loading="loading" @click="load">刷新记录</a-button></div>
    <a-table :columns="columns" :data-source="visibleRows" row-key="rowKey" :loading="loading" :pagination="{ pageSize: 20 }" :scroll="{ x: 'max-content' }"><template slot="time" slot-scope="value">{{ String(value || '').replace('T',' ').slice(0,19) }}</template><template slot="actions" slot-scope="_, row"><div class="history-actions"><a @click="detail = row">查看结果</a><a v-if="row.kind==='customer' || row.backup_name" @click="download(row)">下载清理前快照</a><a-popconfirm v-if="row.kind === 'business' && Number(row.restorable_count) > 0" title="恢复本次清理中仍保留的全部软删除记录？" @confirm="restore(row)"><a>恢复软删除（{{ row.restorable_count }}）</a></a-popconfirm><a v-if="row.page_key==='project-tree' && Number(row.restorable_count)>0" @click="deletingProject=row.result.projectId">永久删除</a><a v-if="row.page_key==='handover-tree' && Number(row.restorable_count)>0" @click="deletingHandover=row.result.handoverId">永久删除</a></div></template></a-table>
    <project-deletion-dialog v-if="deletingHandover" :handover-id="deletingHandover" @close="deletingHandover=null" @done="deletingHandover=null;load()" />
    <project-deletion-dialog v-if="deletingProject" :project-id="deletingProject" @close="deletingProject=null" @done="deletingProject=null;load()" />
    <a-modal :visible="!!detail" title="清理结果" :footer="null" width="min(800px, 96vw)" @cancel="detail = null"><template v-if="detail"><p>{{ detail.scope }} · {{ detail.operator_name }} · {{ detail.create_time }}</p><p>{{ detail.description }}</p><a-table :columns="resultColumns" :data-source="detail.result.tables || detail.result.deleted || []" row-key="table" :pagination="false" size="small" /></template></a-modal>
  </div>
</template>
<script>
import ProjectDeletionDialog from '/src/views/eos/delivery/components/ProjectDeletionDialog.vue'
import { saveAs } from 'file-saver'
import { businessCleanupHistory, restoreBusinessCleanup, downloadBusinessCleanup } from '/src/api/system/businessCleanup.js'
import { listCustomerCleanups, downloadCustomerCleanupBackup } from '/src/api/system/customerCleanup.js'
export default {
  name: 'BusinessCleanupHistory', components: { ProjectDeletionDialog }, data: () => ({ deletingHandover: null, deletingProject: null, rows: [], loading: false, kind: 'all', detail: null }),
  computed: {
    visibleRows() { return this.rows.filter(r => this.kind === 'all' || r.kind === this.kind) },
    columns() { return [{ title: '清理范围', dataIndex: 'scope', width: 260 }, { title: '结果', dataIndex: 'description', width: 280 }, { title: '操作人', dataIndex: 'operator_name', width: 130 }, { title: '操作时间', dataIndex: 'create_time', width: 180, scopedSlots: { customRender: 'time' } }, { title: '操作', key: 'actions', width: 330, scopedSlots: { customRender: 'actions' } }] },
    resultColumns() { return [{ title: '内容', dataIndex: 'label' }, { title: '数据来源', dataIndex: 'table' }, { title: '数量', dataIndex: 'count', width: 100 }] }
  },
  mounted() { this.load() },
  methods: {
    async load() { this.loading = true; try { const responses = await Promise.all([businessCleanupHistory(), listCustomerCleanups()]); this.rows = responses.flatMap((r, i) => (r.data || []).map(row => { let result = {}; try { result = JSON.parse(row.result_json || '{}') } catch (e) {} return { ...row, rowKey: (i ? 'customer:' : 'business:') + row.id, kind: i ? 'customer' : 'business', scope: i ? '客户整链：' + row.customer_name : row.page_title, result, description: i ? (row.operation === 'delete' ? '客户档案已彻底删除' : '关联数据物理删除 ' + (result.deletedCount || 0) + ' 条') : `物理删除 ${result.physicalDeleted || 0} 条，软删除 ${result.softDeleted || 0} 条` } })).sort((a, b) => String(b.create_time).localeCompare(String(a.create_time))) } catch (e) { this.$message.error(e.message || '清理记录加载失败') } finally { this.loading = false } },
    async download(row) { try { const blob = await (row.kind === 'customer' ? downloadCustomerCleanupBackup(row.id) : downloadBusinessCleanup(row.id)); if (blob.type?.includes('json')) throw new Error(JSON.parse(await blob.text()).msg || '下载失败'); saveAs(blob, '业务清理快照-' + row.id + '.zip') } catch (e) { this.$message.error(e.message) } },
    async restore(row) { try { const { data } = await restoreBusinessCleanup(row.id); this.$message.success('已恢复 ' + data.restored + ' 条记录'); await this.load(); this.$emit('changed') } catch (e) { this.$message.error(e.message || '恢复失败') } }
  }
}
</script>
<style scoped>.history-toolbar,.history-actions { display:flex; gap:14px; align-items:center; flex-wrap:wrap; }.history-toolbar { margin-bottom:18px; }</style>
