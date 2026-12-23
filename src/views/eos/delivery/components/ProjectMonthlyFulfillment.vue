<template>
  <div>
    <a-alert type="info" show-icon message="按月份记录本项目服务办理情况。本月完成后项目继续履约，客户账单、开票与回款分别办理。" />
    <div class="monthly-tools">
      <a-button v-if="info.canManage" type="primary" icon="plus" @click="edit()">新增月度履约</a-button>
      <a-month-picker v-model="month" value-format="YYYY-MM" placeholder="全部月份" />
      <a-select v-model="status" allow-clear placeholder="全部办理状态" style="width:160px"><a-select-option v-for="(label,key) in states" :key="key" :value="key">{{ label }}</a-select-option></a-select>
      <a-button :loading="loading" @click="load">刷新</a-button>
    </div>
    <a-table :data-source="filteredRows" row-key="id" :loading="loading" :pagination="{pageSize:10}" :scroll="{x:850}">
      <a-table-column title="履约月份" data-index="serviceMonth" :width="120" />
      <a-table-column title="本月状态" :width="140"><template slot-scope="_,r"><a-tag :color="r.status==='completed'?'green':r.status==='approving'?'blue':'orange'">{{ states[r.status] }}</a-tag><pending-workflow :record="r" /></template></a-table-column>
      <a-table-column title="服务事项" :width="250"><template slot-scope="_,r"><div v-for="service in services(r.details.services)" :key="service.key">{{ service.label }}：{{ service.key==='payrollService' ? r.payrollProgress?.label || '待核对' : r.details.checks[service.key] ? '已办理' : '待办理' }}</div><span v-if="!services(r.details.services).length">按项目约定提供服务</span></template></a-table-column>
      <a-table-column title="完成确认" :width="180"><template slot-scope="_,r">{{ r.completedName || '—' }}<small>{{ r.completedTime || '' }}</small></template></a-table-column>
      <a-table-column title="操作" :width="180"><template slot-scope="_,r"><a-space><a @click="edit(r)">{{ info.canManage && editable(r) ? '修改' : '查看' }}</a><a v-if="info.canComplete && editable(r)" @click="complete(r)">确认本月完成</a><a v-if="r.workflowRequestId" @click="openApproval(r)">流程记录</a></a-space></template></a-table-column>
    </a-table>
    <a-modal :visible="!!editing" title="月度履约办理" :confirm-loading="saving" :ok-button-props="{props:{disabled:readOnly}}" @ok="save" @cancel="editing=null">
      <a-form-model v-if="editing" layout="vertical">
        <a-form-model-item label="履约月份" required><a-month-picker v-model="editing.serviceMonth" value-format="YYYY-MM" :disabled="!!editing.id" /></a-form-model-item>
        <a-form-model-item label="服务办理情况"><div v-for="service in services(editing.services)" :key="service.key" class="service-item"><span v-if="service.key==='payrollService'">代发工资：{{ editing.payrollProgress?.label || '保存后读取本月工资核对及发放结果' }}</span><a-checkbox v-else v-model="editing.checks[service.key]" :disabled="readOnly">{{ service.label }}已办理</a-checkbox></div><p v-if="!services(editing.services).length">本月按项目约定提供服务，完成后登记确认。</p><small>工资实际发放结果由财务登记，提交人事核对不代表已经发放。</small></a-form-model-item>
        <a-form-model-item label="办理说明"><a-textarea v-model="editing.remark" :rows="3" :max-length="4000" :disabled="readOnly" placeholder="选填" /></a-form-model-item>
      </a-form-model>
      <template slot="footer"><a-button @click="editing=null">关闭</a-button><a-button v-if="!readOnly" type="primary" :loading="saving" @click="save">保存办理情况</a-button></template>
    </a-modal>
  </div>
</template>
<script>
import { workforceRequest } from '/src/api/eos/delivery/index.js'
import { withModuleContexts } from '/src/utils/moduleContext.js'
import { previousServiceMonth } from '../../crm/finance/statement.js'
import { projectPayrollMonth } from '/src/utils/projectSpace.js'
import BusDetail from '../../todoItem/todo/busDetail.vue'
const serviceLabels = { payrollService:'代发工资', socialInsuranceService:'代缴社保', housingFundService:'代缴公积金', commercialInsuranceService:'商业保险' }
export default {
  props: { project: { type:Object, required:true } },
  mixins:[withModuleContexts({projects:{component:'eos/delivery/projects/index'},approvals:{component:'eos/todoItem/approvals/index'}})],
  data:()=>({info:{rows:[]},loading:false,saving:false,editing:null,month:undefined,status:undefined,states:{pending:'待办理',approving:'确认中',completed:'本月已完成',rejected:'已退回',withdrawn:'已撤回'}}),
  computed:{filteredRows(){return this.info.rows.filter(r=>(!this.month||r.serviceMonth===this.month)&&(!this.status||r.status===this.status))},readOnly(){return !this.info.canManage||!!this.editing&&!this.editable(this.editing)}},
  mounted(){this.load()},
  methods:{
    editable(row){return ['pending','rejected','withdrawn'].includes(row.status)},
    services(config={}){return Object.entries(serviceLabels).filter(([key])=>config[key]).map(([key,label])=>({key,label}))},
    async load(){this.loading=true;try{this.info=(await workforceRequest(this.project.id,'/monthly-fulfillments')).data}finally{this.loading=false}},
    edit(row){this.editing=row?{...row,services:row.details.services,checks:{...row.details.checks},remark:row.details.remark}:{status:'pending',serviceMonth:projectPayrollMonth(this.project,previousServiceMonth()),services:this.info.services,checks:{},remark:''}},
    async save(){if(this.saving||this.readOnly)return;if(!this.editing.serviceMonth)return this.$message.warning('请选择履约月份');this.saving=true;try{await workforceRequest(this.project.id,'/monthly-fulfillments','post',this.editing);this.editing=null;await this.load();this.$emit('changed')}finally{this.saving=false}},
    complete(row){this.$antdconfirm({title:`确认${row.serviceMonth}履约完成？`,content:'仅确认该月份的服务事项已完成，整个项目继续履约。按已配置流程审批或直接生效。',onOk:async()=>{const response=await this.submitConfiguredAction('month_complete',{projectId:this.project.id,fulfillmentId:row.id,revision:row.revision,title:`${this.project.name} ${row.serviceMonth}月度履约确认`},'确认本月履约完成','projects');if(response){this.$message.success(response.data.status==='pendingApproval'?'已提交本月履约确认':'本月履约已完成，项目继续履约');await this.load();this.$emit('changed')}}})},
    async openApproval(row){const {data:task}=await workforceRequest(this.project.id,'/monthly-fulfillments/'+row.id+'/task');this.$createAntdDrawer({drawerProps:{title:'月度履约确认流程',width:'min(1100px,96vw)'},content:{template:BusDetail,props:{todoItem:task,row:task.form||{},detailCompName:'WorkflowActionTodoDetail',isOnlyShowProcess:!task.canApprove&&!task.canHandle},on:{getList:()=>this.load()}}})}
  }
}
</script>
<style scoped>.monthly-tools{display:flex;gap:12px;flex-wrap:wrap;margin:16px 0}.service-item{margin-bottom:10px}small{display:block;color:#8590a2}</style>
