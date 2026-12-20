<template>
  <span><a-button @click="open">生成项目工资</a-button><a-modal :body-style="{ maxHeight: '65vh', overflowY: 'auto' }" :style="{ top: '24px' }" :visible="visible" title="从生效服务表单生成项目工资" :footer="null" width="min(960px,96vw)" @cancel="visible=false"><a-alert class="tw-mb-4" type="info" show-icon message="这里只展示数据范围内、包含代发工资且尚未生成工资的生效服务表单。生成后在工资管理核对、提交审批、登记发放并发布工资条。" /><a-table :data-source="rows" :loading="loading" row-key="id" :pagination="{ pageSize: 8 }"><a-table-column title="客户" data-index="customerName" /><a-table-column title="项目" data-index="projectName" /><a-table-column title="月份" data-index="serviceMonth" /><a-table-column title="核定实发合计"><template slot-scope="_, r">{{ money(r.netAmount) }}</template></a-table-column><a-table-column title="创建时间" data-index="createTime" :width="170"><template slot-scope="value">{{ value ? String(value).replace('T', ' ').slice(0, 19) : '—' }}</template></a-table-column><a-table-column title="操作"><template slot-scope="_,r"><a-button type="link" :loading="busy===r.id" :disabled="!!busy" @click="generate(r)">生成工资草稿</a-button></template></a-table-column></a-table></a-modal></span>
</template>
<script>
import { deliveryRequest, workforceRequest } from '/src/api/eos/delivery/index.js'
import { money } from './hrShared.js'
export default {
  name:'ProjectPayrollSources',data:()=>({visible:false,loading:false,busy:0,rows:[]}),
  methods:{
    money,
    async open(){this.visible=true;this.loading=true;try{this.rows=(await deliveryRequest('/payroll-service-forms')).data||[]}catch(e){this.$message.error(e.message)}finally{this.loading=false}},
    generate(row){this.$antdconfirm({title:'确认生成本项目本月工资草稿？',content:'新表单按应发及个人扣款生成工资，历史表单保留核定实发；之后由人事核对并提交财务审批。',onOk:async()=>{this.busy=row.id;try{const {data}=await workforceRequest(row.projectId,'/service-forms/'+row.id+'/payroll','post',{revision:row.revision});this.visible=false;this.$emit('generated',data.payrollId)}finally{this.busy=0}}})}
  }
}
</script>
