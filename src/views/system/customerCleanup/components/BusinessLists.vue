<template>
  <div class="business-cleanup">
    <div class="directory-filters"><a-input-search v-model="pageSearch" placeholder="搜索业务列表，如工资、回款、人才" allow-clear /><a-checkbox v-model="hasDataOnly">仅有数据</a-checkbox><a-button icon="reload" :loading="catalogLoading" @click="reload">刷新目录</a-button></div>
    <div class="cleanup-layout">
      <aside class="business-directory"><div v-for="group in groups" :key="group.name"><h4>{{ group.name }}</h4><button v-for="page in group.pages" :key="page.key" :class="{ active: page.key === activeKey }" @click="selectPage(page)"><span>{{ title(page) }}</span><a-tag v-if="page.summary">汇总</a-tag><small v-else>{{ page.count || 0 }}<span v-if="page.deletedCount"> / 已删除 {{ page.deletedCount }}</span></small></button></div><a-empty v-if="!groups.length && !catalogLoading" description="没有匹配的业务列表" /></aside>
      <section class="business-records">
        <template v-if="active">
          <div class="list-heading"><div><h3>{{ directoryActive.group }} / {{ title(directoryActive) }}</h3><p v-if="!directoryActive.summary">选择记录后先预览影响范围，再确认删除方式。删除无需填写原因。</p></div><a v-if="active.route" @click="$router.push(active.route)">打开业务页面</a></div>
          <template v-if="directoryActive.summary"><a-alert type="info" show-icon message="此页面是汇总视图，没有独立结果数据。切换下方页签可查看和清理对应来源，汇总入口会一直保留。" /><a-tabs class="source-tabs" :active-key="sourceKey" :animated="false" @change="selectSource"><a-tab-pane v-for="source in summarySources" :key="source.key" :tab="title(source)" :disabled="busy || previewLoading || !!confirmation" /></a-tabs><p v-if="!summarySources.length">请从左侧选择客户、合同、项目、工资或财务记录。</p></template>
          <template v-if="!active.summary">
            <p v-if="directoryActive.summary" class="hint">当前来源：{{ active.group }} / {{ title(active) }}。清理仅针对当前页签，切换页签会清空筛选和勾选。</p>
            <div class="record-filters"><a-input-search v-model="query.keyword" placeholder="姓名、手机号、编号、客户、合同或项目" allow-clear @search="search" /><a-select v-model="query.state" @change="search"><a-select-option value="normal">正常数据</a-select-option><a-select-option value="deleted">已删除数据</a-select-option><a-select-option value="all">全部数据</a-select-option></a-select><a-button @click="reset">重置</a-button></div>
            <div class="record-actions"><a-button type="danger" :disabled="!selected.length || loading" :loading="previewLoading" @click="preview(false)">清理所选（{{ selected.length }}）</a-button><a-button :disabled="!total || loading" @click="preview(true)">清理当前筛选结果（{{ total }}）</a-button><span>全选框仅选择本页；跨页全部清理请使用“清理当前筛选结果”。</span></div>
            <a-alert v-if="query.state !== 'normal'" type="info" class="notice" show-icon message="软删除仍保留原数据和唯一标识。需要恢复时，在清理记录中恢复整次范围；恢复不会重新发起审批或业务办理。" />
            <a-table :columns="columns" :data-source="rows" row-key="id" size="small" :loading="loading" :pagination="pagination" :scroll="{ x: 'max-content' }" :row-selection="{ selectedRowKeys: selected, onChange: selectRows }" @change="changePage"><template slot="value" slot-scope="value"><span>{{ display(value) }}</span></template><template slot="deleted" slot-scope="value"><a-tag :color="value ? 'orange' : 'green'">{{ value ? '已删除' : '正常' }}</a-tag></template><template slot="actions" slot-scope="_, row"><a @click="previewRow(row)">预览关联 / 清理</a></template></a-table>
            <a-collapse class="notice"><a-collapse-panel key="source" header="查看数据来源"><p>主数据表：{{ active.table }}</p><a v-if="canRawTables" @click="$router.push({ path: '/system/dataTables', query: { pageKey: active.key, table: active.table } })">进入数据表管理查看结构与原始记录</a><p v-for="source in active.sources || []" :key="source.table">{{ source.label }} · {{ source.role }} · {{ source.note }}</p></a-collapse-panel></a-collapse>
          </template>
        </template><a-empty v-else description="请从左侧选择要清理的业务列表" />
      </section>
    </div>
    <a-modal :visible="!!confirmation" title="确认业务数据清理" width="min(850px, 96vw)" :mask-closable="false" :closable="!busy" :keyboard="!busy" @cancel="confirmation = null">
      <template v-if="confirmation"><a-alert type="warning" show-icon :message="confirmation.group + ' / ' + confirmation.title" /><p>已选业务记录 <b>{{ confirmation.rootCount }}</b> 条，连同明细及关联涉及 <b>{{ confirmation.total }}</b> 条。</p><a-radio-group v-model="mode" :disabled="busy"><a-radio value="auto">自动处理：独立记录物理删除，有关联则软删除</a-radio><a-radio value="cascade" :disabled="!confirmation.canCascade">清理关联并彻底删除</a-radio></a-radio-group><p class="hint">{{ mode === 'auto' ? '根记录中可物理删除 ' + confirmation.physicalCount + ' 条、需要保留关系软删除 ' + confirmation.softCount + ' 条。其关联明细一并处理，完整范围如下。' : '按下列顺序物理删除所选记录与关联数据。共享关联可能同时影响其他业务，请核对后确认。' }}</p><a-table :columns="impactColumns" :data-source="confirmation.tables" row-key="table" size="small" :pagination="false" :scroll="{ y: 300 }" /><a-alert v-if="confirmation.cycle" class="notice" type="info" message="关联中存在循环引用，支持软删除保留关系，不提供强制物理删除。" /><a-alert v-for="block in confirmation.blocks" :key="block" class="notice" type="error" :message="block" /><p class="hint">{{ confirmation.note }}</p><p>执行前自动保存清理快照，并记录操作人、时间和实际结果。</p></template>
      <template slot="footer"><a-button :disabled="busy" @click="confirmation = null">取消</a-button><a-button type="danger" :loading="busy" :disabled="!confirmation || !!confirmation.blocks.length" @click="execute">{{ mode === 'cascade' ? '确认彻底删除' : '确认清理' }}</a-button></template>
    </a-modal>
  </div>
</template>
<script>
import { cleanupPages, cleanupRows, previewBusinessCleanup, executeBusinessCleanup } from '/src/api/system/businessCleanup.js'
export default {
  name: 'BusinessCleanupLists',
  data: () => ({ pages: [], pageSearch: '', hasDataOnly: false, activeKey: '', sourceKey: '', query: { keyword: '', state: 'normal', page: 1, size: 20 }, rows: [], fieldColumns: [], total: 0, selected: [], selectedRows: [], catalogLoading: false, loading: false, previewLoading: false, busy: false, confirmation: null, requestBody: null, mode: 'auto', requestVersion: 0 }),
  computed: {
    directoryActive() { return this.pages.find(p => p.key === this.activeKey) },
    active() { return this.directoryActive?.summary ? this.summarySources.find(p => p.key === this.sourceKey) || this.directoryActive : this.directoryActive },
    groups() { const groups = new Map(); const text = this.pageSearch.trim().toLowerCase(); for (const p of this.pages) { if (text && !(p.group + p.title + (p.currentTitle || '')).toLowerCase().includes(text)) continue; if (this.hasDataOnly && (p.summary || (!p.count && !p.deletedCount))) continue; if (!groups.has(p.group)) groups.set(p.group, []); groups.get(p.group).push(p) } const order = ['客户与合同管理','人事管理','招聘管理','项目管理','财务与回款管理']; return [...groups].map(([name, pages]) => ({ name, pages })).sort((a,b) => order.indexOf(a.name) - order.indexOf(b.name)) },
    columns() { return [...this.fieldColumns.map(c => ({ title: c.label, dataIndex: 'values.' + c.key, key: c.key, width: c.key.includes('name') ? 170 : 130, scopedSlots: { customRender: 'value' } })), { title: '清理状态', dataIndex: 'deleted', width: 100, scopedSlots: { customRender: 'deleted' } }, { title: '操作', key: 'actions', width: 150, scopedSlots: { customRender: 'actions' } }] },
    impactColumns() { return [{ title: '清理内容', dataIndex: 'label' }, { title: '记录数', dataIndex: 'count', width: 100 }, { title: '数据来源', dataIndex: 'table', width: 260 }] },
    pagination() { return { current: this.query.page, pageSize: this.query.size, total: this.total, showSizeChanger: true, showTotal: n => '共 ' + n + ' 条' } },
    summarySources() { const sources = new Set([this.directoryActive?.table, ...(this.directoryActive?.sources || []).map(s => s.table)]); return this.pages.filter(p => !p.summary && sources.has(p.table)) },
    canRawTables() { const p = this.$store.getters.permissions || []; return p.includes('*:*:*') || p.includes('system:dataTable:list') }
  },
  mounted() { this.reload() },
  beforeDestroy() { this.requestVersion++ },
  methods: {
    title(p) { if (p.currentTitle && ['customers','contracts','opportunities','delivery-projects','jobs','talents','applications','finance-invoice','finance-receipt','finance-refund','finance-cost','finance-adjustment','finance-statements','finance-collections','employees','hr-changes','attendance','payroll','finance-payroll','commission','project-cost-estimates'].includes(p.key)) return p.currentTitle.split(' / ').pop(); return p.title },
    display(v) { return v == null || v === '' ? '—' : String(v).replace(/T(?=\d{2}:)/, ' ') },
    error(e) { this.$message.error(e.message || '清理操作失败，请重新预览') },
    async reload() {
      this.catalogLoading = true
      try {
        this.pages = (await cleanupPages()).data || []
        if (!this.directoryActive) this.activeKey = this.pages.find(p => p.key === 'customers')?.key || this.pages[0]?.key || ''
        if (this.directoryActive?.summary && !this.summarySources.some(p => p.key === this.sourceKey)) this.sourceKey = this.summarySources[0]?.key || ''
        if (this.active && !this.active.summary) await this.load()
      } catch (e) { this.error(e) } finally { this.catalogLoading = false }
    },
    resetList() {
      this.query = { keyword: '', state: 'normal', page: 1, size: 20 }
      this.rows = []; this.fieldColumns = []; this.selected = []; this.selectedRows = []; this.total = 0
      this.requestVersion++; this.loading = false
      this.requestBody = null
    },
    selectPage(p) {
      if (this.busy || this.previewLoading || this.confirmation) return
      this.activeKey = p.key
      this.sourceKey = p.summary ? this.summarySources[0]?.key || '' : ''
      this.resetList()
      if (this.active && !this.active.summary) return this.load()
    },
    selectSource(key) {
      if (this.busy || this.previewLoading || this.confirmation || key === this.sourceKey || !this.directoryActive?.summary || !this.summarySources.some(p => p.key === key)) return
      this.sourceKey = key
      this.resetList()
      return this.load()
    },
    async load() {
      const key = this.active?.key
      if (!key || this.active.summary) return
      const token = ++this.requestVersion
      this.loading = true; this.selected = []; this.selectedRows = []
      try {
        const { data } = await cleanupRows(key, { ...this.query })
        if (token !== this.requestVersion) return
        this.rows = data.rows; this.fieldColumns = data.columns; this.total = data.total
      } catch (e) { if (token === this.requestVersion) { this.rows = []; this.total = 0; this.error(e) } }
      finally { if (token === this.requestVersion) this.loading = false }
    },
    search() { this.query.page = 1; this.load() },
    reset() { this.query = { keyword: '', state: 'normal', page: 1, size: 20 }; this.load() },
    changePage(p) { this.query.page = p.current; this.query.size = p.pageSize; this.load() },
    selectRows(keys, rows) { this.selected = keys; this.selectedRows = rows },
    previewRow(row) { this.preview(false, [row]) },
    async preview(allFiltered, records = this.selectedRows) { if (this.previewLoading || this.busy || !this.active || this.active.summary) return; const key = this.active.key; this.previewLoading = true; try { const body = allFiltered ? { allFiltered: true, query: { keyword: this.query.keyword, state: this.query.state } } : { records: records.map(r => ({ id: r.id, version: r.version })) }; const { data } = await previewBusinessCleanup(key, body); if (key !== this.active?.key) return; this.requestBody = body; this.confirmation = { ...data, key, group: this.active.group, title: this.title(this.active) }; this.mode = this.query.state === 'deleted' && data.canCascade ? 'cascade' : 'auto' } catch (e) { this.error(e) } finally { this.previewLoading = false } },
    async execute() { if (this.busy || !this.confirmation) return; this.busy = true; try { const { data } = await executeBusinessCleanup(this.confirmation.key, { ...this.requestBody, signature: this.confirmation.signature, mode: this.mode }); this.$message.success(`清理完成：物理删除 ${data.physicalDeleted} 条，软删除 ${data.softDeleted} 条`); this.confirmation = null; this.query.page = 1; await this.reload(); this.$emit('changed') } catch (e) { this.confirmation = null; this.error(e) } finally { this.busy = false } }
  }
}
</script>
<style scoped>
.directory-filters,.record-filters,.record-actions,.list-heading { display:flex; align-items:center; gap:12px; flex-wrap:wrap; margin-bottom:16px; }.directory-filters .ant-input-search { width:350px; }.record-filters .ant-input-search { width:330px; }.record-filters .ant-select { width:150px; }.cleanup-layout { display:grid; grid-template-columns:255px minmax(0,1fr); gap:20px; }.business-directory { max-height:72vh; overflow:auto; border-right:1px solid #edf0f4; padding-right:12px; }.business-directory h4 { color:#758294; margin:16px 0 8px; }.business-directory button { width:100%; background:#fff; border:0; text-align:left; cursor:pointer; padding:10px; border-radius:5px; }.business-directory button.active { color:var(--umm-primary,#0eb3a2); background:#eaf7f5; }.business-directory button:hover { background:#f4f8fa; }.business-directory small { display:block; color:#8c96a2; margin-top:4px; }.business-records { min-width:0; }.list-heading { justify-content:space-between; align-items:flex-start; }.list-heading p,.hint,.record-actions span { color:#8590a2; font-size:12px; line-height:1.8; }.record-actions span { max-width:430px; }.notice { margin:14px 0; }.source-tabs { margin-top:16px; }@media(max-width:900px) { .cleanup-layout { grid-template-columns:1fr; }.business-directory { max-height:260px; border-bottom:1px solid #edf0f4; border-right:0; }.record-filters>* { max-width:100%; } }
</style>
