<template>
  <div>
    <a-alert type="info" show-icon message="按月份记录本项目服务办理情况。本月履约完成后请财务登记客户月账单；人事根据已完成履约的员工工资资料生成工资。工资审批和发放不影响履约完成。" />
    <div class="monthly-tools">
      <a-button v-if="info.canManage" type="primary" icon="plus" @click="edit()">新增月度履约</a-button>
      <a-month-picker v-model="month" value-format="YYYY-MM" placeholder="全部月份" />
      <a-select v-model="status" allow-clear placeholder="全部办理状态" style="width:160px"><a-select-option v-for="(label,key) in states" :key="key" :value="key">{{ label }}</a-select-option></a-select>
      <a-button :loading="loading" @click="load">刷新</a-button>
    </div>
    <a-table :data-source="filteredRows" row-key="id" :loading="loading" :pagination="{pageSize:10}" :scroll="{x:850}">
      <a-table-column title="履约月份" data-index="serviceMonth" :width="120" />
      <a-table-column title="本月状态" :width="140"><template slot-scope="_,r"><a-tag :color="r.status==='completed'?'green':r.status==='approving'?'blue':'orange'">{{ states[r.status] }}</a-tag><pending-workflow :record="r" /></template></a-table-column>
      <a-table-column title="服务事项" :width="360"><template slot-scope="_,r"><div v-for="service in services(r.details.services)" :key="service.key" :class="{'unfinished-service': service.key==='payrollService' ? !r.payrollProgress?.done : !r.details.checks?.[service.key]}">{{ service.label }}：{{ service.key==='payrollService' ? r.payrollProgress?.label || '待核对' : r.details.checks?.[service.key] ? '已办理' : '待办理' }}<small v-if="service.key==='payrollService' && !r.payrollProgress?.done">{{ r.payrollProgress?.nextStep || '由项目负责人录入本月工资，再提交人事核对' }}</small></div><span v-if="!services(r.details.services).length">按项目约定提供服务</span></template></a-table-column>
      <a-table-column title="完成确认" :width="180"><template slot-scope="_,r">{{ r.completedName || '—' }}<small>{{ r.completedTime || '' }}</small><small v-if="r.status==='completed'">{{ r.nextStep }}</small></template></a-table-column>
      <a-table-column title="操作" :width="180"><template slot-scope="_,r"><a-space><a @click="edit(r)">{{ info.canManage && editable(r) ? '修改' : '查看' }}</a><a v-if="info.canComplete && editable(r)" @click="complete(r)">确认本月完成</a><a v-if="r.status==='completed' && !r.statementId && showModuleAction('finance','add')" @click="openBill(r)">生成客户月账单</a><a v-if="r.status==='completed' && r.statementId && showModuleAction('finance')" @click="openBill(r)">查看本月账单</a><a v-if="r.workflowRequestId" @click="openApproval(r)">流程记录</a></a-space></template></a-table-column>
    </a-table>
    <a-modal :visible="!!editing" title="月度履约办理" :confirm-loading="saving" :ok-button-props="{props:{disabled:readOnly}}" @ok="save" @cancel="editing=null">
      <a-form-model v-if="editing" layout="vertical">
        <a-form-model-item label="履约月份" required><a-month-picker v-model="editing.serviceMonth" value-format="YYYY-MM" :disabled="!!editing.id" /></a-form-model-item>
        <a-form-model-item label="服务办理情况"><div v-for="service in services(editing.services)" :key="service.key" class="service-item"><span v-if="service.key==='payrollService'">代发工资：{{ editing.payrollProgress?.label || '保存后检查本月工资资料是否准备齐全' }}</span><a-checkbox v-else v-model="editing.checks[service.key]" :disabled="readOnly">{{ service.label }}已办理</a-checkbox></div><p v-if="!services(editing.services).length">本月按项目约定提供服务，完成后登记确认。</p><small>这里只核对项目应准备的工资资料，不等待人事核算、工资审批或发放；履约完成后提示财务登记客户月账单。</small></a-form-model-item>
        <a-form-model-item label="办理说明"><a-textarea v-model="editing.remark" :rows="3" :max-length="4000" :disabled="readOnly" placeholder="选填" /></a-form-model-item>
      </a-form-model>
      <template slot="footer"><a-button @click="editing=null">关闭</a-button><a-button v-if="!readOnly" type="primary" :loading="saving" @click="save">保存办理情况</a-button></template>
    </a-modal>
    <a-modal :visible="!!completionReview" :title="(completionReview?.row.serviceMonth || '') + ' 月度履约尚有未完成事项'" :footer="null" width="min(720px,94vw)" @cancel="completionReview=null">
      <template v-if="completionReview"><a-alert type="warning" show-icon message="请先处理以下事项，处理完后刷新，再确认本月完成。" />
        <div v-for="item in completionReview.check.missing" :key="item.key" class="completion-item"><strong>{{ item.label }}：{{ item.description }}</strong><p>下一步：{{ item.nextStep }}</p><a v-if="canOpenPayroll(item)" @click="openPayroll(item)">查看工资批次 #{{ item.payrollId }} →</a><a v-else-if="item.key==='payrollService' && canViewPayroll" @click="completionReview=null;$emit('payroll')">查看本项目月度工资资料 →</a><a v-else-if="item.key!=='payrollService' && info.canManage" @click="edit(completionReview.row);completionReview=null">去完善服务办理情况 →</a></div>
        <div class="completion-footer"><a-button @click="completionReview=null">知道了</a-button></div>
      </template>
    </a-modal>
    <a-modal :visible="!!billingGuide" title="本月履约已完成" :footer="null" @cancel="billingGuide=null"><template v-if="billingGuide"><a-alert type="success" show-icon :message="billingGuide.serviceMonth + ' 履约已完成，项目继续履约'" /><p class="completion-item">{{ billingGuide.statementId ? '本月客户账单已登记。含代发工资的项目由人事根据履约工资资料核对并生成工资。' : '下一步请财务登记本月客户月账单，填写客户结算金额；含代发工资的项目已将准备好的工资资料移交人事核对。' }}</p><p v-if="!showModuleAction('finance',billingGuide.statementId?undefined:'add')">你没有对应账单权限，请联系财务处理。</p><div class="completion-footer"><a-space><a-button @click="billingGuide=null">稍后处理</a-button><a-button v-if="showModuleAction('finance',billingGuide.statementId?undefined:'add')" type="primary" @click="openBill(billingGuide)">{{ billingGuide.statementId ? '查看本月账单' : '去生成客户月账单' }}</a-button></a-space></div></template></a-modal>
  </div>
</template>
<script>
import { workforceRequest } from '/src/api/eos/delivery/index.js'
import { withModuleContexts } from '/src/utils/moduleContext.js'
import { previousServiceMonth } from '../../crm/finance/statement.js'
import { projectPayrollMonth } from '/src/utils/projectSpace.js'
import BusDetail from '../../todoItem/todo/busDetail.vue'
const serviceLabels = { payrollService:'本月工资资料', socialInsuranceService:'代缴社保', housingFundService:'代缴公积金', commercialInsuranceService:'商业保险' }
export default {
  props: { project: { type:Object, required:true }, canViewPayroll: Boolean },
  mixins:[withModuleContexts({projects:{component:'eos/delivery/projects/index'},approvals:{component:'eos/todoItem/approvals/index'},payroll:{component:'enterprise/hr/payroll'},financePayroll:{component:'eos/crm/finance/payroll'},finance:{component:'eos/crm/finance/index'}})],
  data:()=>({info:{rows:[]},loading:false,saving:false,checkingId:null,completionReview:null,billingGuide:null,editing:null,month:undefined,status:undefined,states:{pending:'待办理',approving:'确认中',completed:'本月已完成',rejected:'已退回',withdrawn:'已撤回'}}),
  computed:{filteredRows(){return this.info.rows.filter(r=>(!this.month||r.serviceMonth===this.month)&&(!this.status||r.status===this.status))},readOnly(){return !this.info.canManage||!!this.editing&&!this.editable(this.editing)}},
  mounted(){this.load()},
  methods:{
    editable(row){return ['pending','rejected','withdrawn'].includes(row.status)},
    services(config={}){return Object.entries(serviceLabels).filter(([key])=>config[key]).map(([key,label])=>({key,label}))},
    async load(){this.loading=true;try{this.info=(await workforceRequest(this.project.id,'/monthly-fulfillments')).data}finally{this.loading=false}},
    edit(row){this.editing=row?{...row,services:row.details.services,checks:{...row.details.checks},remark:row.details.remark}:{status:'pending',serviceMonth:projectPayrollMonth(this.project,/^\d{4}-(0[1-9]|1[0-2])$/.test(this.$route?.query?.serviceMonth || '')?this.$route.query.serviceMonth:previousServiceMonth()),services:this.info.services,checks:{},remark:''}},
    async save(){if(this.saving||this.readOnly)return;if(!this.editing.serviceMonth)return this.$message.warning('请选择履约月份');this.saving=true;try{await workforceRequest(this.project.id,'/monthly-fulfillments','post',this.editing);this.editing=null;await this.load();this.$emit('changed')}finally{this.saving=false}},
    async complete(row){if(this.checkingId)return;this.checkingId=row.id;try{const {data:check}=await workforceRequest(this.project.id,'/monthly-fulfillments/'+row.id+'/completion-check');if(!check?.ready){this.completionReview={row,check};return}this.$antdconfirm({title:`确认${row.serviceMonth}履约完成？`,content:'本月服务事项已核对完成。仅确认该月份的服务事项已完成，整个项目继续履约。按已配置流程审批或直接生效。',onOk:async()=>{const response=await this.submitConfiguredAction('month_complete',{projectId:this.project.id,fulfillmentId:row.id,revision:row.revision,title:`${this.project.name} ${row.serviceMonth}月度履约确认`},'确认本月履约完成','projects');if(response){this.$message.success(response.data.status==='pendingApproval'?'已提交本月履约确认，通过后请登记客户月账单':'本月履约已完成，下一步登记客户月账单');await this.load();this.$emit('changed');if(response.data.status==='completed')this.billingGuide=this.info.rows.find(item=>Number(item.id)===Number(row.id))||row}}})}finally{this.checkingId=null}},
    async openBill(row){const action=row.statementId?undefined:'add';if(!await this.checkModuleAction({module:'finance',action,label:row.statementId?'查看本月账单':'登记客户月账单'}))return;this.billingGuide=null;return this.$router.push({path:'/finance/statements',query:row.statementId?{statementId:String(row.statementId),projectId:String(this.project.id),contractId:String(this.project.contractId),serviceMonth:row.serviceMonth,from:'monthly-fulfillment'}:{create:'1',projectId:String(this.project.id),contractId:String(this.project.contractId),serviceMonth:row.serviceMonth,from:'monthly-fulfillment'}})},
    canOpenPayroll(item){return !!item.payrollId&&(this.showModuleAction('payroll')||['approved','approving'].includes(item.stage)&&this.showModuleAction('financePayroll'))},
    async openPayroll(item){const hr=this.showModuleAction('payroll'),module=hr?'payroll':'financePayroll';if(!await this.checkModuleAction({module,label:'查看工资批次'}))return;this.completionReview=null;return this.$router.push({path:hr?'/hr/payroll':'/finance/payroll',query:{payrollId:String(item.payrollId)}})},
    async openApproval(row){const {data:task}=await workforceRequest(this.project.id,'/monthly-fulfillments/'+row.id+'/task');this.$createAntdDrawer({drawerProps:{title:'月度履约确认流程',width:'min(1100px,96vw)'},content:{template:BusDetail,props:{todoItem:task,row:task.form||{},detailCompName:'WorkflowActionTodoDetail',isOnlyShowProcess:!task.canApprove&&!task.canHandle},on:{getList:()=>this.load()}}})}
  }
}
</script>
<style scoped>.monthly-tools{display:flex;gap:12px;flex-wrap:wrap;margin:16px 0}.service-item{margin-bottom:10px}.unfinished-service{color:#cf1322}.completion-item{margin-top:16px;padding:12px;background:#fff7e6;border:1px solid #ffe7ba;border-radius:6px}.completion-item p{margin:8px 0}.completion-footer{text-align:right;margin-top:16px}small{display:block;color:#8590a2}</style>
