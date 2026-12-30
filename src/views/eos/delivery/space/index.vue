<template>
  <a-spin :spinning="loading">
    <div v-if="project.id" class="project-space">
      <div class="heading">
        <div>
          <a @click="$router.push({ path: returnEntry.path, hash: returnEntry.hash, query: returnEntry.query })"><a-icon type="left" /> {{ returnEntry.label }}</a>
          <h1>
            <a-tag v-if="project.executionProgress?.label" :color="project.executionProgress.status === 'done' ? 'green' : 'orange'">{{ project.executionProgress.label }}</a-tag>
            {{ project.name }} <a-tag v-if="project.recruitmentStage" :color="recruitmentStageInfo(project.recruitmentStage).color">{{ recruitmentStageInfo(project.recruitmentStage).label }}</a-tag><a-tag :color="statusInfo(projectLifecycleStatus(project)).color">{{ statusLabel }}</a-tag
            ><a-tag color="blue">{{ project.serviceTypeLabel || '待选择项目服务类型' }}</a-tag>
          </h1><pending-workflow :record="project" />
          <p>{{ project.customerName }} · {{ project.code }}　销售负责人：{{ project.salesName || '未指定' }}　项目负责人：{{ project.managerName || '未指定' }}</p>
          <p v-if="project.executionProgress?.status === 'pending'">待执行人：{{ project.executionProgress.assigneeName || project.handlerName || '待核对' }}</p>
          <p v-if="project.commissionConfigured">提成方案：{{ project.commissionSchemeName }}</p>
        </div>
        <a-space
          ><a-button v-if="info.launch && info.launch.canSubmit" type="primary" @click="openLaunch">提交项目办理</a-button><a-button v-if="showModuleAction('commission')" @click="openCommission">提成方案</a-button><a-button v-if="info.canEstimate" icon="calculator" @click="$router.push({ path: '/delivery/cost-estimates', query: { projectId: project.id } })">费用测算</a-button><a-button v-if="info.canEditProject" icon="setting" @click="settingsVisible = true">修改项目</a-button><a-button :loading="loading" @click="load">刷新</a-button
          ></a-space
        >
      </div>
      <div class="metrics">
        <div>
          <span>首次交接</span><strong>{{ confirmed ? '已生效并采用' : states[latest?.status] || '待填写交接表' }}</strong>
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
      <a-modal
        :visible="launchVisible" title="核对项目资料并提交办理" width="min(1050px, 96vw)" centered
        :body-style="{ maxHeight: 'calc(100vh - 160px)', overflowY: 'auto' }" :confirm-loading="launchSaving"
        :ok-button-props="{props:{disabled:!info.launch || !info.launch.canSubmit || !info.launch.configured}}"
        :mask-closable="!launchSaving" :closable="!launchSaving" ok-text="提交项目办理" @cancel="cancelLaunch" @ok="submitLaunch">
        <a-descriptions bordered size="small" :column="2">
          <a-descriptions-item label="项目">{{ project.name }}</a-descriptions-item>
          <a-descriptions-item label="客户">{{ project.customerName }}</a-descriptions-item>
          <a-descriptions-item label="合同">{{ project.contractName }}</a-descriptions-item>
          <a-descriptions-item label="项目负责人">{{ project.managerName }}</a-descriptions-item>
          <a-descriptions-item label="项目期限" :span="2">{{ project.projectStartDate }} ～ {{ project.projectEndDate }}</a-descriptions-item>
        </a-descriptions>
        <template v-if="info.canViewHandover">
          <a-card v-if="confirmed && confirmed.data" class="notice" size="small" :title="'项目交接单 · ' + (confirmed.title || '已采用版本') + (confirmed.versionNo ? ' · V' + confirmed.versionNo : '')">
            <handover-view :data="confirmed.data" :project="project" />
          </a-card>
          <a-alert v-else type="warning" class="notice" show-icon message="此项目尚未采用生效的交接单，请核对项目资料后再提交。" />
        </template>
        <a-form-model-item label="办理说明（选填）" class="notice"><a-textarea v-model="launchNote" :rows="3" :max-length="4000" /></a-form-model-item>
        <a-alert v-if="info.launch && !info.launch.configured" type="warning" show-icon message="请先在系统 → 模块管理 → 项目管理 → 项目空间 → 提交项目办理，发布并启用流程。" />
        <a-alert v-else type="info" show-icon message="提交后按已发布流程审批、办理。查看业务提醒不会自动提交。流程完成后，项目继续履约。" />
      </a-modal>
      <a-alert class="notice" :type="info.writable === false ? 'warning' : confirmed ? 'success' : 'info'" show-icon :message="nextStep.title"
        ><template slot="description"
          ><p>{{ nextStep.description }}</p>
          <a v-if="nextStep.button && (nextStep.action !== 'settings' || info.canEditProject)" @click="runNextStep">{{ nextStep.button }} <a-icon type="arrow-right" /></a></template
      ></a-alert>
      <a-tabs v-model="tab" @change="changeTab">
        <a-tab-pane key="overview" tab="项目概览"
          ><a-card v-if="info.canViewHandover" title="当前服务约定" :bordered="false"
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
        <a-tab-pane v-if="info.canViewEvents" key="events" tab="事件节点">
          <project-event-nodes
            v-if="tab === 'events'"
            :key="project.id"
            :project-id="project.id"
            :project-name="project.name"
            :rows="info.eventNodes || []"
            :can-manage="info.canManageEvents === true"
            @changed="load"
          />
        </a-tab-pane>
        <a-tab-pane v-if="info.canViewHandover" key="handover" tab="交接资料">
          <a-alert class="notice" type="info" show-icon message="交接单的填写、办理、审批和版本变更已统一到项目交接管理，此处仅展示关联资料。" />
          <a-button type="primary" @click="manageHandover">进入项目交接管理</a-button>
          <a-select v-if="handovers.length" v-model="selectedId" style="width:300px;margin:16px" @change="selectVersion"><a-select-option v-for="h in handovers" :key="h.id" :value="h.id">V{{ h.versionNo }} · {{ states[h.status] || h.status }}</a-select-option></a-select>
          <handover-view v-if="selected" :data="selected.data" :project="project" />
          <handover-participants v-if="selected" :handover="selected" :project="project" />
          <a-empty v-else description="尚未关联交接资料" />
        </a-tab-pane>
        <a-tab-pane v-if="isRecruitment && info.canViewJobs" key="jobs" tab="项目岗位"
          ><project-jobs v-if="tab === 'jobs'" ref="jobsPanel" :project="project" :can-manage="info.canManageRecruitment" :can-view-pipeline="info.canViewPipeline" :personal="info.personalView" :read-only="!info.writable" @changed="load" @pipeline="viewPipeline"
        /></a-tab-pane>
        <a-tab-pane v-if="isRecruitment && info.canViewPipeline" key="progress" tab="招聘进度"
          ><recruitment-workspace
            v-if="tab === 'progress' && info.canViewPipeline && info.canUseRecruitmentModule"
            :key="project.id + ':' + progressJobId"
            kind="applications"
            :fixed-project-id="project.id"
            :fixed-project-name="project.name"
            :fixed-job-ids="(project.jobs || []).filter(j => j.jobKind !== 'service').map(j => j.id)"
            :fixed-job-id="progressJobId"
            @changed="load" /><project-recruitment-progress v-else-if="tab === 'progress' && info.canViewPipeline" :project="project" /><a-alert v-else-if="!info.canViewPipeline" type="info" show-icon message="招聘明细和办理按钮按招聘流程权限开放，请联系管理员配置。岗位汇总仍可在项目岗位查看。"
        /></a-tab-pane>
        <a-tab-pane v-if="info.canViewPeople || info.canViewPayroll" key="people" tab="人员台账"
          ><recruitment-roster v-if="tab === 'people' && info.canViewPeople && isRecruitment" :project="project" :can-manage="info.canOnboard" :members="info.canViewMembers ? info.internalMembers || [] : []" :can-view-pipeline="info.canViewPipeline" @pipeline="viewPipeline()" @changed="load" /><project-workforce
            v-if="tab === 'people' && info.canViewPeople && !isRecruitment"
            :project="project"
            :service-positions="(confirmed?.data || latest?.data || {}).positions || []"
            :members="info.canViewMembers ? info.internalMembers || [] : []"
            :can-submit-staff="info.canOnboard"
            :project-read-only="!info.writable || !info.canManagePeople"
            space-mode
            @changed="load" /><a-alert v-else-if="!info.canViewPeople && !isRecruitment" message="人员资料按项目员工权限开放，请联系管理员授权。" /><project-monthly-payroll
            v-if="tab === 'people' && info.canViewPayroll"
            :project="project"
            :can-manage="info.canManagePayroll"
            class="notice"
        /></a-tab-pane>
        <a-tab-pane v-if="project.billingMode === 'monthly' && info.canViewMonthly" key="monthly" tab="月度履约"><project-monthly-fulfillment v-if="tab === 'monthly'" :project="project" :can-view-payroll="info.canViewPayroll" @changed="load" @payroll="tab='people';changeTab('people')" /></a-tab-pane>
        <a-tab-pane v-if="info.financeVisible" key="finance" tab="项目收支"
          ><a-alert type="info" show-icon message="客户结算由财务自行核算后登记总额，确认后形成应收。开票、回款和工资均保留各自的正式单据。" /><finance-statements
            v-if="tab === 'finance'"
            :fixed-project-id="project.id"
            :fixed-contract-id="project.contractId"
          /><a-button v-if="showModuleAction('payroll')" @click="$router.push({ path: '/hr/payroll' })">进入工资管理查看发放</a-button></a-tab-pane
        >
        <a-tab-pane v-if="info.canViewHandover" key="changes" tab="项目变更"
          ><a-button @click="manageHandover">在项目交接管理中办理变更</a-button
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
        <a-tab-pane v-if="info.canViewFiles" key="files" tab="文件"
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
        <a-tab-pane v-if="info.canViewMembers" key="members" tab="成员"
          ><p>已关联本项目的内部人员自动列为项目成员，无需重复添加。同一人兼任多项职责时合并展示；负责人调整后随关联关系更新。“人员台账”可同时查看内部协作成员与项目服务人员。</p>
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
              <department-member-select v-model="memberIds" :members="info.internalPeople" multiple style="margin-bottom: 16px" placeholder="可补充其他内部协作人员" />
              <a-button type="primary" @click="saveMembers">保存补充成员</a-button>
            </a-collapse-panel>
          </a-collapse>
        </a-tab-pane>
      </a-tabs>
      <a-collapse v-if="info.canViewLegacyForms && Number(info.legacyFormCount) > 0" class="notice" @change="legacyOpened = true"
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
import { projectSpaceReturn } from '/src/utils/projectPortfolio.js'
import storage from 'store'
import { isNavigationFailure, NavigationFailureType } from 'vue-router'
import { Timeline, Empty } from 'ant-design-vue'
import 'ant-design-vue/es/timeline/style'
import 'ant-design-vue/es/empty/style'
import { ACCESS_TOKEN } from '/src/store/mutation-types.js'
import { withModuleContexts } from '/src/utils/moduleContext.js'
import { workforceRequest } from '/src/api/eos/delivery/index.js'
import ProjectWorkforce from '../components/ProjectWorkforce.vue'
import ProjectMonthlyPayroll from '../components/ProjectMonthlyPayroll.vue'
import HandoverView from './modules/HandoverView.vue'
import HandoverParticipants from './modules/HandoverParticipants.vue'
import FinanceStatements from '../../crm/finance/statements.vue'
import ProjectJobs from './modules/ProjectJobs.vue'
import ProjectRecruitmentProgress from './modules/ProjectRecruitmentProgress.vue'
import RecruitmentRoster from './modules/RecruitmentRoster.vue'
import RecruitmentWorkspace from '../../recruitment/components/RecruitmentWorkspace.vue'
import ProjectSettingsDialog from './modules/ProjectSettingsDialog.vue'
import LegacyProjectForms from './modules/LegacyProjectForms.vue'
import ProjectMonthlyFulfillment from '../components/ProjectMonthlyFulfillment.vue'
import { statusInfo, projectLifecycleStatus, handoverStatusLabels, recruitmentStageInfo } from '../shared.js'
import { projectSpaceTab, projectSpaceStep, authorizedProjectSpaceTab } from '/src/utils/projectSpace.js'
export default {
  name: 'DeliveryProjectSpace',
  components: {
    ProjectEventNodes: () => import('./modules/ProjectEventNodes.vue'),
    ProjectRecruitmentProgress,
    ProjectMonthlyFulfillment,
    ProjectJobs,
    RecruitmentRoster,
    RecruitmentWorkspace,
    ATimeline: Timeline,
    ATimelineItem: Timeline.Item,
    AEmpty: Empty,
    ProjectWorkforce,
    ProjectMonthlyPayroll,
    HandoverView,
    HandoverParticipants,
    FinanceStatements,
    ProjectSettingsDialog,
    LegacyProjectForms
  },
  mixins: [withModuleContexts({ commission:{component:'eos/crm/finance/commission',label:'提成核算'}, projects: { component: 'eos/delivery/projects/index' }, payroll: { component: 'enterprise/hr/payroll' }, handovers: { component: 'eos/delivery/handovers/index', label: '项目交接' } })],
  data: () => ({
    loading: false,
    busy: false,
    approvalOpening: false,
    launchVisible:false,launchSaving:false,launchNote:'',
    info: {},
    settingsVisible: false,
    legacyOpened: false,
    requestVersion: 0,
    tab: 'overview',
    progressJobId: 0,
    selectedId: null,
    editing: null,
    memberIds: [],
    states: handoverStatusLabels
  }),
  computed: {
    returnEntry() { return projectSpaceReturn(this.$route.query.from, this.info.personalView, this.$route.query) },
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
      return this.handovers.find(h => h.status === 'confirmed' || h.adopted && h.status === 'approved')
    },
    pending() {
      return this.latest && this.latest !== this.confirmed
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
      return statusInfo(projectLifecycleStatus(this.project)).label
    },
    nextStep() {
      if(this.info.readOnlyAccess)return {title:'当前以只读方式查看项目',description:'可查看已授权的项目资料，业务操作由对应负责人办理。',tab:'overview'}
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
      this.tab = this.project.id ? authorizedProjectSpaceTab(value, this.info) : projectSpaceTab(value)
    }
  },
  mounted() {
    this.tab = projectSpaceTab(this.$route.query.tab)
    this.load()
  },
  methods: {
    statusInfo, projectLifecycleStatus, recruitmentStageInfo,
    async openLaunch(){if(!this.info.launch?.canSubmit)return this.$message.warning(this.info.launch?.reason||'当前不能提交项目办理');if(!(await this.checkModuleAction({module:'projects',action:'launch_submit',label:'提交项目办理'})))return;this.launchNote='';this.launchVisible=true},
    cancelLaunch(){if(!this.launchSaving)this.launchVisible=false},
    async submitLaunch(){if(this.launchSaving||!this.info.launch?.canSubmit)return;if(!this.info.launch.configured)return this.$message.warning('请先发布并启用“提交项目办理”的流程');this.launchSaving=true;try{const result=await this.submitConfiguredAction('launch_submit',{projectId:this.project.id,revision:this.project.revision,note:this.launchNote,title:'项目办理：'+this.project.name},'提交项目办理','projects');if(!result)return;this.launchVisible=false;this.$message.success('项目办理已提交，请按当前流程等待审批或办理');await this.load()}catch(error){if(!error.notified)this.$message.error(error.message||'提交失败，请刷新后重试')}finally{this.launchSaving=false}},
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
        this.tab = authorizedProjectSpaceTab(this.tab, this.info)
        this.memberIds = (this.project.members || []).filter(m => m.memberRole === 'collaborator').map(m => m.userId)
        if (!this.selectedId || !this.handovers.some(h => h.id === this.selectedId)) this.selectedId = this.latest?.id || null
        if (this.$route.query.intent) await this.openListIntent(version)
      } catch (e) {
        if (!e.notified) this.$message.error(e.message)
      } finally {
        if (version === this.requestVersion) this.loading = false
      }
    },
    async openListIntent(version) {
      const query = { ...this.$route.query }
      const intent = query.intent
      delete query.intent
      await this.$router.replace({ path: this.$route.path, query, hash: this.$route.hash })
      await this.$nextTick()
      if (version !== this.requestVersion || String(this.project.id) !== String(this.$route.params.id)) return
      if (intent === 'launch' && this.tab === 'overview') return this.openLaunch()
      if (intent === 'createJob' && this.tab === 'jobs' && this.info.canManageRecruitment) return this.$refs.jobsPanel?.editJob()
    },
    openHandover(id) {
      if (id) this.selectedId = id
      this.editing = null
      this.tab = 'handover'
      return this.changeTab('handover')
    },
    async manageHandover() {
      if (!(await this.checkModuleAction({ module: 'handovers', label: '查看项目交接' }))) return
      return this.$router.push({ path: '/delivery/handovers', query: { projectId: String(this.project.id), contractId: String(this.project.contractId) } })
    },
    runNextStep() {
      if(this.nextStep.action==='launch')return this.openLaunch()
      if (this.nextStep.action === 'settings') {
        this.settingsVisible = true
        return
      }
      if (this.nextStep.tab === 'handover') return this.manageHandover()
      this.tab = this.nextStep.tab
      return this.changeTab(this.tab)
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
    selectVersion() {
      this.editing = null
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
