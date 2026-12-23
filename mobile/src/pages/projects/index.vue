<template>
  <app-shell title="我的项目" back>
    <view class="h1">我的项目</view>
    <view class="muted">查看关联职位、招聘人数和候选人进度</view>
    <view class="project-search"><picker :range="statuses" range-key="label" @change="changeStatus"><view class="status-picker">{{ statuses[statusIndex].label }} ▾</view></picker><input v-model="keyword" class="keyword" placeholder="项目、客户或合同名称" @confirm="search" /><button class="secondary" @click="search">搜索</button></view>
    <view v-if="error" class="error" @click="load">{{ error }} · 点击重试</view>
    <view v-for="project in rows" :key="project.id" class="card" @click="$go('project', { id: project.id })">
      <view class="row"><text class="h3">{{ project.name }}</text><text class="tag">{{ statusInfo(projectLifecycleStatus(project)).label }}</text></view><pending-workflow :record="project" /><view v-if="project.recruitmentStage" class="muted">招聘进度：{{ recruitmentStageInfo(project.recruitmentStage).label }}</view><view v-if="project.executionProgress && project.executionProgress.label" class="muted">{{ project.executionProgress.label }}</view>
      <view class="muted">{{ project.customerName }} · {{ roles[project.myRole] }}</view>
      <view class="muted">交付期限：<text :class="{ late: project.overdue }">{{ project.targetDate }}{{ project.overdue ? '（逾期）' : '' }}</text></view>
      <view class="progress-row"><text>需求 {{ project.headcount }} 人</text><text>已入职 {{ project.hired }} 人</text><text>保证期通过 {{ project.guaranteed }} 人</text></view>
      <view v-if="project.workflowStatus === 'running'" class="notice">当前项目操作审批中，审批完成后生效</view>
      <button class="btn project-open" @click.stop="$go('project', { id: project.id })">{{ canAccept(project) ? '去接单' : '查看项目与下一步' }}</button>
    </view>
    <view v-if="!rows.length" class="card empty">{{ loading ? '正在加载…' : error ? '加载失败' : '暂无参与的项目' }}</view>
    <view class="pagination"><button class="secondary" :disabled="page === 1 || loading" @click="changePage(-1)">上一页</button><text>{{ page }} / {{ pages }}</text><button class="secondary" :disabled="page >= pages || loading" @click="changePage(1)">下一页</button></view>
  </app-shell>
</template>
<script>
import { projectStatuses, statusInfo, projectLifecycleStatus, recruitmentStageInfo } from '../../../../src/views/eos/delivery/shared.js'
import AppShell from '../../components/app-shell/app-shell.vue'
import { requireModule, request, state } from '../../services/runtime'
import { pageRows } from '../../services/catalog'
import { projectRoles, canProjectAction } from '../../services/projects'
export default {
  components: { AppShell },
  data: () => ({ statuses:[{value:'active',label:'履约中'},...projectStatuses.filter(s=>s.value!=='active'),{value:'all',label:'全部状态'}],statusIndex:0,state, rows: [], page: 1, total: 0, keyword: '', loading: false, error: '', version: 0, roles: projectRoles }),
  computed: { pages() { return Math.max(1, Math.ceil(this.total / 20)) } },
  onShow() { this.load() },
  onUnload() { this.version++ },
  methods: {
    statusInfo, projectLifecycleStatus, recruitmentStageInfo,
    changeStatus(event){this.statusIndex=Number(event.detail.value);this.search()},
    canAccept(row) { return canProjectAction(row, 'accept') },
    search() { this.page = 1; this.load() },
    changePage(change) { this.page += change; this.load() },
    async load() {
      const version = ++this.version
      this.loading = true; this.error = ''; this.rows = []
      try {
        await requireModule('myProjects')
        const result = pageRows(await request('/project/delivery/my-projects', 'GET', { keyword: this.keyword, status:this.statuses[this.statusIndex].value,pageNum: this.page, pageSize: 20 }))
        if (version !== this.version) return
        this.rows = result.rows; this.total = result.total
      } catch (error) { if (version === this.version) this.error = error.message }
      finally { if (version === this.version) this.loading = false }
    }
  }
}
</script>
<style scoped>
.status-picker{padding:10px;border:1px solid #e0eaed;border-radius:10px;white-space:nowrap}.project-search { display: flex; align-items: center; gap: 8px; margin-bottom: 16px; }
.keyword { flex: 1; min-width: 0; height: 44px; border: 1px solid #e0eaed; border-radius: 12px; background: white; padding: 0 12px; }
.tag { flex-shrink: 0; white-space: nowrap; }
.progress-row { display: flex; flex-wrap: wrap; gap: 12px; margin: 12px 0; }
.project-open { margin-top: 14px; width: 100%; }
.late { color: #d64c4c; }
</style>
