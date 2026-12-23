<template>
  <div>
    <p>保留原服务表单及来源数据供查阅。新资料在交接表、人员台账及月度工资中分别维护，客户账单由财务独立登记。</p>
    <a-table :data-source="forms" row-key="id" :loading="loading" :pagination="{ pageSize: 10 }" size="small">
      <a-table-column title="服务月份" data-index="serviceMonth" /><a-table-column title="版本"
        ><template slot-scope="_, r">V{{ r.documentVersion || 1 }}</template></a-table-column
      ><a-table-column title="状态"
        ><template slot-scope="_, r">{{ states[r.status] || r.status }}<pending-workflow :record="r" /></template></a-table-column
      ><a-table-column title="创建时间" data-index="createTime" /><a-table-column title="操作"
        ><template slot-scope="_, r"><a @click="detail = r">查看原始资料</a><business-record-delete kind="service-form" :record="r" @deleted="detail = null; load()" /></template></a-table-column
      >
    </a-table>
    <a-modal :visible="!!detail" title="历史服务表单（只读）" width="min(1100px,96vw)" :body-style="{ maxHeight: '70vh', overflow: 'auto' }" :footer="null" @cancel="detail = null"
      ><project-service-form-details v-if="detail" :value="{ ...detail, projectName: project.name, customerName: project.customerName, contractName: project.contractName }"
    /></a-modal>
  </div>
</template>
<script>
import { workforceRequest } from '/src/api/eos/delivery/index.js'
import ProjectServiceFormDetails from '../../components/ProjectServiceFormDetails.vue'
export default {
  name: 'LegacyProjectForms',
  components: { ProjectServiceFormDetails },
  props: { project: { type: Object, required: true } },
  data: () => ({ loading: false, forms: [], detail: null, states: { draft: '历史草稿', approving: '历史审批中', rejected: '已退回', active: '已生效', completed: '已办理', void: '已作废' } }),
  mounted() {
    this.load()
  },
  methods: {
    async load() {
      this.loading = true
      try {
        this.forms = (await workforceRequest(this.project.id, '/service-forms')).data?.rows || []
      } finally {
        this.loading = false
      }
    }
  }
}
</script>
