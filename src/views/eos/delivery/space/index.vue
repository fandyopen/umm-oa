<template>
  <a-spin :spinning="loading">
    <div v-if="project.id" class="project-space">
      <div class="heading">
        <div>
          <a @click="$router.push(info.personalView ? '/delivery/my-projects' : '/delivery/projects')"><a-icon type="left" /> {{ info.personalView ? '我的项目' : '项目总览' }}</a>
          <h1>
            {{ project.name }} <a-tag :color="project.status === 'active' ? 'green' : 'orange'">{{ statusLabel }}</a-tag
            ><a-tag color="blue">{{ project.serviceTypeLabel || '待选择项目服务类型' }}</a-tag>
          </h1>
          <p>{{ project.customerName }} · {{ project.code }}　销售负责人：{{ project.salesName || '未指定' }}　项目负责人：{{ project.managerName || '未指定' }}</p>
        </div>
        <a-space
          ><a-button v-if="showModuleAction('commission')" @click="openCommission">提成方案</a-button><a-button v-if="info.canEstimate" icon="calculator" @click="$router.push({ path: '/delivery/cost-estimates', query: { projectId: project.id } })">费用测算</a-button><a-button v-if="info.canEditProject" icon="setting" @click="settingsVisible = true">修改项目</a-button><a-button :loading="loading" @click="load">刷新</a-button
          ><a-button v-if="info.canEditHandover && confirmed && !pending" type="primary" @click="createChange">发起项目变更</a-button></a-space
        >
      </div>
      <div class="metrics">
        <div>
          <span>首次交接</span><strong>{{ confirmed ? '已确认并锁定' : states[latest?.status] || '待填写交接表' }}</strong>
        </div>
        <div>
          <span>项目期限</span><strong>{{ project.projectStartDate }} ～ {{ project.projectEndDate }}</strong>
        </div>
        <div>
          <span>{{ isRecruitment ? '已确认入职' : '项目外包人员' }}</span
          ><strong>{{ isRecruitment ? project.hired || 0 : project.projectEmployeeCount || 0 }} 人</strong>
        </div>
        <div>
          <span>当前执行版本</span><strong>{{ confirmed ? 'V' + confirmed.versionNo : '尚未确认' }}</strong>
        </div>
      </div>
      <a-alert class="notice" :type="info.writable === false ? 'warning' : confirmed ? 'success' : 'info'" show-icon :message="nextStep.title"
        ><template slot="description"
          ><p>{{ nextStep.description }}</p>
          <a v-if="nextStep.button && (nextStep.action !== 'settings' || info.canEditProject)" @click="runNextStep">{{ nextStep.button }} <a-icon type="arrow-right" /></a></template
      ></a-alert>
      <a-tabs v-model="tab" @change="changeTab">
        <a-tab-pane key="overview" tab="项目概览"
          ><a-card title="当前服务约定" :bordered="false"
            ><handover-view :data="confirmed?.data || latest?.data || info.defaults" :project="project" />
            <handover-participants v-if="confirmed" :handover="confirmed" :project="project" />
            <a @click="openHandover(confirmed?.id)">查看完整交接表与版本</a></a-card
          ><a-card title="最新项目动态" class="notice"
            ><a-timeline
              ><a-timeline-item v-for="event in (project.events || []).slice(0, 8)" :key="event.id"
                >{{ event.content }}<small>{{ event.operatorName }} · {{ event.createTime }}</small></a-timeline-item
              ></a-timeline
            ></a-card
          ></a-tab-pane
        >
        <a-tab-pane key="handover" tab="交接表">
          <div class="toolbar">
            <a-select v-model="selectedId" style="width: 300px" @change="selectVersion"
              ><a-select-option v-for="h in handovers" :key="h.id" :value="h.id">{{ h.versionNo === 1 ? '首次交接' : '项目变更' }} V{{ h.versionNo }} · {{ states[h.status] }}</a-select-option></a-select
            ><a-tag v-if="selected" :color="selected.status === 'confirmed' ? 'green' : 'blue'">{{ states[selected.status] }}</a-tag
            ><a-button v-if="!latest && info.canEditHandover" @click="newDraft">填写首次交接表</a-button>
          </div>
          <a-alert v-if="selected?.status === 'confirmed'" type="success" show-icon message="本交接版本已确认并锁定。首次内容永久保留，后续调整请发起项目变更。" class="notice" />
          <handover-editor v-if="editing" v-model="editing" :project="project" :service-types="serviceTypes" :is-change="!!confirmed">
            <a-space class="notice"><a-button :loading="busy" type="primary" @click="save">保存交接草稿</a-button><a-button @click="editing = null">取消编辑</a-button></a-space>
          </handover-editor>
          <template v-else-if="selected"
            ><handover-view :data="selected.data" :project="project" /><a-space class="notice"
              ><a-button v-if="editable(selected)" @click="editing = clone(selected.data)">修改草稿</a-button
              ><a-button v-if="editable(selected) && info.canSubmitHandover" type="primary" :loading="busy" @click="submitHandover">提交交接</a-button
              ><a-button v-if="selected.status === 'submitted' && info.canConfirmHandover" type="primary" @click="confirmHandover">确认接收并锁定</a-button
              ><a-button v-if="selected.status === 'submitted' && canWithdraw" @click="withdraw">撤回交接</a-button
              ><a-button v-if="selected.processInstanceId" :loading="approvalOpening" @click="openApproval(selected)">查看交接审批</a-button
              ><a-button v-if="selected.status === 'approving' && canWithdraw" @click="withdrawApproval">撤回审批</a-button></a-space
            >
            <handover-participants :handover="selected" :project="project" /></template
          ><a-empty v-else description="尚未填写首次交接表" />
        </a-tab-pane>
        <a-tab-pane v-if="isRecruitment" key="jobs" tab="项目岗位"
          ><project-jobs v-if="tab === 'jobs'" :project="project" :can-manage="info.canManageRecruitment" :can-view-pipeline="info.canViewPipeline" :personal="info.personalView" :read-only="!info.writable" @changed="load" @pipeline="viewPipeline"
        /></a-tab-pane>
        <a-tab-pane v-if="isRecruitment" key="progress" tab="招聘进度"
          ><recruitment-workspace
            v-if="tab === 'progress' && info.canViewPipeline"
            :key="project.id + ':' + progressJobId"
            kind="applications"
            :fixed-project-id="project.id"
            :fixed-project-name="project.name"
            :fixed-job-ids="(project.jobs || []).filter(j => j.jobKind !== 'service').map(j => j.id)"
            :fixed-job-id="progressJobId"
            @changed="load" /><a-alert v-else-if="!info.canViewPipeline" type="info" show-icon message="招聘明细和办理按钮按招聘流程权限开放，请联系管理员配置。岗位汇总仍可在项目岗位查看。"
        /></a-tab-pane>
        <a-tab-pane key="people" tab="人员台账"
          ><recruitment-roster v-if="tab === 'people' && isRecruitment" :project="project" :can-manage="info.canOnboard" @changed="load" /><project-workforce
            v-if="tab === 'people' && info.canViewPeople && !isRecruitment"
            :project="project"
            :service-positions="(confirmed?.data || latest?.data || {}).positions || []"
            :project-read-only="!info.writable"
            space-mode
            @changed="load" /><a-alert v-else-if="!info.canViewPeople && !isRecruitment" message="人员资料按项目员工权限开放，请联系管理员授权。" /><project-monthly-payroll
            v-if="tab === 'people' && info.canViewPayroll"
            :project="project"
            :can-manage="info.canManagePayroll"
            class="notice"
        /></a-tab-pane>
        <a-tab-pane v-if="info.financeVisible" key="finance" tab="项目收支"
          ><a-alert type="info" show-icon message="客户结算由财务自行核算后登记总额，确认后形成应收。开票、回款和工资均保留各自的正式单据。" /><finance-statements
            v-if="tab === 'finance'"
            :fixed-project-id="project.id"
            :fixed-contract-id="project.contractId"
          /><a-button v-if="showModuleAction('payroll')" @click="$router.push({ path: '/hr/payroll' })">进入工资管理查看发放</a-button></a-tab-pane
        >
        <a-tab-pane key="changes" tab="项目变更"
          ><a-button v-if="confirmed && !pending && info.canEditHandover" type="primary" @click="createChange">发起项目变更</a-button
          ><a-table :data-source="handovers.filter(h => h.versionNo > 1)" row-key="id"
            ><a-table-column title="版本" data-index="versionNo" /><a-table-column title="变更说明"
              ><template slot-scope="_, h">{{ h.data.changeSummary || h.data.remark || '—' }}</template></a-table-column
            ><a-table-column title="状态"
              ><template slot-scope="_, h">{{ states[h.status] }}</template></a-table-column
            ><a-table-column title="创建时间" data-index="createTime" /><a-table-column title="操作"
              ><template slot-scope="_, h"
                ><a
                  @click="
                    selectedId = h.id
                    selectVersion()
                    tab = 'handover'
                  "
                  >查看版本</a
                ></template
              ></a-table-column
            ></a-table
          ></a-tab-pane
        >
        <a-tab-pane key="files" tab="文件"
          ><a-upload v-if="info.canManageFiles" :action="uploadUrl" :headers="uploadHeaders" :show-upload-list="false" @change="upload"><a-button icon="upload">上传项目文件</a-button></a-upload
          ><a-table :data-source="info.files || []" row-key="id"
            ><a-table-column title="文件"
              ><template slot-scope="_, f"
                ><a :href="f.fileUrl" target="_blank" rel="noopener noreferrer">{{ f.fileName }}</a></template
              ></a-table-column
            ><a-table-column title="上传人" data-index="operatorName" /><a-table-column title="上传时间" data-index="createTime"
          /></a-table>
          <p>关联生效合同：{{ project.contractName }}（{{ project.contractCode }}），合同原件在合同详情查看。</p></a-tab-pane
        >
        <a-tab-pane key="members" tab="成员"
          ><p>已关联本项目的内部人员自动列为项目成员，无需重复添加。同一人兼任多项职责时合并展示；负责人调整后随关联关系更新。外包员工请在“人员台账”维护。</p>
          <a-table :data-source="info.internalMembers || []" row-key="userId" :pagination="false" size="small">
            <a-table-column title="成员"
              ><template slot-scope="_, m">{{ m.userName }} <a-tag v-if="m.employmentStatus === 'departed'">已离职</a-tag><a-tag v-else-if="m.accountStatus !== '0'">已停用</a-tag></template></a-table-column
            >
            <a-table-column title="部门" data-index="deptName" />
            <a-table-column title="项目分工"
              ><template slot-scope="_, m"
                ><a-tag v-for="role in m.roles" :key="role">{{ role }}</a-tag></template
              ></a-table-column
            >
          </a-table>
          <a-collapse v-if="info.canManageMembers" class="notice">
            <a-collapse-panel key="supplement" header="补充其他协作成员（可选）">
              <p>仅用于添加尚未通过负责人、职位或办理事项关联的内部协作人员。清空补充成员不会移除上述业务关联人员。</p>
              <a-select v-model="memberIds" mode="multiple" show-search option-filter-prop="children" style="width: 100%; margin-bottom: 16px" placeholder="可补充其他内部协作人员">
                <a-select-option v-for="u in info.internalPeople || []" :key="u.id" :value="u.id">{{ u.name }} · {{ u.deptName }}</a-select-option>
              </a-select>
              <a-button type="primary" @click="saveMembers">保存补充成员</a-button>
            </a-collapse-panel>
          </a-collapse>
        </a-tab-pane>
      </a-tabs>
      <a-collapse v-if="info.canViewPeople && Number(info.legacyFormCount) > 0" class="notice" @change="legacyOpened = true"
        ><a-collapse-panel key="legacy" header="历史服务表单（只读查阅）"><legacy-project-forms v-if="legacyOpened" :project="project" /></a-collapse-panel
      ></a-collapse>
      <project-settings-dialog
        :visible="settingsVisible"
        :project="project"
        :classification-locked="handovers.some(h => ['submitted', 'approving', 'confirmed'].includes(h.status))"
        @close="settingsVisible = false"
        @changed="load"
      />
    </div>
    <a-empty v-else-if="!loading" description="项目不存在或没有查看权限" />
  </a-spin>
</template>
<script>
import storage from 'store'
import { isNavigationFailure, NavigationFailureType } from 'vue-router'
import { Timeline, Empty } from 'ant-design-vue'
import 'ant-design-vue/es/timeline/style'
import 'ant-design-vue/es/empty/style'
import { ACCESS_TOKEN } from '/src/store/mutation-types.js'
import { withModuleContexts } from '/src/utils/moduleContext.js'
import { workforceRequest } from '/src/api/eos/delivery/index.js'
import { withdrawStartedProcess } from '/src/api/activiti/process.js'
import { cancelWorkflowOrder } from '/src/api/system/workflow.js'
import ProjectWorkforce from '../components/ProjectWorkforce.vue'
import ProjectMonthlyPayroll from '../components/ProjectMonthlyPayroll.vue'
import HandoverView from './modules/HandoverView.vue'
import HandoverEditor from './modules/HandoverEditor.vue'
import HandoverParticipants from './modules/HandoverParticipants.vue'
import HandoverApprovalDetail from '/src/views/eos/todoItem/todo/busDetail.vue'
import FinanceStatements from '../../crm/finance/statements.vue'
import ProjectJobs from './modules/ProjectJobs.vue'
import RecruitmentRoster from './modules/RecruitmentRoster.vue'
import RecruitmentWorkspace from '../../recruitment/components/RecruitmentWorkspace.vue'
import ProjectSettingsDialog from './modules/ProjectSettingsDialog.vue'
import LegacyProjectForms from './modules/LegacyProjectForms.vue'
import { projectSpaceTab, projectSpaceStep } from '/src/utils/projectSpace.js'
export default {
  name: 'DeliveryProjectSpace',
  components: {
    ProjectJobs,
    RecruitmentRoster,
    RecruitmentWorkspace,
    ATimeline: Timeline,
    ATimelineItem: Timeline.Item,
    AEmpty: Empty,
    ProjectWorkforce,
    ProjectMonthlyPayroll,
    HandoverView,
    HandoverEditor,
    HandoverParticipants,
    FinanceStatements,
    ProjectSettingsDialog,
    LegacyProjectForms
  },
  mixins: [withModuleContexts({ commission:{component:'eos/crm/finance/commission',label:'提成核算'}, projects: { component: 'eos/delivery/projects/index' }, payroll: { component: 'enterprise/hr/payroll' } })],
  data: () => ({
    loading: false,
    busy: false,
    approvalOpening: false,
    info: {},
    settingsVisible: false,
    legacyOpened: false,
    requestVersion: 0,
    tab: 'overview',
    progressJobId: 0,
    selectedId: null,
    editing: null,
    memberIds: [],
    states: { draft: '草稿', submitted: '待项目负责人确认', approving: '审批中', rejected: '已退回', withdrawn: '已撤回', confirmed: '已确认并锁定' }
  }),
  computed: {
    isRecruitment() {
      return this.project.recruitmentRequired === true
    },
    project() {
      return this.info.project || {}
    },
    handovers() {
      return this.info.handovers || []
    },
    latest() {
      return this.handovers[0]
    },
    confirmed() {
      return this.handovers.find(h => h.status === 'confirmed')
    },
    pending() {
      return this.latest && this.latest.status !== 'confirmed'
    },
    selected() {
      return this.handovers.find(h => h.id === this.selectedId)
    },
    serviceTypes() {
      const list = [...(this.info.serviceTypes || [])]
      if (this.editing?.serviceType && !list.some(t => t.value === this.editing.serviceType)) list.push({ value: this.editing.serviceType, label: this.project.serviceTypeLabel || this.editing.serviceType })
      return list
    },
    statusLabel() {
      return { active: '履约中', unassigned: '待分配', paused: '已暂停', completed: '已结案', cancelled: '已取消' }[this.project.status] || this.project.status
    },
    nextStep() {
      return projectSpaceStep(this.info)
    },
    canWithdraw() {
      return Number(this.selected?.submitBy) === Number(this.$store.getters.userInfo?.userId) || this.$store.getters.roles?.includes('admin')
    },
    uploadUrl() {
      return import.meta.env.VITE_APP_BASE_API + '/common/upload'
    },
    uploadHeaders() {
      return { Authorization: 'Bearer ' + storage.get(ACCESS_TOKEN) }
    }
  },
  watch: {
    '$route.params.id'() {
      if (this.$route.name !== 'DeliveryProjectSpace') return
      this.selectedId = null
      this.editing = null
      this.progressJobId = 0
      this.info = {}
      this.tab = projectSpaceTab(this.$route.query.tab)
      this.load()
    },
    '$route.query.tab'(value) {
      if (this.$route.name !== 'DeliveryProjectSpace') return
      this.tab = projectSpaceTab(value, this.info.financeVisible, this.project.id ? this.isRecruitment : true)
    }
  },
  mounted() {
    this.tab = projectSpaceTab(this.$route.query.tab)
    this.load()
  },
  methods: {
    async openCommission(){if(await this.checkModuleAction('commission'))this.$router.push({path:'/finance/commission',query:{projectId:String(this.project.id),tab:'departments'}})},
    viewPipeline(jobId) {
      this.progressJobId = Number(jobId) || 0
      this.tab = 'progress'
      return this.changeTab('progress')
    },
    clone(v) {
      return JSON.parse(JSON.stringify(v || {}))
    },
    api(path, method = 'get', data) {
      return workforceRequest(this.$route.params.id, path, method, data)
    },
    async load() {
      if (this.$route.name !== 'DeliveryProjectSpace') return
      const version = ++this.requestVersion
      this.loading = true
      try {
        const response = await this.api('/space')
        if (version !== this.requestVersion) return
        this.info = response.data
        this.$multiTab?.rename('/delivery/projects/' + this.project.id + '/space', '项目：' + this.project.name)
        this.tab = projectSpaceTab(this.tab, this.info.financeVisible, this.isRecruitment)
        this.memberIds = (this.project.members || []).filter(m => m.memberRole === 'collaborator').map(m => m.userId)
        if (!this.selectedId || !this.handovers.some(h => h.id === this.selectedId)) this.selectedId = this.latest?.id || null
      } catch (e) {
        if (!e.notified) this.$message.error(e.message)
      } finally {
        if (version === this.requestVersion) this.loading = false
      }
    },
    openHandover(id) {
      if (id) this.selectedId = id
      this.editing = null
      this.tab = 'handover'
      return this.changeTab('handover')
    },
    runNextStep() {
      if (this.nextStep.action === 'settings') {
        this.settingsVisible = true
        return
      }
      if (this.nextStep.action === 'approval') return this.openApproval(this.latest)
      if (this.nextStep.tab === 'handover' && !this.latest && this.info.canEditHandover) this.newDraft()
      else {
        this.tab = this.nextStep.tab
        if (this.tab === 'handover') this.selectedId = this.latest?.id || null
      }
      return this.changeTab(this.tab)
    },
    async openApproval(handover) {
      if (this.approvalOpening || !handover?.id) return
      this.approvalOpening = true
      try {
        const { data: task } = await this.api('/handover/' + handover.id + '/approval')
        this.$createAntdDrawer({
          stopPropagation: true,
          drawerProps: { title: task.canApprove ? '项目交接审批' : '交接审批详情', width: 'min(1200px, 96vw)', maskClosable: true },
          content: {
            template: HandoverApprovalDetail,
            props: { todoItem: task, detailCompName: 'WorkflowActionTodoDetail', row: task.data || task.form || {}, formId: task.formId, formKey: task.formKey, isOnlyShowProcess: !task.canApprove },
            on: { getList: () => this.load() }
          }
        })
      } catch (error) {
        if (!error.notified) this.$message.error(error.message || '交接审批加载失败，请刷新后重试')
      } finally {
        this.approvalOpening = false
      }
    },
    async changeTab(tab) {
      const target = { path: this.$route.path, query: { ...this.$route.query, tab }, hash: this.$route.hash }
      if (this.$router.resolve(target).route.fullPath === this.$route.fullPath) return
      try {
        await this.$router.replace(target)
      } catch (error) {
        if (!isNavigationFailure(error, NavigationFailureType.duplicated)) throw error
      }
    },
    editable(h) {
      return this.info.canEditHandover && ['draft', 'rejected', 'withdrawn'].includes(h.status)
    },
    selectVersion() {
      this.editing = null
    },
    newDraft() {
      this.selectedId = null
      this.editing = { ...this.clone(this.info.defaults), positions: [], collectionMonthOffset: 0, payrollMonthOffset: 0 }
      this.tab = 'handover'
    },
    createChange() {
      this.selectedId = null
      this.editing = { ...this.clone(this.confirmed.data), changeSummary: '' }
      this.tab = 'handover'
    },
    async save() {
      if (this.busy) return
      this.busy = true
      try {
        const saved = (await this.api('/handover', 'post', { id: this.selected?.id, revision: this.selected?.revision, data: this.editing })).data
        this.editing = null
        this.selectedId = saved.id
        await this.load()
        this.$message.success('交接草稿已保存')
      } finally {
        this.busy = false
      }
    },
    async submitHandover() {
      const h = this.selected
      this.$antdconfirm({
        title: '提交项目交接？',
        content: '按已发布的按钮流程审批；未配置审批时交由项目负责人确认接收。确认后锁定交接版本。',
        onOk: async () => {
          await this.submitConfiguredAction('handover_submit', { projectId: this.project.id, handoverId: h.id, handoverRevision: h.revision, title: this.project.name + ' 项目交接 V' + h.versionNo }, '提交项目交接', 'projects')
          await this.load()
        }
      })
    },
    confirmHandover() {
      this.$antdconfirm({
        title: '确认接收并锁定交接版本？',
        content: '请核对服务要求、人员规模及关键约定。确认后通过项目变更调整，原版本永久保留。',
        onOk: async () => {
          await this.api('/handover/' + this.selected.id + '/confirm', 'post', { revision: this.selected.revision })
          await this.load()
        }
      })
    },
    withdraw() {
      this.$antdconfirm({
        title: '撤回待确认交接？',
        onOk: async () => {
          await this.api('/handover/' + this.selected.id + '/withdraw', 'post', { revision: this.selected.revision })
          await this.load()
        }
      })
    },
    async withdrawApproval() {
      this.$antdconfirm({
        title: '撤回尚未办理的交接审批？',
        content: '已有审批节点办理时不能撤回，可请当前审批人退回。',
        onOk: async () => {
          const instanceId = this.selected.processInstanceId
          if (this.$store.getters.roles?.includes('admin')) await cancelWorkflowOrder(instanceId, {})
          else await withdrawStartedProcess({ instanceId })
          await this.load()
        }
      })
    },
    async saveMembers() {
      await this.api('/space/members', 'put', { userIds: this.memberIds })
      await this.load()
      this.$message.success('协作成员已更新')
    },
    async upload(info) {
      if (info.file.status === 'done') {
        const r = info.file.response
        if (r?.code !== 200) return this.$message.error(r?.msg || '上传失败')
        await this.api('/space/files', 'post', { name: info.file.name, url: r.fileName || r.url })
        await this.load()
      }
    }
  }
}
</script>
<style scoped>
.project-space {
  padding: 24px;
  background: #f4f7fb;
  min-height: 80vh;
}
.heading {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 18px;
  flex-wrap: wrap;
}
.heading h1 {
  font-size: 25px;
  margin: 14px 0;
}
.heading p,
small {
  color: #8590a2;
}
small {
  display: block;
}
.metrics {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  background: #fff;
  border: 1px solid #e4eaf2;
  border-radius: 10px;
  margin: 20px 0;
}
.metrics > div {
  padding: 22px;
  border-right: 1px solid #e4eaf2;
}
.metrics span,
.metrics strong {
  display: block;
}
.metrics span {
  color: #8590a2;
  margin-bottom: 10px;
}
.notice {
  margin: 20px 0;
}
.toolbar {
  display: flex;
  gap: 12px;
  align-items: center;
  flex-wrap: wrap;
  margin: 16px 0;
}
.project-space /deep/ .ant-tabs-tabpane {
  background: white;
  padding: 20px;
  border-radius: 8px;
}
@media (max-width: 900px) {
  .metrics {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .project-space {
    padding: 12px;
  }
}
@media (max-width: 540px) {
  .metrics {
    grid-template-columns: 1fr;
  }
}
</style>
