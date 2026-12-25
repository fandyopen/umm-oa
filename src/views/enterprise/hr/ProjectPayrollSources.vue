<template>
  <span>
    <a-button @click="open">生成项目工资</a-button>
    <a-modal :body-style="{maxHeight:'72vh',overflowY:'auto'}" :style="{top:'24px'}" :visible="visible" title="接收项目工资资料" :footer="null" width="min(1320px,96vw)" :mask-closable="!busy" :closable="!busy" @cancel="close">
      <a-alert class="notice" type="info" show-icon message="项目录入员工工资 → 完成本月履约并移交人事 → 人事生成工资草稿、核对并审批 → 财务发放和发布工资条。客户账单及回款不作为生成项目工资的前提。" />
      <div class="toolbar"><label>工资月份 <a-month-picker v-model="serviceMonth" value-format="YYYY-MM" :allow-clear="false" :disabled="!!busy" @change="load" /></label><a-input-search v-model="keyword" allow-clear placeholder="搜索客户、项目或负责人" style="width:250px" /><a-button icon="reload" :loading="loading" :disabled="!!busy" @click="load">刷新</a-button></div>
      <p class="note">本入口处理项目外包员工工资。内部员工工资、销售／PM等人员的已批准提成，请使用 <a @click="openRegular">生成内部工资（含提成）</a>。</p>
      <a-alert v-if="error" type="error" show-icon class="notice" message="项目工资来源加载失败" :description="error"><template slot="action"><a-button size="small" @click="load">重新加载</a-button></template></a-alert>
      <template v-else>
        <div v-if="!loading" class="summary"><span>待接收 <strong>{{ summary.readyCount || 0 }}</strong> 份</span><span>已生成工资 <strong>{{ summary.generatedCount || 0 }}</strong> 份</span><span>待项目处理 <strong>{{ summary.blockedCount || 0 }}</strong> 项</span><span>无需项目工资 {{ summary.notRequiredCount || 0 }} 项</span></div>
        <a-alert v-if="!loading && !summary.readyCount" class="notice" show-icon type="info" :message="emptyReadyHint" />
        <a-table :data-source="rows" :loading="loading" row-key="key" :pagination="{pageSize:8}" :scroll="{x:1150}" :locale="{emptyText:emptyText}">
          <a-table-column title="客户／项目" :width="185"><template slot-scope="_,r"><strong>{{ r.projectName }}</strong><small>{{ r.customerName }}</small></template></a-table-column>
          <a-table-column title="工资月份" data-index="serviceMonth" :width="100" />
          <a-table-column title="当前状态" :width="130"><template slot-scope="_,r"><a-tag :color="r.state==='ready'?'blue':r.state==='generated'?'green':r.state==='not_required'?undefined:'orange'">{{ r.stateLabel }}</a-tag></template></a-table-column>
          <a-table-column title="原因／下一步" :width="360"><template slot-scope="_,r"><div>{{ r.reason }}</div><small>{{ r.nextStep }}</small><small v-if="r.managerName && !['ready','generated','not_required'].includes(r.state)">项目负责人：{{ r.managerDeptName ? r.managerDeptName + '／' : '' }}{{ r.managerName }}<span v-if="!r.canOpenProject">；你没有该项目页面权限，请联系其处理。</span></small></template></a-table-column>
          <a-table-column title="项目录入实发（元）" :width="150"><template slot-scope="_,r">{{ r.netAmount==null?'—':money(r.netAmount) }}</template></a-table-column>
          <a-table-column title="操作" :width="200"><template slot-scope="_,r"><a-space direction="vertical"><a v-if="r.canViewPayroll" @click="viewPayroll(r)">查看工资表 #{{ r.payrollId }}</a><a-button v-if="r.canGenerate" type="link" :loading="busy===r.key" :disabled="!!busy" @click="generate(r)">生成工资草稿</a-button><a v-if="r.canOpenProject" @click="openProject(r)">{{ r.nextActionLabel }}</a><a v-if="r.canReturn" :disabled="!!busy" @click="reject(r)">退回项目调整</a></a-space></template></a-table-column>
        </a-table>
        <p class="note">{{ scopeHint }}</p>
      </template>
    </a-modal>
  </span>
</template>
<script>
import { deliveryRequest, workforceRequest } from '/src/api/eos/delivery/index.js'
import { projectSpaceLocation } from '/src/utils/projectPortfolio.js'
import { money } from './hrShared.js'
const currentMonth=()=>new Date().toLocaleDateString('sv-SE',{timeZone:'Asia/Shanghai'}).slice(0,7)
export default {
  name:'ProjectPayrollSources',
  props:{period:{type:String,default:''}},
  data(){return {visible:false,loading:false,busy:'',records:[],summary:{},error:'',scopeHint:'',keyword:'',serviceMonth:this.period || currentMonth(),requestId:0}},
  computed:{
    rows(){const word=this.keyword.trim().toLowerCase();return this.records.filter(r=>!word||[r.projectName,r.customerName,r.managerName].some(v=>String(v || '').toLowerCase().includes(word)))},
    emptyReadyHint(){if(this.summary.generatedCount)return this.serviceMonth+' 暂无待接收的工资资料；已有 '+this.summary.generatedCount+' 份资料生成工资，请在下方点击“查看工资表”继续核对。';if(this.summary.blockedCount)return '本月工资资料尚未到人事，请按下方具体原因和“下一步”办理。';return '本月暂无可接收的项目工资资料，请核对工资月份、项目是否包含代发工资，以及账号的数据范围。'},
    emptyText(){return this.keyword?'没有匹配的项目，请清除搜索条件或切换月份。':'当前月份没有可见项目，请核对月份和工资管理的数据范围授权。'}
  },
  methods:{
    money,
    async open(){this.visible=true;this.serviceMonth=this.period || currentMonth();this.keyword='';await this.load()},
    close(){if(this.busy)return;this.visible=false;this.requestId++},
    async load(){const request=++this.requestId;this.loading=true;this.error='';this.records=[];this.summary={};try{const response=await deliveryRequest('/payroll-source-overview',{period:this.serviceMonth});if(request!==this.requestId)return;this.records=response.data?.rows || [];this.summary=response.data?.summary || {};this.scopeHint=response.data?.scopeHint || ''}catch(e){if(request===this.requestId)this.error=e.message || '请稍后重新加载'}finally{if(request===this.requestId)this.loading=false}},
    viewPayroll(row){if(this.busy || !row.canViewPayroll)return;this.visible=false;this.$emit('view',row.payrollId)},
    openRegular(){if(this.busy)return;this.visible=false;this.$emit('regular',this.serviceMonth)},
    async openProject(row){if(this.busy || !row.canOpenProject)return;const target=projectSpaceLocation(row.projectId,'delivery',row.nextTab || 'people');target.query.serviceMonth=this.serviceMonth;if(row.sourceKind==='space' && row.id && row.nextTab==='people')target.query.payrollSourceId=String(row.id);if(row.state==='missing_wages' && row.canManageSource)target.query.payrollAction='create';await this.$router.push(target);this.visible=false},
    reject(row){if(this.busy || !row.canReturn)return;this.$antdconfirm({title:'退回项目调整本月工资？',content:'退回后项目人员可以修改并重新提交。',onOk:async()=>{this.busy=row.key;try{await workforceRequest(row.projectId,'/payroll-sources/'+row.id+'/return','post',{revision:row.revision});await this.load();this.$message.success('已退回项目调整')}finally{this.busy=''}}})},
    generate(row){if(this.busy || !row.canGenerate)return;this.$antdconfirm({title:'确认生成本项目本月工资草稿？',content:'按项目员工的工资资料生成，之后由人事核对并提交工资审批。',onOk:async()=>{this.busy=row.key;try{const path=row.sourceKind==='space'?'/payroll-sources/'+row.id+'/generate':'/service-forms/'+row.id+'/payroll';const {data}=await workforceRequest(row.projectId,path,'post',{revision:row.revision});this.visible=false;this.$emit('generated',data.payrollId)}finally{this.busy=''}}})}
  }
}
</script>
<style scoped>
.notice{margin-bottom:16px}.toolbar,.summary{display:flex;align-items:center;flex-wrap:wrap;gap:12px 20px;margin-bottom:16px}.toolbar label{display:flex;align-items:center;gap:10px}.summary{padding:12px 16px;background:#f5faf9;border-radius:6px}.summary strong{color:var(--umm-primary,#0eb3a2)}.note,small{color:#7b8493;line-height:1.7}small{display:block;margin-top:5px}
</style>
