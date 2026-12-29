<template>
  <section class="events">
    <div class="event-heading">
      <div class="summary">
        <h2>事件节点</h2>
        <span v-if="rows.length">{{ tree.length }} 个主节点 · 共 {{ rows.length }} 个节点</span>
        <span v-else><a-icon type="apartment" /> 结构树</span>
        <span v-if="!canManage" class="readonly"><a-icon type="lock" /> 只读</span>
      </div>
      <div v-if="rows.length" class="completion">
        <span>已完成 {{ done }} / {{ rows.length }}</span>
        <a-progress :percent="Math.round(done * 100 / rows.length)" :show-info="false" :stroke-width="6" stroke-color="#0ba38f" />
      </div>
      <a-radio-group v-if="rows.length" v-model="view" button-style="solid" aria-label="事件展示方式">
        <a-radio-button value="tree"><a-icon type="apartment" /> 结构树</a-radio-button>
        <a-radio-button value="list"><a-icon type="unordered-list" /> 明细列表</a-radio-button>
      </a-radio-group>
      <a-button v-if="canManage && rows.length" type="primary" icon="plus" :disabled="busy" @click="open()">新增节点</a-button>
    </div>
    <div v-if="rows.length" class="tools">
      <div class="statuses" role="group" aria-label="按状态筛选事件">
        <button
          v-for="item in filters"
          :key="item.value || 'all'"
          type="button"
          :aria-pressed="String(status === item.value)"
          @click="status = item.value; collapsed = []"
        >{{ item.label }} <b>{{ item.count }}</b></button>
      </div>
      <a-input-search v-model="keyword" allow-clear placeholder="搜索节点名称或说明" @change="collapsed = []" />
      <a-select v-model="type" allow-clear placeholder="全部类型" @change="collapsed = []">
        <a-select-option v-for="name in types" :key="name" :value="name">{{ name }}</a-select-option>
      </a-select>
      <a-button type="link" :disabled="!branches.length" @click="toggleAll">
        <a-icon :type="folded ? 'down' : 'up'" />{{ folded ? '全部展开' : '全部收起' }}
      </a-button>
    </div>
    <template v-if="visible.length || !rows.length">
      <div v-if="diagram && rows.length" class="tree-help">
        <span>点击节点查看详情{{ canManage ? '，点击「＋ 子节点」添加下级事项' : '' }}。{{ overflowing ? '左右滚动可查看其他分支。' : '' }}</span>
        <button v-if="overflowing" type="button" @click="centerTree"><a-icon type="environment" /> 回到根节点</button>
      </div>
      <div ref="canvas" class="canvas" :class="{ 'tree-canvas': diagram }" :aria-label="diagram ? '事件结构树' : '事件明细列表'" tabindex="0">
        <div ref="content" :class="{ 'tree-content': diagram }">
          <div v-if="diagram" class="project-root">
            <a-icon type="project" /> <strong>{{ projectName || '当前项目' }}</strong>
          </div>
          <event-branch
            v-if="visible.length"
            class="tree-root"
            :diagram="diagram"
            :nodes="visible"
            :collapsed="collapsed"
            :can-manage="canManage"
            @toggle="toggle"
            @inspect="inspectedId = $event.id"
            @add="open($event)"
            @edit="open(null, $event)"
            @remove="confirmDelete"
          />
          <div v-else class="welcome">
            <a-button v-if="canManage" type="primary" icon="plus" :disabled="busy" @click="open()">添加首个主节点</a-button>
            <h3 v-else>暂无事件节点</h3>
            <p v-if="canManage">先记录项目里程碑，再用「＋ 子节点」添加需求确认、人员到岗等具体事项。</p>
            <p v-else>项目成员录入事件后，会在这里按层级和时间展示。</p>
          </div>
        </div>
      </div>
    </template>
    <a-empty v-else description="没有符合条件的事件节点"><a-button @click="resetFilters">清除筛选</a-button></a-empty>
    <a-modal v-if="inspected" :visible="true" title="节点详情" :footer="null" @cancel="inspectedId = null">
      <a-descriptions :column="1" bordered size="small" class="event-details">
        <a-descriptions-item label="节点名称">{{ inspected.nodeName }}</a-descriptions-item>
        <a-descriptions-item label="上级节点">{{ parentName }}</a-descriptions-item>
        <a-descriptions-item label="事件时间">{{ inspected.eventAt }}</a-descriptions-item>
        <a-descriptions-item label="事件类型">{{ inspected.eventType }}</a-descriptions-item>
        <a-descriptions-item label="节点状态">{{ states.find(s => s.value === inspected.status)?.label }}</a-descriptions-item>
        <a-descriptions-item label="录入人">{{ inspected.creatorName || '—' }}</a-descriptions-item>
        <a-descriptions-item label="说明"><span class="remark">{{ inspected.remark || '—' }}</span></a-descriptions-item>
      </a-descriptions>
      <div v-if="canManage" class="detail-actions">
        <a-button type="danger" :disabled="!!inspected.childCount" :title="inspected.childCount ? '请先移走或删除子节点' : ''" @click="confirmDelete(inspected)">删除</a-button>
        <a-button @click="open(inspected)">新增子节点</a-button>
        <a-button type="primary" @click="open(null, inspected)">编辑节点</a-button>
      </div>
    </a-modal>
    <a-modal
      v-if="draft"
      :visible="true"
      :title="draft.id ? '编辑事件节点' : draft.parentId ? '新增子节点' : '新增事件节点'"
      :width="560"
      :mask-closable="false"
      :closable="!busy"
      :keyboard="!busy"
      :confirm-loading="busy"
      ok-text="保存"
      cancel-text="取消"
      @cancel="cancel"
      @ok="save"
    >
      <a-form-model layout="vertical" class="event-form">
        <a-form-model-item label="上级节点">
          <a-tree-select
            v-model="draft.parentId"
            :tree-data="parents"
            tree-default-expand-all
            allow-clear
            show-search
            tree-node-filter-prop="title"
            placeholder="无上级，作为主节点"
          />
        </a-form-model-item>
        <a-form-model-item label="节点名称" required>
          <a-input v-model.trim="draft.nodeName" :max-length="120" placeholder="例如 客户确认人员名单" />
        </a-form-model-item>
        <div class="fields">
          <a-form-model-item label="事件时间" required>
            <a-date-picker
              v-model="draft.eventAt"
              :show-time="{ format: 'HH:mm' }"
              format="YYYY-MM-DD HH:mm"
              value-format="YYYY-MM-DD HH:mm"
              placeholder="选择日期和时间"
              style="width: 100%"
            />
          </a-form-model-item>
          <a-form-model-item label="事件类型" required>
            <a-auto-complete v-model="draft.eventType" :data-source="suggestions" placeholder="选择或输入类型">
              <a-input :max-length="32" />
            </a-auto-complete>
          </a-form-model-item>
        </div>
        <a-form-model-item label="节点状态" required>
          <a-radio-group v-model="draft.status">
            <a-radio v-for="item in states" :key="item.value" :value="item.value">{{ item.label }}</a-radio>
          </a-radio-group>
        </a-form-model-item>
        <a-form-model-item label="说明">
          <a-textarea v-model.trim="draft.remark" :max-length="1000" :rows="3" placeholder="可记录处理结果、注意事项等（选填）" />
        </a-form-model-item>
      </a-form-model>
    </a-modal>
    <a-modal v-if="removing" :visible="true" title="删除事件节点" ok-type="danger" ok-text="删除" cancel-text="取消" :confirm-loading="busy" :mask-closable="false" @ok="remove" @cancel="cancel">
      <p>确定删除「{{ removing.nodeName }}」吗？删除后无法恢复。</p>
    </a-modal>
  </section>
</template>

<script>
import { workforceRequest } from '/src/api/eos/delivery/index.js'
import EventBranch from './EventBranch.vue'
import { eventTree, parentOptions, filterEvents, eventIcons, states } from './projectEvents.js'

export default {
  name: 'ProjectEventNodes',
  components: { EventBranch },
  props: {
    projectId: { type: [String, Number], required: true },
    projectName: { type: String, default: '' },
    rows: { type: Array, required: true },
    canManage: Boolean
  },
  data: () => ({
    states, status: '', type: undefined, keyword: '', collapsed: [], draft: null, removing: null, busy: false,
    view: 'tree', inspectedId: null, overflowing: false
  }),
  computed: {
    diagram() { return this.view === 'tree' },
    inspected() {
      if (this.inspectedId == null) return null
      const node = this.rows.find(row => row.id === this.inspectedId)
      return node && { ...node, childCount: this.rows.filter(row => String(row.parentId) === String(node.id)).length }
    },
    parentName() {
      const parent = this.rows.find(row => String(row.id) === String(this.inspected?.parentId))
      return parent?.nodeName || this.projectName || '当前项目'
    },
    tree() { return eventTree(this.rows) },
    visible() { return filterEvents(this.tree, this) },
    parents() { return parentOptions(this.tree, this.draft?.id) },
    types() { return [...new Set(this.rows.map(row => row.eventType))] },
    suggestions() { return [...new Set([...Object.keys(eventIcons), ...this.types])] },
    done() { return this.rows.filter(row => row.status === 'done').length },
    filters() {
      return [{ value: '', label: '全部', count: this.rows.length }, ...states.map(item => ({
        ...item, count: this.rows.filter(row => row.status === item.value).length
      }))]
    },
    branches() {
      const ids = []
      const visit = nodes => nodes.forEach(node => {
        if (node.children.length) { ids.push(node.id); visit(node.children) }
      })
      visit(this.visible)
      return ids
    },
    folded() { return this.branches.length > 0 && this.branches.every(id => this.collapsed.includes(id)) }
  },
  watch: {
    rows(rows) { if (!rows.length) this.view = 'tree' },
    diagram() { this.$nextTick(this.centerTree) },
    visible() { this.$nextTick(this.observeTree) }
  },
  mounted() {
    if (typeof ResizeObserver !== 'undefined') this.treeObserver = new ResizeObserver(this.measureTree)
    this.observeTree()
  },
  beforeDestroy() { this.treeObserver?.disconnect() },
  methods: {
    observeTree() {
      this.treeObserver?.disconnect()
      const { canvas, content } = this.$refs
      if (!canvas) return
      this.treeObserver?.observe(canvas)
      this.treeObserver?.observe(content)
      this.centerTree()
    },
    measureTree() {
      const { canvas } = this.$refs
      this.overflowing = !!canvas && this.diagram && canvas.scrollWidth > canvas.clientWidth
    },
    centerTree() {
      this.measureTree()
      const { canvas } = this.$refs
      if (canvas) canvas.scrollLeft = this.overflowing ? (canvas.scrollWidth - canvas.clientWidth) / 2 : 0
    },
    toggle(id) {
      this.collapsed = this.collapsed.includes(id) ? this.collapsed.filter(key => key !== id) : [...this.collapsed, id]
    },
    toggleAll() {
      this.collapsed = this.folded ? [] : this.branches
      this.$nextTick(this.centerTree)
    },
    resetFilters() { this.keyword = ''; this.type = undefined; this.status = ''; this.collapsed = [] },
    open(parent, row) {
      if (!this.canManage || this.busy) return
      this.inspectedId = null
      const parentId = row ? row.parentId : parent?.id
      this.draft = {
        id: row?.id, revision: row?.revision, parentId: parentId ? String(parentId) : undefined,
        nodeName: row?.nodeName || '', eventAt: row?.eventAt, eventType: row?.eventType || '',
        status: row?.status || 'planned', remark: row?.remark || ''
      }
    },
    cancel() { if (!this.busy) { this.draft = null; this.removing = null } },
    confirmDelete(row) {
      if (this.canManage && !this.busy && !row.childCount) {
        this.inspectedId = null
        this.removing = row
      }
    },
    save() {
      if (!this.canManage || !this.draft || this.busy) return
      const { id, ...data } = this.draft
      data.nodeName = data.nodeName.trim()
      data.eventType = (data.eventType || '').trim()
      if (!data.nodeName) return this.$message.warning('请填写节点名称')
      if (!data.eventAt) return this.$message.warning('请选择事件时间')
      if (!data.eventType) return this.$message.warning('请填写或选择事件类型')
      if (data.eventType.length > 32) return this.$message.warning('事件类型不能超过32字')
      data.parentId = data.parentId ? Number(data.parentId) : null
      return this.change(id ? '/' + id : '', id ? 'put' : 'post', data)
    },
    remove() {
      if (!this.canManage || !this.removing || this.busy) return
      const { id, revision } = this.removing
      return this.change('/' + id + '?revision=' + revision, 'delete')
    },
    async change(suffix, method, data) {
      this.busy = true
      try {
        await workforceRequest(this.projectId, '/space/events' + suffix, method, data)
        this.draft = null
        this.removing = null
        if (method !== 'delete') this.resetFilters()
        this.$emit('changed')
        this.$message.success(method === 'delete' ? '节点已删除' : '节点已保存')
      } catch (error) {
        if (!error.notified) this.$message.error(error.message || '操作失败，请重试')
      } finally { this.busy = false }
    }
  }
}
</script>

<style lang="less" scoped>
.event-heading, .summary, .tools, .statuses { display: flex; align-items: center; flex-wrap: wrap; gap: 10px; }
.event-heading { gap: 14px; margin-bottom: 16px; }
.summary { margin-right: auto; font-size: 13px; color: #64778c; }
.summary h2 { font-size: 18px; font-weight: 600; color: #23394d; margin: 0; }
.readonly { font-size: 12px; padding: 2px 8px; background: #f3f6f9; border-radius: 5px; }
.completion { display: flex; align-items: center; gap: 10px; font-size: 13px; color: #476174; }
.completion .ant-progress { width: 100px; }
.tools { border-block: 1px solid #edf1f4; padding: 12px 0; margin-bottom: 12px; }
.tools .ant-input-search { width: 216px; }
.tools .ant-select { width: 148px; }
.tools .ant-btn { padding: 0 4px; }
.statuses { gap: 4px; margin-right: auto; }
.statuses button { padding: 6px 10px; border: 0; background: transparent; border-radius: 6px; font-size: 13px; color: #52657c; cursor: pointer; }
.statuses button[aria-pressed="true"], .statuses button:hover { background: var(--umm-primary-soft, #e4f8f5); color: var(--umm-link, #007c70); }
.statuses b { margin-left: 3px; font-weight: 600; }
.canvas { overflow-x: auto; padding: 2px 2px 6px; }
.tree-help { display: flex; justify-content: space-between; flex-wrap: wrap; align-items: center; gap: 6px; margin-bottom: 10px; font-size: 13px; color: #5e7388; }
.tree-help button { padding: 0; background: none; border: 0; color: var(--umm-link, #007c70); cursor: pointer; }
.tree-canvas {
  --connector: #9bbdc7;
  background-color: #f7fafc;
  background-image: radial-gradient(#dce7ee 1px, transparent 1px);
  background-size: 18px 18px;
  border: 1px solid #e1e9f0;
  border-radius: 12px;
  padding: 0;
}
.tree-content {
  display: flex;
  flex-direction: column;
  align-items: center;
  min-width: 100%;
  width: max-content;
  padding: 24px 12px 34px;
}
.project-root {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 11px 20px;
  color: white;
  font-size: 16px;
  background: #23566a;
  box-shadow: 0 3px 8px rgba(21, 67, 88, .14);
  border-radius: 10px;
  max-width: ~"min(420px, 60vw)";
  overflow-wrap: anywhere;
}
.project-root strong { font-weight: 600; }
.welcome { position: relative; margin-top: 38px; text-align: center; width: 420px; max-width: 60vw; }
.welcome::before { content: ''; position: absolute; top: -38px; height: 38px; left: 50%; border-left: 2px solid var(--connector); }
.welcome h3 { color: #314c60; font-size: 16px; }
.welcome p { max-width: 405px; margin: 8px auto 0; color: #64788c; line-height: 1.9; }
.event-details { overflow-wrap: anywhere; }
.event-details /deep/ .ant-descriptions-item-label { width: 100px; }
.remark { white-space: pre-wrap; }
.detail-actions { display: flex; gap: 10px; flex-wrap: wrap; margin-top: 18px; }
.detail-actions .ant-btn:first-child { margin-right: auto; }
.event-form .ant-form-item { margin-bottom: 14px; }
.event-form .ant-select { width: 100%; }
.fields { display: grid; grid-template-columns: 1fr 1fr; gap: 14px; }
@media(max-width: 650px) {
  .fields { grid-template-columns: 1fr; gap: 0; }
  .completion { order: 3; width: 100%; }
  .statuses { width: 100%; }
  .statuses button { padding: 5px 6px; }
  .tools .ant-input-search { width: 100%; }
}
</style>
