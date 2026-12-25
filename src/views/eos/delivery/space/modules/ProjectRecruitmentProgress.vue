<template>
  <div><a-alert type="info" show-icon message="当前为项目招聘进度的只读视图，展示本项目关联岗位的候选人进度。" /><a-table :loading="loading" :data-source="rows" row-key="id" :pagination="{ pageSize: 10 }" size="small"><a-table-column title="候选人" data-index="talentName" /><a-table-column title="项目岗位" data-index="jobTitle" /><a-table-column title="当前阶段"><template slot-scope="_, row"><a-tag>{{ stages[row.stage] || row.stage }}</a-tag></template></a-table-column><a-table-column title="招聘顾问" data-index="consultantName" /><a-table-column title="推荐时间" data-index="submittedDate" /><a-table-column title="实际入职日期" data-index="actualEntryDate" /></a-table></div>
</template>
<script>
import { workforceRequest } from '/src/api/eos/delivery/index.js'
export default {
  name: 'ProjectRecruitmentProgress', props: { project: { type: Object, required: true } },
  data: () => ({ loading: false, rows: [], stages: { recommended: '已推荐', feedback: '客户反馈', interview: '面试中', offer: 'Offer', entry: '待入职', entered: '已入职', guarantee: '保证期', completed: '已完成', exited: '已离职', rejected: '未通过', withdrawn: '已撤回' } }),
  mounted() { this.load() },
  methods: { async load() { this.loading = true; try { this.rows = (await workforceRequest(this.project.id, '/recruitment-progress')).data || [] } finally { this.loading = false } } }
}
</script>
