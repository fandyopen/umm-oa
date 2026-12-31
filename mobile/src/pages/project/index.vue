<template>
  <app-shell title="项目详情" back>
    <view v-if="error" class="error" @click="load">{{ error }} · 点击重试</view>
    <template v-if="project">
      <view class="card">
        <view class="row"><text class="h2">{{ project.name }}</text><text class="tag">{{ roles[project.myRole] }}</text></view>
        <view class="muted">{{ project.code }}</view><view class="project-field">项目状态：{{ statusInfo(projectLifecycleStatus(project)).label }}</view><view v-if="project.recruitmentStage" class="project-field">招聘进度：{{ recruitmentStageInfo(project.recruitmentStage).label }}</view><view v-if="project.executionProgress && project.executionProgress.label" class="project-field">本次执行：{{ project.executionProgress.label }}</view><view v-if="project.monthlyProgress" class="project-field">{{ project.monthlyProgress.month }}履约：{{ project.monthlyProgress.label }}</view>
        <pending-workflow :record="project" /><view class="notice">{{ guidance }}</view>
        <view class="project-field">客户：{{ project.customerName }}</view>
        <view class="project-field">合同：{{ project.contractName }}</view>
        <view class="project-field">销售负责人：{{ project.salesName || '—' }}</view>
        <view class="project-field">项目部负责人：{{ project.managerName || '未指定' }}</view>
        <view class="project-field">交付负责人：{{ project.ownerName || '待分配' }}</view>
        <view :class="['project-field', { late: project.overdue }]">交付期限：{{ project.targetDate }}{{ project.overdue ? '（逾期）' : '' }}</view>
        <view class="project-field">整体进度：需求 {{ project.headcount }} / 入职 {{ project.hired }} / 保证期通过 {{ project.guaranteed }}</view>
        <view class="pre-wrap">交付要求：{{ project.requirements || '—' }}</view>
        <view class="actions"><button v-if="allowed('accept')" class="btn" :disabled="busy || confirming" :loading="busy" @click="accept">确认接单</button></view>
      </view>
      <view class="section"><text class="h2">职位与招聘进度</text></view>
      <view class="muted">JD 由项目部 PM 准备，岗位新增或变更请联系 PM。</view>
      <view v-for="job in project.jobs || []" :key="job.id" class="card">
        <view class="h3">{{ job.title }}</view><view class="muted">{{ job.code }} · {{ jobAssignmentInfo(job, project).ownerName ? jobAssignmentInfo(job, project).ownerName + ' · ' : '' }}{{ jobAssignmentInfo(job, project).label }}</view>
        <view class="project-field">工作地点：{{ job.city || '—' }} · 经验：{{ job.experience || '—' }}</view><view class="project-field">月薪：{{ job.salaryMin }} ～ {{ job.salaryMax }}</view><view class="pre-wrap">岗位要求：{{ job.requirements || '—' }}</view><view class="project-field">需求 {{ job.headcount }} / 已推荐 {{ job.recommended }} / 已入职 {{ job.hired }} / 保证期通过 {{ job.guaranteed }}</view>
        <view class="actions"><button v-if="visible('jobs')" class="secondary" @click="$go('detail', { module: 'jobs', id: job.id })">职位详情</button><button v-if="visible('applications')" class="secondary" @click="$go('list', { module: 'applications', jobId: job.id })">招聘进度</button></view>
      </view>
      <view v-if="!(project.jobs || []).length" class="card empty">暂无可查看职位</view>
      <view class="section"><text class="h2">项目成员</text></view>
      <view class="card"><view v-for="member in project.members || []" :key="member.id" class="project-field">{{ member.userName }} · {{ member.memberRole === 'owner' ? '交付主负责人' : '协作人员' }}</view><view v-if="!(project.members || []).length" class="muted">尚未分配交付人员</view></view>
      <view class="section"><text class="h2">操作记录</text></view>
      <view v-for="event in visibleEvents" :key="event.id" class="card"><view class="h3">{{ eventLabels[event.eventType] || event.eventType }}</view><view class="muted">{{ event.operatorName }} · {{ formatTime(event.createTime) }}</view><view class="pre-wrap">{{ event.content }}</view></view>
      <view v-if="!visibleEvents.length" class="card empty">暂无操作记录</view>
    </template>
    <view v-else-if="!error" class="empty">正在加载…</view>
  </app-shell>
</template>
<script>
import AppShell from '../../components/app-shell/app-shell.vue'
import { requireModule, request, visible, state } from '../../services/runtime'
import { positiveId } from '../../services/catalog'
import { jobAssignmentInfo, statusInfo, projectLifecycleStatus, recruitmentStageInfo } from '../../../../src/views/eos/delivery/shared'
import { projectRoles, formatTime, eventLabels, canProjectAction, saveProjectAction } from '../../services/projects'
export default {
  components: { AppShell },
  data: () => ({ state, id: null, project: null, error: '', busy: false, confirming: false, roles: projectRoles, eventLabels, loadVersion: 0 }),
  computed: {
    visibleEvents() { return (this.project && this.project.events || []).filter(event => event.eventType !== 'followup') },
    guidance() {
      if (this.project.workflowStatus === 'running') return '当前项目操作审批中，请等待审批完成。'
      if (this.project.canAccept) return 'PM 已准备好 JD，确认接单后按岗位要求推进招聘。'
      return '查看 PM 已准备的 JD，从招聘流程推进候选人；岗位新增或变更请联系 PM。'
    }
  },
  onLoad(query) { this.id = positiveId(query.id) },
  onShow() { this.load() },
  onUnload() { this.loadVersion++ },
  methods: {
    statusInfo, projectLifecycleStatus, recruitmentStageInfo,
    visible, formatTime, jobAssignmentInfo,
    allowed(action) { return canProjectAction(this.project, action) },
    async load() {
      const version = ++this.loadVersion
      this.error = ''
      try {
        await requireModule('myProjects')
        if (!this.id) throw new Error('项目编号无效，请返回列表重新打开')
        const response = await request('/project/delivery/my-projects/' + this.id)
        if (version === this.loadVersion) this.project = response.data
      } catch (error) { if (version === this.loadVersion) { this.project = null; this.error = error.message } }
    },
    accept() { this.confirm('accept', '确认接单？', '接单后请按已确认 JD 在招聘流程推进候选人。', {}) },
    confirm(action, title, content, payload) {
      if (this.confirming || this.busy || !this.allowed(action)) return
      this.confirming = true
      uni.showModal({
        title, content,
        success: result => { if (result.confirm) this.submit(action, payload) },
        complete: () => { this.confirming = false }
      })
    },
    async submit(action, payload) {
      if (this.busy) return
      this.busy = true
      try {
        const response = await saveProjectAction(this.project, action, payload)
        this.$toast(response.data.status === 'pendingApproval' ? '已提交审批，通过后生效' : '操作成功')
        await this.load()
      } catch (error) { this.$toast(error.message) }
      finally { this.busy = false }
    }
  }
}
</script>
<style scoped>
.project-field { margin: 9px 0; line-height: 1.7; }
.pre-wrap { white-space: pre-wrap; overflow-wrap: anywhere; line-height: 1.8; }
.field-label { margin: 14px 0 7px; }
.late { color: #d64c4c; }
.tag { flex-shrink: 0; white-space: nowrap; }
</style>
