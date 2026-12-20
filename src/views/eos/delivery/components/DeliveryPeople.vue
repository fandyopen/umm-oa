<template>
  <div class="delivery-people">
    <div class="people-filters">
      <a-input-search v-model="keyword" allow-clear placeholder="姓名 / 手机号 / 员工编号" @search="load" />
      <a-select v-model="idle" @change="load"><a-select-option value="">全部交付人员</a-select-option><a-select-option value="1">暂无进行中项目及职位</a-select-option></a-select>
      <a-button icon="reload" :loading="loading" @click="load">刷新负荷</a-button>
    </div>
    <p class="muted">主负责、协作、保证期与未关联项目的在招职位均计入负荷。暂无进行中任务仅代表系统记录，没有能力排名。</p>
    <a-table :columns="columns" :data-source="rows" :loading="loading" row-key="id" :pagination="pagination" :row-selection="selectable ? selection : undefined" @change="pageChanged">
      <template slot="person" slot-scope="_, row"><strong>{{ row.name }}</strong><small>{{ row.employeeNo }} · {{ row.deptName || '未分部门' }}</small><small>{{ row.phone || '—' }}</small></template>
      <template slot="projects" slot-scope="_, row"><span>主负责 {{ row.mainProjects }} / 协作 {{ row.collaborationProjects }}</span><small>其中保证期项目 {{ row.guaranteeProjects }}</small></template>
      <template slot="jobs" slot-scope="_, row"><span>{{ row.jobCount }} 个职位 · 剩余需求 {{ row.vacancies }} 人</span><small v-if="row.unlinkedJobCount">含 {{ row.unlinkedJobCount }} 个尚未关联项目的职位</small></template>
      <template slot="availability" slot-scope="_, row"><a-tag :color="row.idle ? 'green' : 'blue'">{{ row.idle ? '暂无进行中任务' : '有交付任务' }}</a-tag><small>推进中人选 {{ row.activeCandidates }} · 保证期 {{ row.guaranteeCount }}</small></template>
      <template v-if="!selectable" slot="action" slot-scope="_, row"><a v-if="canAssign" @click="$emit('assign', row)">分配项目</a></template>
      <template slot="expandedRowRender" slot-scope="row">
        <div v-if="row.projects.length" class="workloads"><div v-for="(project, index) in row.projects" :key="project.id || index" class="workload"><div class="workload-heading"><a v-if="project.visible" @click="$emit('open-project', project.id)">{{ project.name }}</a><span v-else>{{ project.name }}</span><a-tag>{{ project.role }}</a-tag><a-tag :color="statusInfo(project.status).color">{{ statusInfo(project.status).label }}</a-tag><span>交付期限：{{ project.targetDate || '—' }}</span></div><small>参与职位 {{ project.jobCount }} 个 · 对应需求 {{ project.headcount }} 人 / 已入职 {{ project.hired }} 人</small><small v-if="project.jobTitles && project.jobTitles.length">参与职位：{{ project.jobTitles.join('、') }}</small></div></div>
        <p v-else class="muted">暂无进行中的关联项目{{ row.unlinkedJobCount ? '，但仍有尚未纳入项目的职位任务。' : '。' }}</p>
      </template>
    </a-table>
  </div>
</template>
<script>
import { deliveryRequest } from '/src/api/eos/delivery/index.js'
import { statusInfo } from '../shared.js'
export default {
  name: 'DeliveryPeople',
  props: { selectable: Boolean, value: { type: Number, default: undefined }, canAssign: Boolean },
  data: () => ({ rows: [], total: 0, page: 1, pageSize: 10, keyword: '', idle: '', loading: false, requestVersion: 0 }),
  computed: {
    columns() { return [{ title: '交付人员', key: 'person', scopedSlots: { customRender: 'person' } }, { title: '进行中项目', key: 'projects', scopedSlots: { customRender: 'projects' } }, { title: '职位负荷', key: 'jobs', scopedSlots: { customRender: 'jobs' } }, { title: '创建时间', dataIndex: 'createTime', key: 'createTime', width: 170, customRender: value => value ? String(value).replace('T',' ').slice(0,19) : '—' }, { title: '当前情况', key: 'availability', scopedSlots: { customRender: 'availability' } }, ...(!this.selectable && this.canAssign ? [{ title: '操作', key: 'action', width: 100, scopedSlots: { customRender: 'action' } }] : [])] },
    pagination() { return { current: this.page, pageSize: this.pageSize, total: this.total, showSizeChanger: true, showTotal: total => `共 ${total} 人` } },
    selection() { return { type: 'radio', selectedRowKeys: this.value ? [this.value] : [], onChange: keys => this.$emit('input', keys[0]) } }
  },
  methods: {
    statusInfo,
    async load(reset = true) { if (reset) this.page = 1; const version = ++this.requestVersion; this.loading = true; try { const response = await deliveryRequest('/people', { pageNum: this.page, pageSize: this.pageSize, keyword: this.keyword, idle: this.idle }); if (version === this.requestVersion) { this.rows = response.rows || []; this.total = response.total || 0; this.$emit('loaded', this.rows) } } catch (error) { if (version === this.requestVersion) this.$message.error(error.message || '人员负荷加载失败') } finally { if (version === this.requestVersion) this.loading = false } },
    pageChanged(page) { this.page = page.current; this.pageSize = page.pageSize; this.load(false) }
  },
  created() { this.load() }
}
</script>
<style scoped>
.people-filters { display: flex; flex-wrap: wrap; gap: 12px; margin-bottom: 12px; }
.people-filters .ant-input-search { width: 270px; max-width: 100%; }
.people-filters .ant-select { width: 240px; }
.muted, small { color: #8590a2; line-height: 1.7; }
small { display: block; }
.workloads { display: grid; gap: 10px; }
.workload { border-bottom: 1px solid #edf0f4; padding: 6px 0 10px; }
.workload-heading { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.delivery-people ::v-deep .ant-table-tbody > tr > td { overflow-wrap: anywhere; }
</style>
