<template>
  <app-shell title="我的项目" back>
    <view class="h1">我的项目</view>
    <view class="muted">查看我主负责、协作及负责职位关联的项目</view>
    <scroll-view scroll-x class="project-tabs"><view class="tab-row"><text v-for="item in buckets" :key="item.value" :class="['project-tab', { selected: bucket === item.value }]" @click="choose(item.value)">{{ item.label }}</text></view></scroll-view>
    <view class="project-search"><input v-model="keyword" class="keyword" placeholder="项目、客户或合同名称" @confirm="search" /><button class="secondary" @click="search">搜索</button></view>
    <view v-if="error" class="error" @click="load">{{ error }} · 点击重试</view>
    <view v-for="project in rows" :key="project.id" class="card" @click="$go('project', { id: project.id })">
      <view class="row"><text class="h3">{{ project.name }}</text><text class="tag">{{ statusInfo(project.status).label }}</text></view>
      <view class="muted">{{ project.customerName }} · {{ roles[project.myRole] }}</view>
      <view class="muted">交付期限：<text :class="{ late: project.overdue }">{{ project.targetDate }}{{ project.overdue ? '（逾期）' : '' }}</text></view>
      <view class="progress-row"><text>需求 {{ project.headcount }} 人</text><text>已入职 {{ project.hired }} 人</text><text>保证期通过 {{ project.guaranteed }} 人</text></view>
      <view class="muted">最近跟进：{{ formatTime(project.lastFollowupTime) }}</view>
      <view v-if="project.workflowStatus === 'running'" class="notice">项目操作审批中，审批完成后生效</view>
      <button class="btn project-open" @click.stop="$go('project', { id: project.id })">{{ canAccept(project) ? '去接单' : '查看项目与下一步' }}</button>
    </view>
    <view v-if="!rows.length" class="card empty">{{ loading ? '正在加载…' : error ? '加载失败' : '当前分类暂无参与的项目' }}</view>
    <view class="pagination"><button class="secondary" :disabled="page === 1 || loading" @click="changePage(-1)">上一页</button><text>{{ page }} / {{ pages }}</text><button class="secondary" :disabled="page >= pages || loading" @click="changePage(1)">下一页</button></view>
  </app-shell>
</template>
<script>
import { requireModule, request, state } from '../../services/runtime'
import { pageRows } from '../../services/catalog'
import { projectBuckets, projectRoles, statusInfo, formatTime, canProjectAction } from '../../services/projects'
export default {
  data: () => ({ state, rows: [], page: 1, total: 0, keyword: '', bucket: '', loading: false, error: '', version: 0, buckets: projectBuckets, roles: projectRoles }),
  computed: { pages() { return Math.max(1, Math.ceil(this.total / 20)) } },
  onShow() { this.load() },
  onUnload() { this.version++ },
  methods: {
    statusInfo, formatTime,
    canAccept(row) { return canProjectAction(row, 'accept') },
    choose(value) { this.bucket = value; this.search() },
    search() { this.page = 1; this.load() },
    changePage(change) { this.page += change; this.load() },
    async load() {
      const version = ++this.version
      this.loading = true; this.error = ''; this.rows = []
      try {
        await requireModule('myProjects')
        const result = pageRows(await request('/project/delivery/my-projects', 'GET', { bucket: this.bucket, keyword: this.keyword, pageNum: this.page, pageSize: 20 }))
        if (version !== this.version) return
        this.rows = result.rows; this.total = result.total
      } catch (error) { if (version === this.version) this.error = error.message }
      finally { if (version === this.version) this.loading = false }
    }
  }
}
</script>
<style scoped>
.project-tabs { margin: 18px 0; white-space: nowrap; }
.tab-row { display: inline-flex; gap: 8px; min-width: 100%; }
.project-tab { display: inline-block; flex-shrink: 0; white-space: nowrap; padding: 9px 14px; border-radius: 20px; background: white; color: #617487; }
.selected { background: var(--primary); color: white; }
.project-search { display: flex; align-items: center; gap: 8px; margin-bottom: 16px; }
.keyword { flex: 1; min-width: 0; height: 44px; border: 1px solid #e0eaed; border-radius: 12px; background: white; padding: 0 12px; }
.tag { flex-shrink: 0; white-space: nowrap; }
.progress-row { display: flex; flex-wrap: wrap; gap: 12px; margin: 12px 0; }
.project-open { margin-top: 14px; width: 100%; }
.late { color: #d64c4c; }
</style>
