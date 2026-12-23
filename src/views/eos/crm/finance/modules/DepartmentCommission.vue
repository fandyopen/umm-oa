<template>
  <div>
    <template v-if="!editorOnly">
    <a-alert type="info" show-icon class="notice" message="办理顺序：字典维护规则 → 合同默认／项目方案 → 财务核定项目月份 → 生成核算批次 → 逐人核对调整 → 审批并入工资。" description="新方案与原方式分开选用，已确认原方式归属的合同继续原核算，防止重复计提。项目月度来源采用客户账单，固定合同原收费节点继续沿用原方式。" />
    <div class="toolbar"><a-select v-model="projectId" show-search option-filter-prop="children" placeholder="选择项目查看方案及月度账单" style="width:420px;max-width:100%" @change="projectChanged"><a-select-option v-for="p in projectChoices" :key="p.id" :value="p.id" :disabled="!!p.historical">{{ p.name }} · {{ p.contractName }}</a-select-option></a-select><a-button v-if="projectId && canManage && activeProject" @click="openPlan('project')">项目提成方案</a-button><a-button v-if="(projectId || initialContractId) && canManage" @click="openPlan('contract')">合同默认方案</a-button><a-button @click="reload">刷新</a-button><a-button @click="$emit('dictionary')">去字典维护规则</a-button></div>
    <a-alert v-if="initialContractId && !(options.projects || []).length" type="info" show-icon message="合同尚无可查看项目，可先配置合同默认方案，后续项目月份按生效月份选用。" class="notice" />
    <a-table :data-source="statements" :loading="loading" row-key="id" :pagination="{pageSize:10}" size="small"><a-table-column title="账单编号" data-index="id" /><a-table-column title="服务月份" data-index="serviceMonth" /><a-table-column title="账单金额"><template slot-scope="_,r">{{ money(r.amount) }}</template></a-table-column><a-table-column title="账单状态"><template slot-scope="_,r">{{ {draft:'草稿',approving:'审批中',active:'已确认',void:'已作废',rejected:'已退回'}[r.status] || r.status }}</template></a-table-column><a-table-column title="提成毛利"><template slot-scope="_,r">{{ r.commissionRevision == null ? '待核定' : money(r.commissionResult.grossMargin) }}</template></a-table-column><a-table-column title="核定结果"><template slot-scope="_,r">{{ r.commissionRevision == null ? '先确认账单并实际开票' : r.commissionResult.qualified ? '已核定，按回款进度结算' : '未达利润门槛，暂缓计提' }}</template></a-table-column><a-table-column title="操作"><template slot-scope="_,r"><a @click="openBasis(r)">{{ options.canAccount ? '核定／查看提成' : '查看核定' }}</a></template></a-table-column></a-table>
    </template>
    <a-modal :visible="!!planType" :title="planType==='contract'?'合同默认提成方案':'项目提成方案'" width="min(920px,96vw)" :confirm-loading="busy" :mask-closable="!busy" :closable="!busy" :body-style="{maxHeight:'72vh',overflowY:'auto'}" @cancel="planType=''" @ok="savePlan">
      <p v-if="editorOnly">{{ planType==='project' ? '所属项目' : '所属合同' }}：<strong>{{ planData.entity?.name }}</strong></p>
      <a-alert type="info" show-icon class="notice" message="按生效月份选用最近方案；项目方案优先于合同默认。已核定月份保留规则、人员和参数快照。修改旧方案不会覆盖历史核定。" />
      <a-alert v-if="planError" type="error" show-icon class="notice" message="提成方案尚未保存，请核对以下内容" :description="planError" />
      <a-select :value="planVersion" allow-clear placeholder="新增生效月份方案，或选择已有方案修改" style="width:100%" @change="selectVersion"><a-select-option v-for="p in planData.plans || []" :key="p.id" :value="p.id">{{ p.effectiveMonth }} · {{ p.plan.rule.name }}</a-select-option></a-select>
      <a-form-model layout="vertical">
        <div class="grid">
          <a-form-model-item label="生效月份" required><a-month-picker v-model="planForm.effectiveMonth" value-format="YYYY-MM" :disabled="!!planVersion" /></a-form-model-item>
          <a-form-model-item label="客户合作起始月份" required><a-month-picker v-model="planForm.cooperationStart" value-format="YYYY-MM" /></a-form-model-item>
          <a-form-model-item>
            <span slot="label">PM提成折算系数（%） <a-tooltip title="PM指项目经理。PM应发提成＝（计提毛利－销售应发提成）× 字典中的PM基础比例 × 本项目折算系数。多人参与时，再按各人的份额分配；实际结算还需满足回款及风险暂扣条件。"><a-icon type="question-circle" /></a-tooltip></span>
            <a-input-number v-model="planForm.pmCoefficient" :min="0" :max="100" :precision="4" />
            <p class="hint">填45表示按PM基础提成的45%计算，并非毛利的45%。请按公司制度选择项目档位。</p>
            <p class="hint">规则中的PM基础比例为0时，此系数不参与计算；转移外包预置规则默认不计PM提成。</p>
          </a-form-model-item>
        </div>
        <a-form-model-item label="提成规则（数据字典 CommissionRules）" required><a-select v-model="planForm.ruleCode" @change="ruleChanged" show-search option-filter-prop="children" placeholder="请选择规则"><a-select-option v-for="r in options.rules || []" :key="r.code" :value="r.code">{{ r.name }} · {{ r.code }} · 版本{{ r.revision }}</a-select-option></a-select></a-form-model-item>
        <a-form-model-item label="回款结算方式"><a-radio-group v-model="planForm.cashPolicy"><a-radio value="proportional">分次回款按比例结算</a-radio><a-radio value="full">本账单收齐后结算</a-radio></a-radio-group></a-form-model-item>
        <a-checkbox v-model="planForm.supervisorEnabled">启用主管团队月度累进提成</a-checkbox>
        <h4 class="notice">提成人员：同一角色内份额合计100%</h4>
        <p class="hint">这里填写同一角色内的个人分配份额，部门提成比例在字典规则中设置。一个角色只有一名员工时填100%；不参与分配的人员请移除该行。</p>
        <div v-for="(p,i) in planForm.participants" :key="i" class="participant"><a-select v-model="p.side" style="width:145px"><a-select-option v-for="r in roles" :key="r[0]" :value="r[0]">{{ r[1] }}</a-select-option></a-select><a-select v-model="p.userId" style="width:260px" show-search option-filter-prop="children" placeholder="选择内部员工"><a-select-option v-for="u in options.people || []" :key="u.id" :value="u.id">{{ u.name }} · {{ u.deptName }}</a-select-option></a-select><a-input-number v-model="p.share" :min="0" :max="100" :precision="4" /><span>%</span><a @click="planForm.participants.splice(i,1)">移除</a></div>
        <a-button size="small" @click="planForm.participants.push({side:'development',share:100})">增加提成人员</a-button>
      </a-form-model>
    </a-modal>
    <a-modal :visible="!!basisData" title="财务核定项目月份提成" width="min(950px,96vw)" :confirm-loading="busy" :mask-closable="!busy" :closable="!busy" :body-style="{maxHeight:'74vh',overflowY:'auto'}" @cancel="basisData=null" @ok="saveBasis" :ok-button-props="{props:{disabled:!options.canAccount || !basisData?.plan?.rule}}">
      <template v-if="basisData">
        <a-alert v-if="!basisData.plan.rule" class="notice" type="warning" show-icon message="该月份没有适用提成方案，请先设置合同默认或项目方案。" />
        <a-alert v-else class="notice" type="info" show-icon :message="basisData.statement.projectName+' · '+basisData.statement.serviceMonth+' · '+basisData.plan.rule.name" :description="'已实际开票 '+money(basisData.invoicedAmount)+' 元；人员及规则保留核定时快照。每个费用只填写一次，暂扣不增加下游部门的提成。'" />
        <a-form-model layout="vertical">
          <div class="grid"><a-form-model-item v-for="f in basisFields" :key="f[0]" :label="f[1]+'（元）'"><a-input-number v-model="basisForm[f[0]]" :min="0" :precision="2" :disabled="!options.canAccount" /></a-form-model-item><a-form-model-item label="运营成本分摊（%）"><a-input-number v-model="basisForm.operationRate" :min="0" :max="100" :precision="4" :disabled="!options.canAccount" /></a-form-model-item><a-form-model-item label="当期有效人数"><a-input-number v-model="basisForm.headcount" :min="0" :precision="0" :disabled="!options.canAccount" /></a-form-model-item><a-form-model-item label="已确认有效税源地数量"><a-input-number v-model="basisForm.taxSites" :min="0" :precision="0" :disabled="!options.canAccount" /></a-form-model-item></div>
          <p class="hint">外包员工工资与内部招聘团队工资分开核定。已填实际内部成本时，请核对运营分摊是否重复；无分摊可填0。税费及实际返税按财务凭据填写。</p>
          <div class="toolbar"><a-checkbox v-model="basisForm.formalHandover" :disabled="!options.canAccount">本期已正式对接（适用中后台提成）</a-checkbox><a-checkbox v-model="basisForm.taxRebateEligible" :disabled="!options.canAccount">项目有返税资格，销售／PM适用风险暂扣</a-checkbox></div>
          <a-form-model-item label="风险金确认释放日期（选填，须在服务季度结束后）"><a-date-picker v-model="basisForm.riskReleaseDate" value-format="YYYY-MM-DD" :disabled="!options.canAccount" /><p class="hint">财务确认风险解除后填写，后续核算自动生成应付差额；不会重新计算并重复发放整笔提成。</p></a-form-model-item>
          <a-form-model-item label="财务核对说明"><a-textarea v-model="basisForm.remark" :max-length="2000" :disabled="!options.canAccount" /></a-form-model-item>
        </a-form-model>
        <template v-if="basisData.result.invoiceAmount != null"><h4>最近保存的核定结果</h4><a-descriptions bordered size="small" :column="2"><a-descriptions-item label="计提毛利">{{ money(basisData.result.grossMargin) }}</a-descriptions-item><a-descriptions-item label="扣部门应发后的净利润R">{{ money(basisData.result.residual) }}</a-descriptions-item><a-descriptions-item v-for="(amount,side) in basisData.result.due" :key="side" :label="roleName(side)+'应发'">{{ money(amount) }}</a-descriptions-item><a-descriptions-item label="风险暂扣比例">{{ basisData.result.riskRate }}%</a-descriptions-item><a-descriptions-item label="销售续年系数">{{ basisData.result.renewalFactor }}%</a-descriptions-item></a-descriptions><p class="hint">主管团提在月度汇总后计算，销售季度奖励在季度结束后计算；以生成核算批次时的回款和已占用金额为准。</p></template>
      </template>
    </a-modal>
  </div>
</template>
<script>
import { commission } from '/src/api/eos/crm/commission.js'
import { financeMoney } from '../history.js'
import { departmentRoles, departmentRoleName } from '../departmentRules.js'
const month=()=>new Date().toLocaleDateString('sv-SE',{timeZone:'Asia/Shanghai'}).slice(0,7)
const blankPlan=()=>({effectiveMonth:month(),cooperationStart:month(),pmCoefficient:45,cashPolicy:'proportional',supervisorEnabled:false,participants:[]})
export default {
  name:'DepartmentCommission',props:{canManage:Boolean,editorOnly:Boolean,initialProjectId:[Number,String],initialContractId:[Number,String]},
  data:()=>({options:{},historicalProject:null,projectId:undefined,statements:[],loading:false,busy:false,planType:'',planError:'',planEntityId:0,planData:{},planVersion:undefined,planForm:blankPlan(),basisData:null,basisForm:{},roles:departmentRoles,requestVersion:0,basisFields:[['wages','外包员工工资／代付成本'],['tax','项目税费（不重复计入成本）'],['insurance','保险及社保公积金（未含在工资部分）'],['contractFee','合同费'],['marketing','营销／居间费用'],['internalCost','内部人员／账号及驻场成本'],['otherCost','其他直接成本'],['rebate','实际已确认返税收入']]}),
  mounted(){if(!this.editorOnly)this.reload()},beforeDestroy(){this.requestVersion++},
  computed:{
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
        this.selectVersion(planId);this.planType=type
      }catch(error){if(!error.notified)this.$message.warning(error.message||'方案读取失败，请刷新后重试')}
    },
    projectChanged(){this.historicalProject=null;this.planType='';this.planError='';this.basisData=null;return this.loadStatements()},
    async reload(){
      const version=++this.requestVersion
      const options=(await commission('/department/options')).data||{}
      options.projects=(options.projects||[]).filter(p=>!this.initialContractId||Number(p.contractId)===Number(this.initialContractId))
      const id=Number(this.projectId||this.initialProjectId)||(this.initialContractId?options.projects[0]?.id:undefined)
      let historical=null
      if(id&&!options.projects.some(p=>Number(p.id)===Number(id))){const response=await commission('/department/plans/project/'+id);historical=response.data.entity}
      if(version!==this.requestVersion)return
      this.options=options;this.historicalProject=historical;this.projectId=id
      if(id)await this.loadStatements()
    },
    async loadStatements(){const version=++this.requestVersion;this.statements=[];if(!this.projectId){this.loading=false;return}this.loading=true;try{const r=await commission('/department/projects/'+this.projectId+'/statements');if(version===this.requestVersion)this.statements=r.data||[]}finally{if(version===this.requestVersion)this.loading=false}},
    async openPlan(type){const project=this.projectId,p=this.options.projects.find(p=>p.id===project);const id=type==='contract'?Number(this.initialContractId)||p?.contractId:p?.id;if(!id)return;const data=(await commission('/department/plans/'+type+'/'+id)).data;if(project!==this.projectId)return;this.planData=data;this.planEntityId=id;this.planVersion=undefined;this.planForm=blankPlan();this.planError='';this.planType=type},
    selectVersion(id){this.planVersion=id;this.planError='';const row=this.planData.plans.find(p=>p.id===id);if(!row){this.planForm=blankPlan();return}this.planForm={...blankPlan(),...row.plan.options,effectiveMonth:row.effectiveMonth,ruleCode:row.plan.rule.code,participants:JSON.parse(JSON.stringify(row.plan.participants)),revision:row.revision}},
    ruleChanged(code){const config=this.options.rules.find(r=>r.code===code)?.config||{};for(const [side,key] of [['development','salesRate'],['commercial','commercialHigh'],['pm','pmRate'],['backoffice','backofficeRate']])if(Number(config[key])>0&&!this.planForm.participants.some(p=>p.side===side)){const suggested=side==='development'?this.planData.entity.ownerUserId:side==='pm'?this.planData.entity.managerUserId:undefined;this.planForm.participants.push({side,userId:this.options.people.some(u=>u.id===suggested)?suggested:undefined,share:100})}},
    planValidationError(){
      if(!['project','contract'].includes(this.planType)||!Number.isSafeInteger(Number(this.planEntityId))||Number(this.planEntityId)<=0)return '请先选择项目或合同，并重新打开提成方案'
      const form=this.planForm
      if(!form.ruleCode||!form.effectiveMonth||!form.cooperationStart)return '请选择提成规则及生效、合作起始月份'
      if(form.cooperationStart>form.effectiveMonth)return '客户合作起始月份不能晚于方案生效月份'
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
      if(config)for(const [side,keys] of [['development',['salesRate']],['commercial',['commercialLow','commercialHigh']],['pm',['pmRate']],['backoffice',['backofficeRate']]])if(keys.some(k=>Number(config[k])>0)&&!sums.has(side))errors.push('当前规则需要配置'+departmentRoleName(side)+'人员；无此部门提成时请先在字典规则中将对应比例设为0')
      if(form.supervisorEnabled&&!sums.has('supervisor'))errors.push('启用主管团提时请选择主管并填写份额')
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
    async openBasis(row){const project=this.projectId;const data=(await commission('/department/statements/'+row.id)).data;if(project!==this.projectId)return;const input=data.input||{};this.basisForm={...Object.fromEntries(this.basisFields.map(f=>[f[0],0])),operationRate:data.plan.rule?.config?.operationRate??0,headcount:0,taxSites:0,formalHandover:false,taxRebateEligible:false,...input,riskReleaseDate:input.riskReleaseDate||undefined};this.basisData=data},
    async saveBasis(){if(this.busy||!this.options.canAccount||!this.basisData.plan.rule)return;this.busy=true;try{this.basisData=(await commission('/department/statements/'+this.basisData.statement.id,'post',{...this.basisForm,revision:this.basisData.revision,invoicedAmount:this.basisData.invoicedAmount})).data;this.$message.success('部门提成已核定，请核对下方结果，再生成核算批次');await this.loadStatements();this.$emit('changed')}finally{this.busy=false}}
  }
}
</script>
<style scoped>.notice{margin-bottom:16px}.toolbar,.participant{display:flex;gap:10px;flex-wrap:wrap;align-items:center;margin:14px 0}.grid{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:0 16px}.grid .ant-input-number{width:100%}.hint{font-size:12px;color:#7b8899;line-height:1.7}@media(max-width:760px){.grid{grid-template-columns:1fr}}</style>
