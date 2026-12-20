<template>
  <span><a-button @click="open">生成项目工资</a-button><a-modal :body-style="{ maxHeight: '65vh', overflowY: 'auto' }" :style="{ top: '24px' }" :visible="visible" title="接收项目工资资料" :footer="null" width="min(960px,96vw)" @cancel="visible=false"><a-alert class="tw-mb-4" type="info" show-icon message="展示项目空间提交的月度工资资料与历史生效表单。资料有误可退回项目调整；生成草稿后在人事核对，再审批、发放并发布工资条。" /><a-table :data-source="rows" :loading="loading" :row-key="row=>(row.sourceKind||'legacy')+row.id" :pagination="{ pageSize: 8 }"><a-table-column title="客户" data-index="customerName" /><a-table-column title="项目" data-index="projectName" /><a-table-column title="月份" data-index="serviceMonth" /><a-table-column title="核定实发合计"><template slot-scope="_, r">{{ money(r.netAmount) }}</template></a-table-column><a-table-column title="创建时间" data-index="createTime" :width="170"><template slot-scope="value">{{ value ? String(value).replace('T', ' ').slice(0, 19) : '—' }}</template></a-table-column><a-table-column title="操作"><template slot-scope="_,r"><a-button type="link" :loading="busy===r.id" :disabled="!!busy" @click="generate(r)">生成工资草稿</a-button><a-button v-if="r.sourceKind==='space'" type="link" :disabled="!!busy" @click="reject(r)">退回项目调整</a-button></template></a-table-column></a-table></a-modal></span>
</template>
<script>
import { deliveryRequest, workforceRequest } from '/src/api/eos/delivery/index.js'
import { money } from './hrShared.js'
export default {
  name:'ProjectPayrollSources',data:()=>({visible:false,loading:false,busy:0,rows:[]}),
  methods:{
    money,
    async open(){this.visible=true;this.loading=true;try{const [space,legacy]=await Promise.all([deliveryRequest('/payroll-space-sources'),deliveryRequest('/payroll-service-forms')]);this.rows=[...(space.data||[]),...(legacy.data||[])]}catch(e){this.$message.error(e.message)}finally{this.loading=false}},
    reject(row){this.$antdconfirm({title:'退回项目调整本月工资？',content:'退回后项目人员可以修改并重新提交。',onOk:async()=>{this.busy=row.id;try{await workforceRequest(row.projectId,'/payroll-sources/'+row.id+'/return','post',{revision:row.revision});await this.open();this.$message.success('已退回项目调整')}finally{this.busy=0}}})},
    generate(row){this.$antdconfirm({title:'确认生成本项目本月工资草稿？',content:'项目空间工资按应发、个人扣款和个税承担方式生成；之后由人事核对并提交财务审批。历史来源保留原口径。',onOk:async()=>{this.busy=row.id;try{const path=row.sourceKind==='space'?'/payroll-sources/'+row.id+'/generate':'/service-forms/'+row.id+'/payroll';const {data}=await workforceRequest(row.projectId,path,'post',{revision:row.revision});this.visible=false;this.$emit('generated',data.payrollId)}finally{this.busy=0}}})}
  }
}
</script>
