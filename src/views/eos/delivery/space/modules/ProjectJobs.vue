<template>
  <div>
    <a-alert type="info" show-icon message="项目岗位与职位管理共用同一份 JD。需求确认通过后分配招聘人员，再到招聘进度确认实际入职。" />
    <div class="toolbar">
      <a-button v-if="canManage && showModuleAction('jobs', 'add')" type="primary" icon="plus" @click="editJob()">新建项目岗位 JD</a-button>
      <a-button v-if="canManage" @click="openLink">关联已有职位</a-button>
      <a-button v-if="canAssign" @click="openAssignment">{{ project.ownerUserId ? '调整交付分配' : '分配招聘交付人员' }}</a-button>
      <a-button v-if="project.canAccept" type="primary" @click="accept">确认接单</a-button>
    </div>
    <p>需求 {{ project.headcount || 0 }} 人，已入职 {{ project.hired || 0 }} 人，保证期通过 {{ project.guaranteed || 0 }} 人。交付负责人：{{ project.ownerName || '待分配' }}</p>
    <a-table :data-source="jobs" row-key="id" size="small" :pagination="{ pageSize: 10 }">
      <a-table-column title="项目岗位"
        ><template slot-scope="_, j"
          ><strong>{{ j.title }}</strong
          ><small>{{ j.code }}</small></template
        ></a-table-column
      >
      <a-table-column title="需求人数" data-index="headcount" /><a-table-column title="需求确认"
        ><template slot-scope="_, j"
          ><a-tag :color="j.demandStatus === 'approved' ? 'green' : 'orange'">{{ demandStates[j.demandStatus] || j.demandStatus }}</a-tag><pending-workflow :record="j" /></template
        ></a-table-column
      >
      <a-table-column title="执行负责人"
        ><template slot-scope="_, j">{{ j.ownerName || '待分配' }}<small>{{ Number(j.customAssignment) === 1 ? '单独指定' : '跟随项目团队' }}</small></template></a-table-column
      >
      <a-table-column title="招聘成果"
        ><template slot-scope="_, j"
          >推荐 {{ j.recommended || 0 }} · 入职 {{ j.hired || 0 }}<small>保证期通过 {{ j.guaranteed || 0 }}</small></template
        ></a-table-column
      >
      <a-table-column title="操作"
        ><template slot-scope="_, j"
          ><div class="actions">
            <a v-if="canManage && ['draft', 'rejected', 'withdrawn'].includes(j.demandStatus) && showModuleAction('jobs', 'edit')" @click="editJob(j)">修改 JD</a
            ><a v-if="canManage && ['draft', 'rejected', 'withdrawn'].includes(j.demandStatus) && showModuleAction('jobs', 'demand')" @click="confirmDemand(j)">提交需求确认</a
            ><a v-if="canViewPipeline" @click="$emit('pipeline', j.id)">招聘进度</a><a v-if="showModuleAction('jobs')" @click="openGlobal(j)">{{ j.demandStatus === 'approved' ? '查看／变更需求' : '查看职位' }}</a
            ><a v-if="canAssignJob(j)" @click="openJobAssignment(j)">单独分配负责人</a><a v-if="canAssignJob(j) && Number(j.customAssignment) === 1" @click="restoreAssignment(j)">恢复跟随项目</a
            ><a v-if="!readOnly && showModuleAction('projects', 'unlink_job') && !Number(j.activeCandidates) && !Number(j.hired)" @click="unlink(j)">解除关联</a>
          </div></template
        ></a-table-column
      >
    </a-table>
    <a-modal :visible="!!editor" :title="editor?.id ? '修改项目岗位 JD' : '新建项目岗位 JD'" :footer="null" width="min(760px,96vw)" :body-style="{ maxHeight: '75vh', overflow: 'auto' }" @cancel="editor = null"
      ><recruitment-form
        v-if="editor"
        :key="editor.id || 'new'"
        :fields="editor.fields"
        :initial="editor.initial"
        :saving="busy"
        hint="自动绑定当前项目、客户和合同。保存草稿后继续提交需求确认。"
        @submit="saveJob"
        @cancel="editor = null"
    /></a-modal>
    <a-modal :visible="linkVisible" title="关联已有招聘职位" :confirm-loading="busy" @cancel="linkVisible = false" @ok="linkJob"
      ><a-select v-model="linkId" show-search option-filter-prop="children" style="width: 100%" placeholder="选择同一客户及合同下未关联的职位"
        ><a-select-option v-for="j in available" :key="j.id" :value="j.id">{{ j.title }} · {{ j.code }}</a-select-option></a-select
      >
      <p v-if="!available.length">暂无可关联职位，可在当前项目直接新建 JD。</p></a-modal
    >
    <a-modal :visible="assignVisible" :title="assignmentJob ? '单独分配职位负责人' : '分配招聘交付人员'" width="min(1050px,96vw)" :body-style="{ maxHeight: '70vh', overflow: 'auto' }" :confirm-loading="busy" @cancel="assignVisible = false" @ok="assign"
      ><p v-if="assignmentJob">仅调整当前职位分工，保留项目主负责人、接单状态及已有候选人的顾问与提成归属。</p><delivery-people v-if="assignVisible" v-model="ownerId" selectable /><a-select v-if="!assignmentJob" v-model="collaborators" mode="multiple" style="width: 100%; margin-top: 16px" placeholder="内部协作人员（选填）"
        ><a-select-option v-for="u in people" :key="u.id" :value="u.id" :disabled="u.id === ownerId">{{ u.name }}</a-select-option></a-select
      ></a-modal
    >
  </div>
</template>
<script>
import { withModuleContexts } from '/src/utils/moduleContext.js'
import { deliveryRequest } from '/src/api/eos/delivery/index.js'
import { recruitmentRequest } from '/src/api/eos/recruitment/index.js'
import RecruitmentForm from '../../../recruitment/components/RecruitmentForm.vue'
import { jobFields } from '../../../recruitment/shared.js'
import DeliveryPeople from '../../components/DeliveryPeople.vue'
export default {
  name: 'ProjectJobs',
  components: { RecruitmentForm, DeliveryPeople },
  props: { project: { type: Object, required: true }, canManage: Boolean, canViewPipeline: Boolean, personal: Boolean, readOnly: Boolean },
  mixins: [withModuleContexts({ projects: { component: 'eos/delivery/projects/index' }, jobs: { component: 'eos/recruitment/jobs/index' }, my: { component: 'eos/recruitment/myProjects/index' } })],
  data: () => ({
    editor: null,
    busy: false,
    available: [],
    linkVisible: false,
    linkId: undefined,
    assignVisible: false,
    assignmentJob: null,
    ownerId: undefined,
    collaborators: [],
    people: [],
    demandStates: { draft: '待提交', pending: '审批中', approved: '已确认', rejected: '已退回', withdrawn: '已撤回' }
  }),
  computed: {
    jobs() {
      return (this.project.jobs || []).filter(j => j.jobKind !== 'service')
    },
    canAssign() {
      return !this.readOnly && this.showModuleAction('projects', 'assign') && this.project.readyForAssignment
    }
  },
  methods: {
    async editJob(row) {
      if (this.busy) return
      if (!(await this.checkModuleAction({ module: 'jobs', action: row ? 'edit' : 'add', label: '维护项目岗位' }))) return
      const options = (await recruitmentRequest('/options')).data || {}
      const source = row ? (await recruitmentRequest('/jobs/' + row.id)).data : {}
      options.customers = [{ id: this.project.customerId, name: this.project.customerName }]
      options.contracts = [{ id: this.project.contractId, customerId: this.project.customerId, name: this.project.contractName }]
      this.editor = {
        id: row?.id,
        fields: jobFields(options).map(f => ({ ...f, disabled: ['customerId', 'contractId'].includes(f.key) })),
        initial: {
          headcount: 1,
          salaryMin: 0,
          salaryMax: 0,
          cycleDays: 30,
          minRecommendations: 3,
          feedbackDays: 3,
          targetDate: this.project.targetDate,
          ownerUserId: this.project.managerUserId || options.currentUserId,
          collaborators: [],
          ...source,
          customerId: this.project.customerId,
          contractId: this.project.contractId
        }
      }
    },
    async saveJob(fields) {
      if (this.busy) return
      this.busy = true
      try {
        const row = this.editor
        await recruitmentRequest('/jobs' + (row.id ? '/' + row.id : ''), row.id ? 'put' : 'post', {
          ...fields,
          ...(!row.id ? { projectId: this.project.id, projectRevision: this.project.revision } : { revision: row.initial.revision })
        })
        this.editor = null
        this.$message.success('JD 已保存，请继续完成需求确认')
        this.$emit('changed')
      } finally {
        this.busy = false
      }
    },
    async confirmDemand(j) {
      const r = await this.submitConfiguredAction('demand', { entityId: j.id, revision: j.revision, title: '项目岗位需求确认：' + j.title }, '提交需求确认', 'jobs')
      if (r) {
        this.$message.success(r.data.status === 'pendingApproval' ? '已提交需求审批' : '岗位需求已确认')
        this.$emit('changed')
      }
    },
    async openLink() {
      const r = await deliveryRequest('/projects/' + this.project.id + '/available-jobs')
      this.available = r.data || []
      this.linkId = undefined
      this.linkVisible = true
    },
    async linkJob() {
      if (!this.linkId || this.busy) return
      this.busy = true
      try {
        const r = await this.submitConfiguredAction('jobs', { projectId: this.project.id, revision: this.project.revision, operation: 'link', jobId: this.linkId }, '关联项目岗位', 'projects')
        if (r) {
          this.linkVisible = false
          this.$emit('changed')
        }
      } finally {
        this.busy = false
      }
    },
    unlink(j) {
      this.$antdconfirm({
        title: '解除尚无招聘记录的岗位关联？',
        onOk: async () => {
          await this.submitConfiguredAction('unlink_job', { projectId: this.project.id, revision: this.project.revision, jobId: j.id, operation: 'unlink' }, '解除岗位关联', 'projects')
          this.$emit('changed')
        }
      })
    },
    async openAssignment() {
      this.assignmentJob = null
      this.ownerId = this.project.ownerUserId || undefined
      this.collaborators = (this.project.members || []).filter(m => m.memberRole === 'collaborator').map(m => m.userId)
      this.people = (await deliveryRequest('/people', { pageSize: 200 })).rows || []
      this.assignVisible = true
    },
    canAssignJob(job) {
      return !this.readOnly && this.showModuleAction('projects', 'assign_job') && Number(this.project.ownerUserId) > 0 && ['pending', 'active', 'guarantee'].includes(this.project.status) && !['closed', 'completed', 'deleted'].includes(job.status)
    },
    openJobAssignment(job) {
      if (!this.canAssignJob(job)) return
      this.assignmentJob = job
      this.ownerId = job.ownerUserId || undefined
      this.assignVisible = true
    },
    restoreAssignment(job) {
      this.$antdconfirm({
        title: '恢复职位跟随项目团队？',
        content: '保留已有候选人的顾问与提成归属，后续该职位随项目团队移交。',
        onOk: async () => {
          const r = await this.submitConfiguredAction('assign_job', { projectId: this.project.id, revision: this.project.revision, operation: 'assign', assignmentMode: 'project', jobId: job.id, jobRevision: job.revision }, '恢复职位跟随项目', 'projects')
          if (r) this.$emit('changed')
        }
      })
    },
    async assign() {
      if (!this.ownerId || this.busy) return
      this.busy = true
      try {
        const job = this.assignmentJob
        const r = await this.submitConfiguredAction(
          job ? 'assign_job' : 'assign',
          { projectId: this.project.id, revision: this.project.revision, ownerUserId: this.ownerId, ...(job ? { operation: 'assign', assignmentMode: 'individual', jobId: job.id, jobRevision: job.revision } : { collaborators: this.collaborators.filter(id => id !== this.ownerId) }) },
          '分配项目招聘人员',
          'projects'
        )
        if (r) {
          this.assignVisible = false
          this.$emit('changed')
        }
      } finally {
        this.busy = false
      }
    },
    accept() {
      this.$antdconfirm({
        title: '确认接单并开始招聘交付？',
        onOk: async () => {
          await this.submitConfiguredAction('accept', { projectId: this.project.id, revision: this.project.revision }, '确认项目接单', this.personal ? 'my' : 'projects')
          this.$emit('changed')
        }
      })
    },
    openGlobal(j) {
      this.$router.push({ path: '/delivery/jobs', query: { recordId: String(j.id) } })
    }
  }
}
</script>
<style scoped>
.toolbar,
.actions {
  display: flex;
  gap: 12px;
  flex-wrap: wrap;
  margin: 16px 0;
}
.actions {
  margin: 0;
}
small {
  display: block;
  color: #8590a2;
}
</style>
