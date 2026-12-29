<template>
  <div><a-alert type="info" show-icon message="当前为项目招聘进度的只读视图，展示本项目关联岗位的候选人进度。" /><a-table :loading="loading" :data-source="rows" row-key="id" :pagination="{ pageSize: 10 }" size="small"><a-table-column title="候选人" data-index="talentName" /><a-table-column title="项目岗位" data-index="jobTitle" /><a-table-column title="当前阶段"><template slot-scope="_, row"><a-tag>{{ stages[row.stage] || row.stage }}</a-tag><small v-if="applicationSubstate(row)">{{ applicationSubstate(row) }}</small></template></a-table-column><a-table-column title="招聘顾问" data-index="consultantName" /><a-table-column title="推荐时间" data-index="submittedDate" /><a-table-column title="实际入职日期" data-index="actualEntryDate" /></a-table></div>
</template>
<script>
import { stages, applicationSubstate } from '../../../recruitment/shared.js'
import { workforceRequest } from '/src/api/eos/delivery/index.js'
export default {
  name: 'ProjectRecruitmentProgress', props: { project: { type: Object, required: true } },
  data: () => ({ loading: false, rows: [], stages, applicationSubstate }),
  mounted() { this.load() },
  methods: { async load() { this.loading = true; try { this.rows = (await workforceRequest(this.project.id, '/recruitment-progress')).data || [] } finally { this.loading = false } } }
}
</script>
