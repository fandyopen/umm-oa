<template>
  <app-shell title="项目详情" back>
    <view v-if="error" class="error" @click="load">{{ error }} · 点击重试</view>
    <template v-if="project">
      <view class="card">
        <view class="row"><text class="h2">{{ project.name }}</text><text class="tag">{{ statusInfo(project.status).label }}</text></view>
        <view class="muted">{{ project.code }} · {{ roles[project.myRole] }}</view>
        <view class="notice">{{ guidance }}</view>
        <view class="project-field">客户：{{ project.customerName }}</view>
        <view class="project-field">合同：{{ project.contractName }}</view>
        <view class="project-field">项目经理：{{ project.managerName || '—' }}</view>
        <view class="project-field">交付负责人：{{ project.ownerName || '待分配' }}</view>
        <view :class="['project-field', { late: project.overdue }]">交付期限：{{ project.targetDate }}{{ project.overdue ? '（逾期）' : '' }}</view>
        <view class="project-field">整体进度：需求 {{ project.headcount }} / 入职 {{ project.hired }} / 保证期通过 {{ project.guaranteed }}</view>
        <view class="pre-wrap">交付要求：{{ project.requirements || '—' }}</view>
        <view class="actions"><button v-if="allowed('accept')" class="btn" :disabled="busy" @click="accept">确认接单</button><button v-if="allowed('jobs')" class="secondary" :disabled="busy" @click="openForm('jobs')">关联职位</button><button v-if="allowed('followup')" class="secondary" :disabled="busy" @click="openForm('followup')">登记跟进</button></view>
      </view>
      <view v-if="formMode" class="card">
        <view class="h3">{{ { jobs: '关联招聘职位', followup: '登记项目跟进', assign_job: '分配职位负责人' }[formMode] }}</view>
        <template v-if="formMode === 'jobs'"><view class="field-label">选择职位 *</view><picker :range="availableJobs" range-key="title" @change="selectJob"><view class="control">{{ selectedJob ? selectedJob.title : '请选择可关联职位' }}</view></picker><view v-if="!availableJobs.length" class="notice">暂无你有权限查看的可关联职位。职位须属于本项目的客户和合同，且未关联其他项目。</view></template>
        <template v-if="formMode === 'assign_job'"><view class="field-label">职位负责人 *</view><picker :range="people" range-key="name" @change="selectPerson"><view class="control">{{ selectedPerson ? selectedPerson.name : '请选择负责人' }}</view></picker></template>
        <template v-if="formMode === 'followup'">
          <view class="field-label">本次进展 *</view><textarea v-model="form.content" class="control" maxlength="3000" placeholder="本次招聘与交付进展" />
          <view class="field-label">遇到的问题</view><textarea v-model="form.blocker" class="control" maxlength="1000" placeholder="可选" />
          <view class="field-label">下一步安排 *</view><textarea v-model="form.nextAction" class="control" maxlength="1000" placeholder="接下来准备做什么" />
          <view class="field-label">下次跟进日期 *</view><picker mode="date" :value="form.nextDate" @change="selectDate"><view class="control">{{ form.nextDate || '请选择日期' }}</view></picker>
        </template>
        <template v-else><view class="field-label">操作说明 *</view><textarea v-model="form.reason" class="control" maxlength="2000" placeholder="请填写说明" /></template>
        <view class="actions"><button class="secondary" :disabled="busy" @click="formMode = ''">取消</button><button class="btn" :loading="busy" :disabled="busy" @click="save">提交</button></view>
      </view>
      <view class="section"><text class="h2">职位与招聘进度</text></view>
      <view class="muted">仅展示你有权限查看的职位。</view>
      <view v-for="job in project.jobs || []" :key="job.id" class="card">
        <view class="h3">{{ job.title }}</view><view class="muted">{{ job.code }} · {{ job.ownerName || '待分配' }}</view>
        <view class="project-field">需求 {{ job.headcount }} / 已推荐 {{ job.recommended }} / 已入职 {{ job.hired }} / 保证期通过 {{ job.guaranteed }}</view>
        <view class="actions"><button v-if="visible('jobs')" class="secondary" @click="$go('detail', { module: 'jobs', id: job.id })">职位详情</button><button v-if="visible('applications')" class="secondary" @click="$go('list', { module: 'applications', jobId: job.id })">招聘进度</button><button v-if="allowed('assign_job')" class="secondary" :disabled="busy" @click="openForm('assign_job', job)">分配负责人</button><button v-if="allowed('unlink_job')" class="secondary" :disabled="busy" @click="unlink(job)">解除关联</button></view>
      </view>
      <view v-if="!(project.jobs || []).length" class="card empty">暂无可查看职位</view>
      <view class="section"><text class="h2">项目成员</text></view>
      <view class="card"><view v-for="member in project.members || []" :key="member.id" class="project-field">{{ member.userName }} · {{ member.memberRole === 'owner' ? '交付主负责人' : '协作人员' }}</view><view v-if="!(project.members || []).length" class="muted">尚未分配交付人员</view></view>
      <view class="section"><text class="h2">跟进与历史</text></view>
      <view v-for="event in project.events || []" :key="event.id" class="card"><view class="h3">{{ eventLabels[event.eventType] || event.eventType }}</view><view class="muted">{{ event.operatorName }} · {{ formatTime(event.createTime) }}</view><view class="pre-wrap">{{ event.content }}</view><view v-if="event.blocker" class="pre-wrap">遇到的问题：{{ event.blocker }}</view><view v-if="event.nextAction" class="pre-wrap">下一步：{{ event.nextAction }} · {{ event.nextDate }}</view></view>
      <view v-if="!(project.events || []).length" class="card empty">暂无跟进记录</view>
    </template>
    <view v-else-if="!error" class="empty">正在加载…</view>
  </app-shell>
</template>
<script>
import { requireModule, request, visible, state } from '../../services/runtime'
import { positiveId, pageRows } from '../../services/catalog'
import { projectRoles, statusInfo, formatTime, eventLabels, canProjectAction, saveProjectAction } from '../../services/projects'
export default {
  data: () => ({ state, id: null, project: null, error: '', busy: false, formMode: '', form: {}, availableJobs: [], people: [], roles: projectRoles, eventLabels, loadVersion: 0 }),
  computed: {
    selectedJob() { return this.availableJobs.find(job => job.id === this.form.jobId) },
    selectedPerson() { return this.people.find(person => person.id === this.form.ownerUserId) },
    guidance() {
      if (this.project.workflowStatus === 'running') return '当前项目操作审批中，请等待审批完成。'
      return { unassigned: '等待项目负责人分配交付人员。', pending: this.project.canAccept ? '下一步：确认接单，再关联职位推进招聘。' : '等待交付主负责人确认接单。', active: '下一步：关联招聘职位、推进候选人，并登记跟进。', paused: '项目已暂停，请联系项目负责人确认后续安排。', guarantee: '下一步：跟踪保证期，处理补招与异常。', completed: '项目已结案，可查看历史记录。', cancelled: '项目已取消，历史记录保留。' }[this.project.status] || ''
    }
  },
  onLoad(query) { this.id = positiveId(query.id) },
  onShow() { this.load() },
  onUnload() { this.loadVersion++ },
  methods: {
    visible, statusInfo, formatTime,
    allowed(action) { return canProjectAction(this.project, action) },
    selectJob(event) { this.$set(this.form, 'jobId', this.availableJobs[Number(event.detail.value)].id) },
    selectPerson(event) { this.$set(this.form, 'ownerUserId', this.people[Number(event.detail.value)].id) },
    selectDate(event) { this.$set(this.form, 'nextDate', event.detail.value) },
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
    accept() { this.confirm('accept', '确认接单？', '接单后请关联招聘职位并持续跟进交付。', {}) },
    unlink(job) { this.confirm('unlink_job', '解除职位关联？', '仅允许解除尚无招聘记录的职位，职位本身保留。', { jobId: job.id, operation: 'unlink', reason: '解除尚无招聘记录的职位关联' }) },
    confirm(action, title, content, payload) {
      if (this.busy || !this.allowed(action)) return
      uni.showModal({ title, content, success: async result => { if (result.confirm) await this.submit(action, payload) } })
    },
    async openForm(action, job) {
      if (this.busy || !this.allowed(action)) return
      try {
        await requireModule('myProjects', action)
        this.formMode = ''; this.form = {}
        if (action === 'jobs') { this.availableJobs = (await request('/project/delivery/my-projects/' + this.id + '/available-jobs')).data || []; this.form = { operation: 'link', reason: '', jobId: null } }
        if (action === 'followup') this.form = { content: '', blocker: '', nextAction: '', nextDate: '' }
        if (action === 'assign_job') { this.people = pageRows(await request('/project/delivery/people', 'GET', { pageSize: 200 })).rows; this.form = { operation: 'assign', jobId: job.id, jobRevision: job.revision, ownerUserId: job.ownerUserId, reason: '' } }
        this.formMode = action
      } catch (error) { this.$toast(error.message) }
    },
    async save() {
      if (this.busy) return
      if (this.formMode === 'followup' && (!this.form.content.trim() || !this.form.nextAction.trim() || !this.form.nextDate)) return this.$toast('请填写本次进展、下一步安排和下次跟进日期')
      if (this.formMode !== 'followup' && !this.form.reason.trim()) return this.$toast('请填写操作说明')
      if (this.formMode === 'jobs' && !this.form.jobId) return this.$toast('请选择职位')
      if (this.formMode === 'assign_job' && !this.form.ownerUserId) return this.$toast('请选择负责人')
      await this.submit(this.formMode, this.form)
    },
    async submit(action, payload) {
      if (this.busy) return
      this.busy = true
      try {
        const response = await saveProjectAction(this.project, action, payload)
        this.$toast(response.data.status === 'pendingApproval' ? '已提交审批，通过后生效' : '操作成功')
        this.formMode = ''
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
