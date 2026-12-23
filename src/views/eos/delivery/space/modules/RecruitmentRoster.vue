<template>
  <div>
    <a-alert type="info" show-icon message="这里只统计招聘流程已确认实际入职的人员，以及已确认派驻的本公司外包员工。推荐、面试、Offer及预计到岗不增加正式人员。客户聘用人员不进入本公司工资名单。" />
    <div class="tools"><a-button :loading="loading" @click="load">刷新台账</a-button><a-button v-if="canManage && employer === 'company'" type="primary" @click="openAssignment">派驻已有外包员工</a-button></div>
    <a-table :data-source="rows" :loading="loading" row-key="id" size="small" :pagination="{ pageSize: 10 }">
      <a-table-column title="人员"
        ><template slot-scope="_, r"
          >{{ r.staffName }}<small>{{ r.mobile }}</small
          ><small v-if="r.employeeNo">{{ r.employeeNo }}</small></template
        ></a-table-column
      >
      <a-table-column title="项目岗位" data-index="jobTitle" /><a-table-column title="实际入职／派驻" data-index="entryDate" />
      <a-table-column title="劳动关系"
        ><template slot-scope="_, r"
          ><a-tag :color="r.employmentEmployer === 'company' ? 'blue' : undefined">{{ r.employmentEmployer === 'company' ? '本公司聘用' : '客户聘用' }}</a-tag></template
        ></a-table-column
      >
      <a-table-column title="人员状态"
        ><template slot-scope="_, r"
          ><a-tag>{{ r.personnelStatus }}</a-tag
          ><small v-if="r.onboardingStatus === 'running'">增员审批中</small><pending-workflow :record="r" /></template
        ></a-table-column
      >
      <a-table-column title="操作"
        ><template slot-scope="_, r"
          ><a v-if="canManage && r.canOnboard" @click="onboard(r)">办理外包入职</a><a v-if="canManage&&!r.applicationId&&r.projectEmployeeId&&r.personnelStatus!=='已离场'" @click="ending=r;endDate=new Date().toLocaleDateString('sv-SE')">结束派驻</a><span v-if="!r.canOnboard">{{ r.projectEmployeeId ? '已关联员工档案' : r.employmentEmployer === 'client' ? '保留客户交付记录' : '—' }}</span></template
        ></a-table-column
      >
    </a-table>
    <a-modal :visible="!!ending" title="结束本项目派驻" :confirm-loading="busy" @cancel="ending=null" @ok="endAssignment"><p>只结束本项目关联，保留员工账号、劳动关系及历史工资。</p><a-date-picker v-model="endDate" value-format="YYYY-MM-DD" /></a-modal>
    <a-modal :visible="!!form" :title="form?.entryId ? '确认本公司外包入职' : '确认已有员工派驻'" :confirm-loading="busy" :body-style="{ maxHeight: '70vh', overflow: 'auto' }" @cancel="form = null" @ok="submit">
      <a-form-model v-if="form" layout="vertical">
        <template v-if="!form.entryId"
          ><a-input-search v-model="keyword" placeholder="输入完整手机号或员工编号查询" @search="lookup" /><a-select v-model="form.existingUserId" style="width: 100%; margin: 12px 0" placeholder="选择已存在的外包员工"
            ><a-select-option v-for="u in employees" :key="u.id" :value="u.id">{{ u.name }} · {{ u.phone }} · {{ u.employeeNo }}</a-select-option></a-select
          ><a-form-model-item label="派驻岗位" required><a-input v-model="form.positionName" :max-length="200" /></a-form-model-item
          ><a-form-model-item label="实际派驻日期" required><a-date-picker v-model="form.startDate" value-format="YYYY-MM-DD" /></a-form-model-item
        ></template>
        <p v-else>{{ form.name }} · {{ form.phone }}，实际入职日期 {{ form.startDate }}。人员身份与入职结果取自招聘流程。</p>
        <a-form-model-item label="归属外包部门" required
          ><a-select v-model="form.deptId" show-search option-filter-prop="children"
            ><a-select-option v-for="d in departments" :key="d.id" :value="d.id">{{ d.name }}</a-select-option></a-select
          ></a-form-model-item
        >
        <a-form-model-item :label="form.entryId ? '与本公司劳动合同开始日期' : '劳动合同开始日期（已有档案保持原值）'" :required="!!form.entryId"
          ><a-date-picker v-model="form.profile.contractStart" value-format="YYYY-MM-DD"
        /></a-form-model-item>
        <a-form-model-item label="劳动合同结束日期（选填）"><a-date-picker v-model="form.profile.contractEnd" value-format="YYYY-MM-DD" /></a-form-model-item>
        <template v-if="form.entryId"
          ><a-form-model-item label="收款户名（选填）"><a-input v-model="form.profile.accountName" /></a-form-model-item><a-form-model-item label="开户银行（选填）"><a-input v-model="form.profile.bankName" /></a-form-model-item
          ><a-form-model-item label="发薪账号（选填）"><a-input v-model="form.profile.bankAccount" /></a-form-model-item>
          <p>新账号自动生成员工编号并仅授予本人自助权限。首次登录密码由管理员在组织架构设置；完整员工资料由人事继续核对。</p></template
        >
      </a-form-model>
    </a-modal>
  </div>
</template>
<script>
import { workforceRequest } from '/src/api/eos/delivery/index.js'
import { withModuleContexts } from '/src/utils/moduleContext.js'
export default {
  name: 'RecruitmentRoster',
  props: { project: { type: Object, required: true }, canManage: Boolean },
  mixins: [withModuleContexts({ projects: { component: 'eos/delivery/projects/index' } })],
  data: () => ({ rows: [], employer: 'client', loading: false, busy: false, form: null,ending:null,endDate:'', departments: [], defaultDepartment: null, keyword: '', employees: [] }),
  mounted() {
    this.load()
  },
  methods: {
    api(path, method = 'get', data) {
      return workforceRequest(this.project.id, path, method, data)
    },
    async load() {
      this.loading = true
      try {
        const r = (await this.api('/recruitment-roster')).data
        this.rows = r.rows || []
        this.employer = r.employmentEmployer
      } catch (e) {
        if (!e.notified) this.$message.error(e.message)
      } finally {
        this.loading = false
      }
    },
    async options() {
      const r = (await this.api('/workforce/options')).data || {}
      this.departments = r.departments || []
      this.defaultDepartment = r.defaultDepartment?.id
    },
    async onboard(row) {
      await this.options()
      this.form = { entryId: row.id, name: row.staffName, phone: row.mobile, startDate: row.entryDate, deptId: this.defaultDepartment, profile: { contractStart: row.entryDate, accountName: row.staffName } }
    },
    async openAssignment() {
      await this.options()
      this.keyword = ''
      this.employees = []
      this.form = { deptId: this.defaultDepartment, startDate: new Date().toLocaleDateString('sv-SE'), positionName: '', profile: {} }
    },
    async lookup() {
      this.employees = (await this.api('/assignment-employees', 'get', { keyword: this.keyword })).data || []
      if (this.employees.length === 1) this.form.existingUserId = this.employees[0].id
      if (!this.employees.length) this.$message.info('未找到符合条件的外包员工，请核对完整手机号或编号')
    },
    async endAssignment(){if(!this.endDate||this.busy)return;this.busy=true;try{await this.api('/workforce/'+this.ending.projectEmployeeId+'/end','post',{revision:this.ending.employeeRevision,endDate:this.endDate});this.ending=null;await this.load();this.$emit('changed')}finally{this.busy=false}},
    async submit() {
      if (this.busy) return
      if (!this.form.deptId || (this.form.entryId && !this.form.profile.contractStart) || (!this.form.entryId && (!this.form.existingUserId || !this.form.positionName || !this.form.startDate)))
        return this.$message.warning('请补齐人员、归属部门和日期')
      this.busy = true
      try {
        const r = await this.submitConfiguredAction('recruit_staff', { ...this.form, projectId: this.project.id, title: '确认项目增员：' + this.project.name }, '确认项目增员', 'projects')
        if (!r) return
        this.form = null
        this.$message.success(r.data.status === 'pendingApproval' ? '增员已提交审批，通过后进入外包人员及工资流程' : '项目人员已确认关联')
        await this.load()
        this.$emit('changed')
      } finally {
        this.busy = false
      }
    }
  }
}
</script>
<style scoped>
.tools {
  display: flex;
  gap: 12px;
  margin: 16px 0;
}
small {
  display: block;
  color: #8590a2;
}
</style>
