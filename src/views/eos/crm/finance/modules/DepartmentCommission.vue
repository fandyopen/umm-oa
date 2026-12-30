<template>
  <div>
    <template v-if="!editorOnly">
    <a-alert type="info" show-icon class="notice" message="办理顺序：配置项目提成方案和人员 → 客户账单核定毛利／提成 → 确认回款 → 月度员工提成核算 → 审批后入薪。" description="这里只管理提成方案及人员。账单成本、毛利与可提成基数统一在客户账单核定。历史核算保留原快照。" />
    <div class="toolbar"><a-select v-model="projectId" show-search option-filter-prop="children" placeholder="选择项目查看方案及月度账单" style="width:420px;max-width:100%" @change="projectChanged"><a-select-option v-for="p in projectChoices" :key="p.id" :value="p.id" :disabled="!!p.historical">{{ p.name }} · {{ p.contractName }}</a-select-option></a-select><a-button v-if="projectId && canManage && activeProject" @click="openPlan('project')">项目提成方案</a-button><a-button v-if="(projectId || initialContractId) && canManage" @click="openPlan('contract')">合同默认方案</a-button><a-button @click="reload">刷新</a-button><a-button @click="$emit('dictionary')">去字典维护规则</a-button></div>
    <a-alert v-if="initialContractId && !(options.projects || []).length" type="info" show-icon message="合同尚无可查看项目，可先配置合同默认方案，后续项目月份按生效月份选用。" class="notice" />
    <a-button v-if="projectId" @click="openStatement()">前往客户账单</a-button>
    </template>
    <a-modal :visible="!!planType" :title="planType==='contract'?'合同默认提成方案':'项目提成方案'" width="min(920px,96vw)" :confirm-loading="busy" :mask-closable="!busy" :closable="!busy" :body-style="{maxHeight:'72vh',overflowY:'auto'}" @cancel="planType=''" @ok="savePlan">
      <p v-if="editorOnly">{{ planType==='project' ? '所属项目' : '所属合同' }}：<strong>{{ planData.entity?.name }}</strong></p>
      <a-alert type="info" show-icon class="notice" message="按生效月份选用最近方案；项目方案优先于合同默认。已核定月份保留规则、人员和参数快照。修改旧方案不会覆盖历史核定。" />
      <a-alert v-if="planError" type="error" show-icon class="notice" message="提成方案尚未保存，请核对以下内容" :description="planError" />
      <a-select :value="planVersion" allow-clear placeholder="新增生效月份方案，或选择已有方案修改" style="width:100%" @change="selectVersion"><a-select-option v-for="p in planData.plans || []" :key="p.id" :value="p.id">{{ p.effectiveMonth }} · {{ p.plan.rule.name }}</a-select-option></a-select>
      <a-form-model layout="vertical">
        <div class="grid">
          <a-form-model-item label="生效月份" required><a-month-picker v-model="planForm.effectiveMonth" value-format="YYYY-MM" :disabled="!!planVersion" /></a-form-model-item>
        </div>
        <a-form-model-item label="提成规则（数据字典 CommissionRules）" required><a-select v-model="planForm.ruleCode" @change="ruleChanged" show-search option-filter-prop="children" placeholder="请选择规则"><a-select-option v-for="r in options.rules || []" :key="r.code" :value="r.code">{{ r.name }} · {{ r.code }} · 版本{{ r.revision }}</a-select-option></a-select></a-form-model-item>
        <a-form-model-item v-if="!simplePlan" label="历史回款结算方式"><a-radio-group v-model="planForm.cashPolicy"><a-radio value="proportional">分次回款按比例结算</a-radio><a-radio value="full">本账单收齐后结算</a-radio></a-radio-group></a-form-model-item>
        <p class="hint">销售、PM、商务、中后台按客户账单核定的同一份提成基数乘各自比例。账单审批通过且财务核定后可查看预估提成，按累计净回款比例结算。</p>
        <h4 class="notice">提成人员：同一角色内份额合计100%</h4>
        <p class="hint">销售和项目负责人按已关联的内部员工推荐，已有分配优先。请核对推荐人并补齐商务、中后台等参与人员。一个角色只有一名员工时填100%；不参与分配的人员请移除该行。</p>
        <div v-for="(p,i) in planForm.participants" :key="i" class="participant"><a-select v-model="p.side" style="width:145px"><a-select-option v-for="r in roles" :key="r[0]" :value="r[0]">{{ r[1] }}</a-select-option></a-select><a-select v-model="p.userId" style="width:260px" show-search option-filter-prop="children" placeholder="选择内部员工"><a-select-option v-for="u in options.people || []" :key="u.id" :value="u.id">{{ u.name }} · {{ u.deptName }}</a-select-option></a-select><a-input-number v-model="p.share" :min="0" :max="100" :precision="4" /><span>%</span><a @click="planForm.participants.splice(i,1)">移除</a></div>
        <a-button size="small" @click="planForm.participants.push({side:'development',share:100})">增加提成人员</a-button>
      </a-form-model>
    </a-modal>

  </div>
</template>
<script>
import { commission } from '/src/api/eos/crm/commission.js'
import { financeMoney } from '../history.js'
import { departmentRoles, departmentRoleName, simpleDepartmentRule } from '../departmentRules.js'
const month=()=>new Date().toLocaleDateString('sv-SE',{timeZone:'Asia/Shanghai'}).slice(0,7)
const blankPlan=()=>({effectiveMonth:month(),cashPolicy:'proportional',participants:[]})
export default {
  name:'DepartmentCommission',props:{canManage:Boolean,editorOnly:Boolean,initialProjectId:{type:[Number,String],default:undefined},initialContractId:{type:[Number,String],default:undefined},initialStatementId:{type:[Number,String],default:undefined}},
  data:()=>({options:{},historicalProject:null,projectId:undefined,statements:[],loading:false,busy:false,planType:'',planError:'',planEntityId:0,planData:{},planVersion:undefined,planForm:blankPlan(),roles:departmentRoles,requestVersion:0}),
  mounted(){if(!this.editorOnly)this.reload()},beforeDestroy(){this.requestVersion++},
  computed:{
    simplePlan(){return simpleDepartmentRule((this.options.rules || []).find(r=>r.code===this.planForm.ruleCode)?.config || (this.planData.plans || []).find(p=>p.id===this.planVersion)?.plan.rule.config || {})},
    activeProject(){return (this.options.projects||[]).some(p=>Number(p.id)===Number(this.projectId))},
    projectChoices(){return !this.activeProject&&this.historicalProject&&Number(this.historicalProject.id)===Number(this.projectId)?[...(this.options.projects||[]),{...this.historicalProject,historical:true,name:this.historicalProject.name+'（历史项目）'}]:this.options.projects||[]}
  },
  methods:{
    money:financeMoney,roleName:departmentRoleName,
    async showPlan(type,id,planId){
      if(this.busy)return
      const version=++this.requestVersion
      try{
        const [options,response]=await Promise.all([commission('/department/options'),commission('/department/plans/'+type+'/'+id)])
        if(version!==this.requestVersion)return
        this.options=options.data||{};this.planData=response.data;this.planEntityId=id;this.projectId=type==='project'?id:undefined;if(type==='project')this.historicalProject=response.data.entity
        this.selectVersion(planId ?? this.planData.plans?.[0]?.id);this.planType=type
      }catch(error){if(!error.notified)this.$message.warning(error.message||'方案读取失败，请刷新后重试')}
    },
    projectChanged(){this.historicalProject=null;this.planType='';this.planError='';return this.loadStatements()},
    async reload(){
      const version=++this.requestVersion
      const options=(await commission('/department/options')).data||{}
      options.projects=(options.projects||[]).filter(p=>!this.initialContractId||Number(p.contractId)===Number(this.initialContractId))
      const id=Number(this.projectId||this.initialProjectId)||(this.initialContractId?options.projects[0]?.id:undefined)
      let historical=null
      if(id&&!options.projects.some(p=>Number(p.id)===Number(id))){const response=await commission('/department/plans/project/'+id);historical=response.data.entity}
      if(version!==this.requestVersion)return
      this.options=options;this.historicalProject=historical;this.projectId=id
      if(id){await this.loadStatements();const requested=this.statements.find(r=>Number(r.id)===Number(this.initialStatementId));if(requested)this.openStatement(requested)}
    },
    async loadStatements(){const version=++this.requestVersion;this.statements=[];if(!this.projectId){this.loading=false;return}this.loading=true;try{const r=await commission('/department/projects/'+this.projectId+'/statements');if(version===this.requestVersion)this.statements=r.data||[]}finally{if(version===this.requestVersion)this.loading=false}},
    async openPlan(type){const project=this.projectId,p=this.options.projects.find(p=>p.id===project);const id=type==='contract'?Number(this.initialContractId)||p?.contractId:p?.id;if(!id)return;const data=(await commission('/department/plans/'+type+'/'+id)).data;if(project!==this.projectId)return;this.planData=data;this.planEntityId=id;this.selectVersion(data.plans?.[0]?.id);this.planType=type},
    selectVersion(id){this.planVersion=id;this.planError='';const row=this.planData.plans.find(p=>p.id===id);if(!row){this.planForm=blankPlan();return}this.planForm={...blankPlan(),...row.plan.options,effectiveMonth:row.effectiveMonth,ruleCode:row.plan.rule.code,participants:JSON.parse(JSON.stringify(row.plan.participants.filter(p=>departmentRoles.some(r=>r[0]===p.side)))),revision:row.revision};this.ruleChanged(this.planForm.ruleCode)},
    ruleChanged(code){const config=(this.options.rules || []).find(r=>r.code===code)?.config || (this.planData.plans || []).find(p=>p.id===this.planVersion && p.plan.rule.code===code)?.plan.rule.config || {};for(const [side,key] of [['development','salesRate'],['commercial','commercialRate'],['pm','pmRate'],['backoffice','backofficeRate']])if(Number(config[key])>0&&!this.planForm.participants.some(p=>p.side===side)){const suggested=side==='development'?this.planData.entity?.ownerUserId:side==='pm'?this.planData.entity?.managerUserId:undefined;this.planForm.participants.push({side,userId:(this.options.people || []).find(u=>Number(u.id)===Number(suggested))?.id,share:100})}},
    planValidationError(){
      if(!['project','contract'].includes(this.planType)||!Number.isSafeInteger(Number(this.planEntityId))||Number(this.planEntityId)<=0)return '请先选择项目或合同，并重新打开提成方案'
      const form=this.planForm
      if(!form.ruleCode||!form.effectiveMonth)return '请选择提成规则及生效月份'
      const people=form.participants||[]
      if(!people.length)return '请至少添加一名提成人员'
      if(people.length>100)return '提成人员最多100行'
      const errors=[],sums=new Map(),seen=new Set()
      for(const [index,p] of people.entries()){
        const label=departmentRoleName(p.side),row='第'+(index+1)+'行（'+label+'）'
        if(!departmentRoles.some(r=>r[0]===p.side)){errors.push('第'+(index+1)+'行请选择提成角色');continue}
        const id=Number(p.userId),share=Number(p.share),scaled=share*10000
        if(!Number.isSafeInteger(id)||id<=0)errors.push(row+'请选择内部员工')
        else if(seen.has(p.side+':'+id))errors.push(row+'同一角色不能重复选择同一员工')
        else seen.add(p.side+':'+id)
        if(p.share==null||p.share===''||!Number.isFinite(share)||share<=0||share>100||Math.abs(scaled-Math.round(scaled))>0.000001)errors.push(row+'个人份额须大于0且不超过100%，最多4位小数')
        else sums.set(p.side,(sums.get(p.side)||0)+Math.round(scaled))
      }
      if(errors.length)return errors.join('；')
      for(const [side,total] of sums)if(total!==1000000)errors.push(departmentRoleName(side)+'的个人份额合计为'+(total/10000)+'%，须合计100%（该角色只有一人时填100%）')
      const config=(this.options.rules||[]).find(r=>r.code===form.ruleCode)?.config
      if(config)for(const [side,keys] of [['development',['salesRate']],['commercial',['commercialRate']],['pm',['pmRate']],['backoffice',['backofficeRate']]])if(keys.some(k=>Number(config[k])>0)&&!sums.has(side))errors.push('当前规则需要配置'+departmentRoleName(side)+'人员；无此部门提成时请先在字典规则中将对应比例设为0')
      return errors.join('；')
    },
    async savePlan(){
      if(this.busy||!this.canManage)return
      this.planError=this.planValidationError()
      if(this.planError)return this.$message.warning(this.planError)
      this.busy=true
      try{await commission('/department/plans/'+this.planType+'/'+this.planEntityId,'post',this.planForm);this.planType='';this.$message.success('提成方案已保存；已核定月份保持原快照');this.$emit('plan-saved');if(!this.editorOnly)await this.loadStatements()}
      catch(error){this.planError=error.message||'保存提成方案失败，请稍后重试；已填写内容已保留'}
      finally{this.busy=false}
    },
    openStatement(row){return this.$router.push({path:'/finance/statements',query:{projectId:String(this.projectId || ''),...(row?.id?{statementId:String(row.id),accounting:'1'}:{}),from:'commission-readiness'}})}
  }
}
</script>
<style scoped>.notice{margin-bottom:16px}.toolbar,.participant{display:flex;gap:10px;flex-wrap:wrap;align-items:center;margin:14px 0}.grid{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:0 16px}.grid .ant-input-number{width:100%}.hint{font-size:12px;color:#7b8899;line-height:1.7}@media(max-width:760px){.grid{grid-template-columns:1fr}}</style>
