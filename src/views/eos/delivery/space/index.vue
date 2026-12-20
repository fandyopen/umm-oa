<template>
  <a-spin :spinning="loading">
    <div v-if="project.id" class="project-space">
      <div class="heading">
        <div>
          <a @click="$router.push('/delivery/projects')"><a-icon type="left" /> 项目总览</a>
          <h1>
            {{ project.name }} <a-tag :color="project.status === 'active' ? 'green' : 'orange'">{{ statusLabel }}</a-tag
            ><a-tag color="blue">{{ project.serviceTypeLabel || '待选择项目服务类型' }}</a-tag>
          </h1>
          <p>{{ project.customerName }} · {{ project.code }}　销售负责人：{{ project.salesName || '未指定' }}　项目负责人：{{ project.managerName || '未指定' }}</p>
        </div>
        <a-space
          ><a-button v-if="info.canEditProject" icon="setting" @click="settingsVisible = true">修改项目</a-button><a-button :loading="loading" @click="load">刷新</a-button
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
          <span>项目外包人员</span><strong>{{ project.projectEmployeeCount || 0 }} 人</strong>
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
            <p v-if="confirmed">销售提交：{{ confirmed.submitName }} · {{ confirmed.submitTime }}　接收确认：{{ confirmed.confirmedName }} · {{ confirmed.confirmedTime }}</p>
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
          <a-form-model v-if="editing" layout="vertical">
            <a-row :gutter="20"
              ><a-col :md="12" :xs="24"
                ><a-form-model-item label="客户／合同"><a-input :value="project.customerName + ' / ' + project.contractName" disabled /></a-form-model-item></a-col
              ><a-col :md="12" :xs="24"
                ><a-form-model-item label="项目服务类型" required
                  ><a-select v-model="editing.serviceType" show-search option-filter-prop="children"
                    ><a-select-option v-for="t in serviceTypes" :key="t.value" :value="t.value">{{ t.label }}</a-select-option></a-select
                  ></a-form-model-item
                ></a-col
              ><a-col :md="12" :xs="24"
                ><a-form-model-item label="服务地点"><a-input v-model="editing.location" :max-length="200" /></a-form-model-item></a-col
              ><a-col :md="12" :xs="24"
                ><a-form-model-item label="客户行业"><a-input v-model="editing.industry" :max-length="200" /></a-form-model-item></a-col
            ></a-row>
            <a-form-model-item label="服务岗位及初始人数"
              ><a-table :data-source="editing.positions" :pagination="false" size="small" :row-key="(_, i) => i"
                ><a-table-column title="服务岗位"
                  ><template slot-scope="_, r"><a-input v-model="r.name" placeholder="岗位名称，不创建招聘JD" /></template></a-table-column
                ><a-table-column title="初始人数" :width="130"
                  ><template slot-scope="_, r"><a-input-number v-model="r.count" :min="0" :precision="0" /></template></a-table-column
                ><a-table-column title="服务地点"
                  ><template slot-scope="_, r"><a-input v-model="r.location" /></template></a-table-column
                ><a-table-column title="备注"
                  ><template slot-scope="_, r"><a-input v-model="r.remark" /></template></a-table-column
                ><a-table-column title="操作" :width="70"
                  ><template slot-scope="_, r, i"><a @click="editing.positions.splice(i, 1)">移除</a></template></a-table-column
                ></a-table
              ><a-button icon="plus" @click="editing.positions.push({ name: '', count: 0, location: '', remark: '' })">添加服务岗位</a-button></a-form-model-item
            >
            <a-row :gutter="20"
              ><a-col v-for="f in dateFields" :key="f[0]" :md="12" :xs="24"
                ><a-form-model-item :label="f[1]"
                  ><a-select v-model="editing[f[0] + 'MonthOffset']" style="width: 90px"><a-select-option :value="0">当月</a-select-option><a-select-option :value="1">次月</a-select-option></a-select
                  ><span> 每月 </span><a-input-number v-model="editing[f[0] + 'Day']" :min="1" :max="31" :precision="0" /><span> 日（小月按月末）</span></a-form-model-item
                ></a-col
              ></a-row
            >
            <a-row :gutter="20"
              ><a-col v-for="f in notes" :key="f[0]" :md="12" :xs="24"
                ><a-form-model-item :label="f[1]"><a-textarea v-model="editing[f[0]]" :rows="3" :max-length="4000" placeholder="选填" /></a-form-model-item></a-col
            ></a-row>
            <a-space><a-button :loading="busy" type="primary" @click="save">保存交接草稿</a-button><a-button @click="editing = null">取消编辑</a-button></a-space>
          </a-form-model>
          <template v-else-if="selected"
            ><handover-view :data="selected.data" :project="project" /><a-space class="notice"
              ><a-button v-if="editable(selected)" @click="editing = clone(selected.data)">修改草稿</a-button
              ><a-button v-if="editable(selected) && info.canSubmitHandover" type="primary" :loading="busy" @click="submitHandover">提交交接</a-button
              ><a-button v-if="selected.status === 'submitted' && info.canConfirmHandover" type="primary" @click="confirmHandover">确认接收并锁定</a-button
              ><a-button v-if="selected.status === 'submitted' && canWithdraw" @click="withdraw">撤回交接</a-button
              ><a-button v-if="selected.status === 'approving' && canWithdraw" @click="withdrawApproval">撤回审批</a-button></a-space
            >
            <p>销售提交：{{ selected.submitName || '—' }} · {{ selected.submitTime || '—' }}　接收确认：{{ selected.confirmedName || '—' }} · {{ selected.confirmedTime || '—' }}</p></template
          ><a-empty v-else description="尚未填写首次交接表" />
        </a-tab-pane>
        <a-tab-pane key="people" tab="人员台账"
          ><project-workforce
            v-if="tab === 'people' && info.canViewPeople"
            :project="project"
            :service-positions="(confirmed?.data || latest?.data || {}).positions || []"
            :project-read-only="!info.writable"
            space-mode
            @changed="load" /><a-alert v-else-if="!info.canViewPeople" message="人员资料按项目员工权限开放，请联系管理员授权。" /><project-monthly-payroll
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
          ><p>内部协作成员。外包员工请在“人员台账”维护。</p>
          <a-descriptions bordered size="small"
            ><a-descriptions-item label="销售负责人">{{ project.salesName || '—' }}</a-descriptions-item
            ><a-descriptions-item label="项目负责人">{{ project.managerName || '未指定' }}</a-descriptions-item></a-descriptions
          ><a-select v-if="info.canManageMembers" v-model="memberIds" mode="multiple" show-search option-filter-prop="children" style="width: 100%; margin: 16px 0" placeholder="选择内部协作人员"
            ><a-select-option v-for="u in info.internalPeople || []" :key="u.id" :value="u.id">{{ u.name }} · {{ u.deptName }}</a-select-option></a-select
          ><a-button v-if="info.canManageMembers" type="primary" @click="saveMembers">保存协作成员</a-button
          ><a-table :data-source="project.members || []" row-key="userId" :pagination="false" size="small"
            ><a-table-column title="成员" data-index="userName" /><a-table-column title="项目分工"
              ><template slot-scope="_, m">{{ m.memberRole === 'collaborator' ? '内部协作' : '负责人' }}</template></a-table-column
            ></a-table
          ></a-tab-pane
        >
      </a-tabs>
      <a-collapse v-if="info.canViewPeople && Number(info.legacyFormCount)>0" class="notice" @change="legacyOpened = true"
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
import FinanceStatements from '../../crm/finance/statements.vue'
import ProjectSettingsDialog from './modules/ProjectSettingsDialog.vue'
import LegacyProjectForms from './modules/LegacyProjectForms.vue'
import { projectSpaceTab, projectSpaceStep } from '/src/utils/projectSpace.js'
export default {
  name: 'DeliveryProjectSpace',
  components: { ATimeline: Timeline, ATimelineItem: Timeline.Item, AEmpty: Empty, ProjectWorkforce, ProjectMonthlyPayroll, HandoverView, FinanceStatements, ProjectSettingsDialog, LegacyProjectForms },
  mixins: [withModuleContexts({ projects: { component: 'eos/delivery/projects/index' }, payroll: { component: 'enterprise/hr/payroll' } })],
  data: () => ({
    loading: false,
    busy: false,
    info: {},
    settingsVisible: false,
    legacyOpened: false,
    requestVersion: 0,
    tab: 'overview',
    selectedId: null,
    editing: null,
    memberIds: [],
    states: { draft: '草稿', submitted: '待项目负责人确认', approving: '审批中', rejected: '已退回', withdrawn: '已撤回', confirmed: '已确认并锁定' },
    dateFields: [
      ['collection', '约定收款日'],
      ['payroll', '约定发薪日']
    ],
    notes: [
      ['socialInsurance', '社保购买说明'],
      ['housingFund', '公积金购买说明'],
      ['commercialInsurance', '商保购买说明'],
      ['settlementNote', '回款周期／结算约定'],
      ['invoiceNote', '开票约定补充'],
      ['requirements', '项目需求摘要'],
      ['agreements', '项目关键约定'],
      ['risks', '风险提示'],
      ['remark', '备注'],
      ['changeSummary', '本次变更说明']
    ]
  }),
  computed: {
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
      this.selectedId = null
      this.editing = null
      this.load()
    },
    '$route.query.tab'(value) {
      this.tab = projectSpaceTab(value, this.info.financeVisible)
    }
  },
  mounted() {
    this.tab = projectSpaceTab(this.$route.query.tab)
    this.load()
  },
  methods: {
    clone(v) {
      return JSON.parse(JSON.stringify(v || {}))
    },
    api(path, method = 'get', data) {
      return workforceRequest(this.$route.params.id, path, method, data)
    },
    async load() {
      const version = ++this.requestVersion
      this.loading = true
      try {
        const response = await this.api('/space')
        if (version !== this.requestVersion) return
        this.info = response.data
        this.tab = projectSpaceTab(this.tab, this.info.financeVisible)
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
      this.changeTab('handover')
    },
    runNextStep() {
      if (this.nextStep.action === 'settings') {
        this.settingsVisible = true
        return
      }
      if (this.nextStep.tab === 'handover' && !this.latest && this.info.canEditHandover) this.newDraft()
      else {
        this.tab = this.nextStep.tab
        if (this.tab === 'handover') this.selectedId = this.latest?.id || null
      }
      this.changeTab(this.tab)
    },
    changeTab(tab) {
      this.$router.replace({ path: this.$route.path, query: { ...this.$route.query, tab } })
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
