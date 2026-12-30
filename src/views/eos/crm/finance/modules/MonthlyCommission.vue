<template>
  <div class="monthly-commission">
    <div class="monthly-guide">
      <a-steps :current="workflowStep" size="small">
        <a-step title="项目方案与人员" /><a-step title="客户账单审批并核定" /><a-step title="确认回款" /><a-step title="财务核对提成并审批" /><a-step title="人事读取已批提成" />
      </a-steps>
      <p>客户账单审批并核定后可预估提成。财务确认回款后按比例结算，跨月只计新增差额，退款、冲销会扣回。点击项目明细查看回款进度。</p>
    </div>
    <div class="monthly-filters">
      <label>核算月份 <a-month-picker v-model="period" value-format="YYYY-MM" :allow-clear="false" @change="monthChanged" /></label>
      <a-select v-model="query.deptId" allow-clear placeholder="全部部门" style="width:150px"><a-select-option v-for="d in departments" :key="d.id" :value="d.id">{{ d.name }}</a-select-option></a-select>
      <a-select v-model="query.projectId" allow-clear show-search option-filter-prop="children" placeholder="全部项目" style="width:200px"><a-select-option v-for="p in projectOptions" :key="p.id" :value="p.id">{{ p.name }}</a-select-option></a-select>
      <a-select v-model="query.contractId" allow-clear show-search option-filter-prop="children" placeholder="全部合同" style="width:200px"><a-select-option v-for="c in contractOptions" :key="c.id" :value="c.id">{{ c.name }}</a-select-option></a-select>
      <a-select v-model="query.status" allow-clear placeholder="全部核算状态" style="width:150px"><a-select-option v-for="s in ['draft','rejected','approving','approved','linked']" :key="s" :value="s">{{ s==='linked'?'已通过／已入薪':s==='approved'?'已通过／待入薪':commissionStatus(s) }}</a-select-option></a-select>
      <a-input-search v-model="query.keyword" allow-clear placeholder="搜索员工、客户、项目或合同" style="width:250px" />
      <a-button v-if="query.projectId || query.contractId || query.customerId" @click="clearBusinessFilter">清除业务定位</a-button>
      <a-button icon="reload" :loading="loading" @click="reload()">刷新</a-button>
    </div>
    <a-alert v-if="error" type="error" show-icon :message="error" class="tw-mb-4" />
    <div class="monthly-summary">
      <span>提成员工 <strong>{{ totals.employeeCount }}</strong> 人</span>
      <span>规则计算 <strong>{{ displayAmount(totals,'ruleAmount') }}</strong> 元</span>
      <span>最终提成 <strong>{{ displayAmount(totals,'finalAmount') }}</strong> 元</span>
      <span>已通过待入薪 <strong>{{ money(totals.pendingPayrollAmount) }}</strong> 元</span>
    </div>
    <a-alert v-if="pending.length" type="warning" show-icon class="tw-mb-4" :message="'有 '+pending.length+' 项账单或人员资料待处理，已知金额与待核定来源分别标明。'"><template slot="description"><a @click="pendingVisible=true">查看待处理事项并前往办理</a></template></a-alert>
    <a-alert v-if="needsRecalculation" type="info" show-icon class="tw-mb-4" message="已显示最新计算金额。可直接修改员工最终提成，保存时自动同步草稿。" />
    <div class="monthly-actions">
      <a-button v-if="canGenerate" type="primary" :loading="recalculating" :disabled="futureMonth || saving || submitting || loading" @click="requestGenerate">重新计算本月草稿</a-button>
      <a-button v-if="canEditDraft" :disabled="!selectedEmployees.length || loading || saving || submitting || recalculating" @click="openBulkAdjustment">批量修改员工提成<span v-if="selectedEmployees.length">（{{ selectedEmployees.length }}人）</span></a-button>
      <a-button v-if="canSubmit && (editable || !data.batch)" type="primary" :loading="submitting" :disabled="!!submitBlockedReason" @click="requestSubmit">提交提成审批</a-button>
      <span v-if="data.batch" class="monthly-note">当前核算：{{ commissionStatus(data.batch.status) }} · {{ data.batch.status==='linked'?'已入薪':data.batch.status==='approved'?'待人事入薪':'尚未入薪' }}<pending-workflow :record="data.batch" /></span>
      <span v-else class="monthly-note">当前为未保存草稿，可直接修改员工提成；点击保存后落库，审批通过后供人事入薪。</span>
    </div>
    <p v-if="canSubmit && (editable || !data.batch) && submitBlockedReason && !loading && !submitting" class="monthly-note">暂不能提交：{{ submitBlockedReason }}</p>
    <p class="monthly-note">勾选员工后可批量修改最终提成；提交审批按本月整份提成表办理。提交时校验并保存当前金额，审批通过后交人事入薪。</p>
    <a-table :data-source="groups" :loading="loading" row-key="key" :row-selection="canEditDraft ? employeeSelection : undefined" :pagination="{pageSize:15}" :scroll="{x:1160}">
      <a-table-column title="员工／部门" :width="180" fixed="left"><template slot-scope="_,r"><a @click="selectedGroup=r">{{ r.name }}</a><small>{{ r.deptName || '公司直属' }}</small></template></a-table-column>
      <a-table-column title="关联项目" :width="210"><template slot-scope="_,r"><a v-if="r.projectCount" @click="selectedGroup=r">{{ r.projectCount }} 个项目</a><span v-else>未关联项目</span><small v-for="name in r.projectNames.slice(0,2)" :key="name">{{ name }}</small><small v-if="r.projectCount>2">点击查看全部项目</small></template></a-table-column>
      <a-table-column title="系统计算提成（元）" :width="170"><template slot-scope="_,r">{{ displayAmount(r,'ruleAmount') }}<small v-if="r.changed">含最新计算预览</small></template></a-table-column>
      <a-table-column title="最终提成（元）" :width="160"><template slot-scope="_,r"><strong>{{ displayAmount(r,'finalAmount') }}</strong></template></a-table-column>
      <a-table-column title="核算／入薪状态" :width="180"><template slot-scope="_,r"><a-tag v-for="s in rowStatuses(r)" :key="s" :color="s==='linked'?'green':s==='approved'?'blue':s==='approving'?'orange':undefined">{{ s==='linked'?'已通过·已入薪':s==='approved'?'已通过·待入薪':commissionStatus(s) }}</a-tag><small v-if="r.reasons.length">{{ r.reasons[0] }}</small></template></a-table-column>
      <a-table-column title="操作" fixed="right" :width="150"><template slot-scope="_,r"><a @click="selectedGroup=r">项目明细</a><a v-if="canEditDraft" class="tw-ml-3" @click="openAdjustment(r)">修改提成</a></template></a-table-column>
    </a-table>
    <a-alert v-if="!loading && !groups.length && !error" type="info" show-icon class="tw-mt-4" message="本月暂无符合条件的员工提成" description="请确认客户账单审批、财务核定、回款及提成人员份额；可从上方待处理事项进入办理。" />
    <a-drawer :visible="!!selectedGroup" :title="selectedGroup ? selectedGroup.name+' · 项目提成明细' : '项目提成明细'" width="min(1420px,96vw)" @close="selectedGroup=null">
      <template v-if="selectedGroup">
        <a-alert type="info" show-icon class="tw-mb-4" message="未回款部分仅供预估。部分回款时，本期提成上限为对应的可结算差额。审批通过后，人事按最终确认金额生成工资。" />
        <a-table :data-source="sourceDetails" row-key="key" :pagination="{pageSize:10}" :scroll="{x:1750}" size="small">
          <a-table-column title="项目／客户账单" :width="220" fixed="left"><template slot-scope="_,r">{{ r.projectName || r.contractName || '未归属调整' }}<small>{{ r.contractName }}</small><small>{{ r.serviceMonth }}</small><a v-if="r.statementId" @click="prepareSource({...r,actionKind:'statement'})">查看账单 #{{ r.statementId }}</a></template></a-table-column>
          <a-table-column title="核定毛利（元）" :width="135"><template slot-scope="_,r">{{ detailMoney(r.grossMargin) }}</template></a-table-column>
          <a-table-column title="提成基数（元）" :width="140"><template slot-scope="_,r">{{ detailMoney(r.commissionBase) }}<small v-if="r.calculation">{{ r.calculation.commissionBasis==='service_fee'?'服务费／差价':'毛利' }}</small></template></a-table-column>
          <a-table-column title="方案／提成角色" :width="190"><template slot-scope="_,r">{{ r.ruleName || r.rule?.name || '财务调整' }}<small>{{ departmentRoleName(r.side) }}<span v-if="r.rule && r.rule.version!=null"> · V{{ r.rule.version }}</span></small></template></a-table-column>
          <a-table-column title="比例／个人份额" :width="140"><template slot-scope="_,r">{{ r.rate==null?'历史口径':r.rate+'%' }}<small v-if="r.share!=null">个人份额 {{ r.share }}%</small></template></a-table-column>
          <a-table-column title="个人应计（元）" :width="130"><template slot-scope="_,r">{{ detailMoney(r.accruedAmount) }}</template></a-table-column>
          <a-table-column title="预估（未回款）" :width="140"><template slot-scope="_,r">{{ r.calculationMode==='bill_net_cash' ? detailMoney(r.waitingAmount) : '—' }}</template></a-table-column>
          <a-table-column title="已回款提成（元）" :width="150"><template slot-scope="_,r">{{ detailMoney(r.receivedCommission) }}</template></a-table-column>
          <a-table-column title="已核算／占用（元）" :width="145"><template slot-scope="_,r">{{ detailMoney(r.reservedAmount) }}</template></a-table-column>
          <a-table-column title="本月提成（元）" :width="140"><template slot-scope="_,r"><strong>{{ detailMoney(r.monthlyAmount) }}</strong><small v-if="r.side==='manual'">财务调整</small></template></a-table-column>
          <a-table-column title="核对说明／下一步" :width="220"><template slot-scope="_,r"><small v-for="reason in r.reasons || []" :key="reason">{{ reason }}</small><small v-if="r.reason">{{ r.reason }}</small><small v-if="r.calculationMode==='bill_confirmed'">历史账单计提</small><small v-if="r.calculationMode==='bill_net_cash'">净回款进度 {{ r.receiptPercent }}%</small><a v-if="r.actionKind" @click="prepareSource(r)">{{ actionName(r.actionKind) }}</a></template></a-table-column>
        </a-table>
      </template>
    </a-drawer>
    <a-drawer :visible="pendingVisible" title="提成核算待处理事项" width="min(900px,96vw)" @close="pendingVisible=false">
      <p>先处理项目方案和人员，再核定已审批的客户账单。开票并确认回款后，回到本页核对提成并提交审批。</p>
      <a-list :data-source="pending"><a-list-item slot="renderItem" slot-scope="r"><a-list-item-meta :title="[r.projectName || r.contractName,r.serviceMonth].filter(Boolean).join(' · ')" :description="r.reason" /><a v-if="r.kind" @click="preparePending(r)">{{ actionName(r.kind) }}</a></a-list-item></a-list>
    </a-drawer>
    <a-modal :visible="!!adjustment" title="修改员工提成草稿" ok-text="保存草稿" width="min(900px,96vw)" :confirm-loading="saving" @cancel="adjustment=null" @ok="saveAdjustment">
      <template v-if="adjustment"><a-alert type="info" show-icon class="tw-mb-4" message="未回款的账单不能提前结算。部分回款时可调低本期金额，收齐后可核对修正最终提成。" />
        <p v-if="adjustment.lockedAmount">本月已提交／已审批锁定金额：{{ money(adjustment.lockedAmount) }} 元；本次仅修改下方草稿金额。</p>
        <a-select v-model="adjustment.userId" show-search option-filter-prop="children" placeholder="选择内部员工" style="width:100%" @change="personChanged"><a-select-option v-for="p in people" :key="p.id" :value="p.id">{{ p.name }} · {{ p.deptName || '公司直属' }}</a-select-option></a-select>
        <a-table :data-source="adjustment.sources" row-key="attributionId" :pagination="false" size="small" class="tw-my-4"><a-table-column title="项目／合同"><template slot-scope="_,r">{{ r.projectName }}<small>{{ r.contractName }} {{ r.serviceMonth }}</small></template></a-table-column><a-table-column title="系统计算（元）"><template slot-scope="_,r">{{ detailMoney(r.ruleAmount) }}</template></a-table-column><a-table-column title="最终提成（元）"><template slot-scope="_,r"><a-input-number v-model="r.amount" :precision="2" :disabled="r.cashLocked" :max="r.cashLimited ? r.ruleAmount : 999999999999.99" :min="-999999999999.99" style="width:160px" /></template></a-table-column></a-table>
        <p><strong>本批最终提成：{{ money(adjustedTotal) }} 元</strong></p>
      </template>
    </a-modal>
    <a-modal :visible="!!bulkAdjustment" title="批量修改员工提成" ok-text="保存全部修改" width="min(1200px,96vw)" :confirm-loading="saving" :mask-closable="!saving" :closable="!saving" :body-style="{maxHeight:'72vh',overflowY:'auto'}" @cancel="closeBulkAdjustment" @ok="saveBulkAdjustment">
      <template v-if="bulkAdjustment">
        <a-alert type="info" show-icon class="tw-mb-4" message="仅修改勾选员工。未回款部分不可提前结算，部分回款时可调低本期提成。" />
        <a-table :data-source="bulkAdjustment.rows" row-key="key" :pagination="false" size="small" :scroll="{x:900}">
          <a-table-column title="员工／部门" :width="170"><template slot-scope="_,r">{{ r.name }}<small>{{ r.deptName || '公司直属' }}</small></template></a-table-column>
          <a-table-column title="项目／合同" :width="260"><template slot-scope="_,r">{{ r.projectName }}<small>{{ r.contractName }} {{ r.serviceMonth }}</small></template></a-table-column>
          <a-table-column title="系统计算（元）" :width="150"><template slot-scope="_,r">{{ detailMoney(r.ruleAmount) }}</template></a-table-column>
          <a-table-column title="最终提成（元）" :width="180"><template slot-scope="_,r"><a-input-number v-model="r.amount" :precision="2" :disabled="r.cashLocked" :max="r.cashLimited ? r.ruleAmount : 999999999999.99" :min="-999999999999.99" style="width:160px" /></template></a-table-column>
        </a-table>
        <p class="tw-mt-4"><strong>已选 {{ bulkAdjustment.employeeCount }} 人 · 最终提成合计：{{ money(bulkTotal) }} 元</strong></p>
      </template>
    </a-modal>
  </div>
</template>
<script>
import { commission } from '/src/api/eos/crm/commission.js'
import { money } from '/src/views/enterprise/hr/hrShared.js'
import { departmentRoleName } from '../departmentRules.js'
import { editableCommission, commissionStatus, filterCommissionLines, commissionTotals, monthlyWorkingLines, employeeFinalAmounts, monthlyEmployeeRows, employeeCommissionDetails } from '../commissionMonthly.js'
const thisMonth = () => new Date().toLocaleDateString('sv-SE', {timeZone:'Asia/Shanghai'}).slice(0,7)
export default {
  props: { canGenerate:Boolean, canAdjust:Boolean, canSubmit:Boolean, people:{type:Array,default:()=>[]} },
  data:()=>({period:thisMonth(),batchId:undefined,data:{lines:[],batches:[],pending:[]},query:{deptId:undefined,status:undefined,keyword:'',projectId:undefined,contractId:undefined},loading:false,error:'',sequence:0,selectedGroup:null,pendingVisible:false,adjustment:null,bulkAdjustment:null,selectedEmployeeKeys:[],saving:false,recalculating:false,submitting:false}),
  computed:{
    editable(){return editableCommission(this.data.batch)},
    canEditDraft(){return this.canAdjust&&!this.futureMonth&&(this.editable||!this.data.batch&&this.canGenerate)},
    selectedEmployees(){return this.groups.filter(r=>this.selectedEmployeeKeys.map(String).includes(String(r.key))&&!r.unknownCount)},
    employeeSelection(){return {selectedRowKeys:this.selectedEmployeeKeys,onChange:keys=>{this.selectedEmployeeKeys=keys},getCheckboxProps:row=>({props:{disabled:!!row.unknownCount || this.saving || this.submitting || this.recalculating,title:row.unknownCount?'请先核定项目资料':''}})}},
    bulkTotal(){return (this.bulkAdjustment?.rows || []).reduce((sum,r)=>sum+Math.round(Number(r.amount || 0)*100),0)/100},
    submitBlockedReason(){
      if(this.loading || this.recalculating)return '正在更新提成数据';if(this.saving)return '请先完成正在保存的修改';if(this.submitting)return '正在提交审批';if(this.futureMonth)return '不能提交未来月份的提成';if(this.error)return this.error
      const pending=(this.data.pending || []).find(r=>['plan','basis','statement'].includes(r.kind));if(pending)return [pending.projectName || pending.contractName,pending.reason].filter(Boolean).join('：')
      const unknown=(this.data.progress || []).find(r=>r.statementId!==0 && r.availableAmount==null);if(unknown)return (unknown.projectName || unknown.name || '项目')+'：'+((unknown.reasons || []).join('；') || '请先核定提成资料')
      const preview=this.data.previewLines || this.workingLines.filter(r=>this.editable?Number(r.batchId)===Number(this.data.batch.id):!Number(r.batchId));if(!preview.length)return '本月没有可提交的提成明细'
      if(!(this.data.editSignature || this.data.previewSignature))return '请刷新后核对当前提成金额';return ''
    },
    futureMonth(){return this.period>thisMonth()},
    workingLines(){return monthlyWorkingLines(this.data)},
    lines(){return filterCommissionLines(this.workingLines,{...this.query,status:undefined})},
    progress(){return filterCommissionLines(this.data.progress || [],{...this.query,status:undefined}).filter(r=>r.statementId!==0)},
    groups(){return monthlyEmployeeRows(this.lines,this.progress,this.data.batch).filter(row=>!this.query.status||this.rowStatuses(row).includes(this.query.status))},
    totals(){const rows=this.groups,unknownCount=rows.reduce((sum,row)=>sum+row.unknownCount,0);return {...commissionTotals(this.lines,this.progress),employeeCount:rows.length,unknownCount,ruleAmount:rows.length&&rows.every(r=>r.ruleAmount==null)?null:rows.reduce((sum,row)=>sum+Math.round(Number(row.ruleAmount || 0)*100),0)/100,financialAdjustment:rows.reduce((sum,row)=>sum+Math.round(row.financialAdjustment*100),0)/100,finalAmount:rows.length&&rows.every(r=>r.finalAmount==null)?null:rows.reduce((sum,row)=>sum+Math.round(Number(row.finalAmount || 0)*100),0)/100,pendingPayrollAmount:rows.reduce((sum,row)=>sum+Math.round(row.pendingPayrollAmount*100),0)/100}},
    needsRecalculation(){if(!this.editable)return false;if(this.data.needsRecalculation)return true;return (this.data.progress || []).some(p=>{const saved=(this.data.lines || []).filter(l=>Number(l.batchId)===Number(this.data.batch.id)&&Number(l.userId)===Number(p.userId)&&Number(l.attributionId)===Number(p.attributionId)&&l.side===p.side).reduce((sum,l)=>sum+Math.round(Number(l.automaticAmount || 0)*100),0);return p.availableAmount==null?saved!==0:saved!==Math.round(Number(p.availableAmount)*100)})},
    departments(){return [...new Map([...(this.data.lines || []),...(this.data.progress || [])].filter(r=>r.deptId).map(r=>[r.deptId,{id:r.deptId,name:r.deptName || '未命名部门'}])).values()]},
    projectOptions(){return this.businessOptions('project')},contractOptions(){return this.businessOptions('contract')},
    pending(){
      const progress=(this.data.progress || []).filter(r=>r.statementId!==0&&r.actionKind&&(r.reasons || []).length)
        .map(r=>({...r,kind:r.actionKind,reason:r.reasons.join('；')}))
      const rows=[...progress,...(this.data.pending || [])].filter(r=>
        (!this.query.projectId || String(r.projectId)===String(this.query.projectId)) &&
        (!this.query.contractId || String(r.contractId)===String(this.query.contractId)) &&
        (!this.query.customerId || String(r.customerId)===String(this.query.customerId)))
      return [...new Map(rows.map(r=>[(r.statementId || r.projectId)+':'+r.kind,r])).values()]
    },
    workflowStep(){if(this.data.batch&&['approved','linked'].includes(this.data.batch.status)&&!this.groups.some(r=>r.changed))return 4;return this.pending.some(r=>r.kind==='plan')?0:this.pending.some(r=>['basis','statement'].includes(r.kind))?1:(this.data.progress || []).some(r=>r.actionKind==='receipt')&&!this.data.previewLines?.length?2:3},
    sourceDetails(){return employeeCommissionDetails(this.selectedGroup,this.data.batch)},
    adjustedTotal(){return (this.adjustment?.sources || []).reduce((sum,r)=>sum+Math.round(Number(r.amount || 0)*100),0)/100}
  },
  mounted(){this.readRoute();this.reload()},watch:{'$route.query'(){this.readRoute();this.reload()},query:{deep:true,handler(){this.selectedEmployeeKeys=[]}}},
  methods:{
    money,departmentRoleName,commissionStatus,
    rowStatuses(row){return [...new Set(row.statuses.map(status=>['preview','available','awaiting'].includes(status)?'draft':status))]},
    businessOptions(type){return [...new Map([...(this.data.lines || []),...(this.data.progress || []),...(this.data.pending || [])].filter(r=>r[type+'Id']).map(r=>[String(r[type+'Id']),{id:String(r[type+'Id']),name:r[type+'Name']}])).values()]},
    displayAmount(row,key){return row[key]==null?'待核定':this.money(row[key])+(row.unknownCount?'（另'+row.unknownCount+'项待核定）':'')},
    detailMoney(value){return value==null?'—':this.money(value)},
    progressValue(row,key){if(row.hasProgress===false)return '—';if(row.hasProgress===true){const unknown=row[key+'Unknown'] || 0;if(unknown===row.progressCount&&unknown>0)return '待核定／汇总';return this.money(row[key])+(unknown?'（另'+unknown+'项待核定）':'')}return row[key]==null?'待核定／汇总':this.money(row[key])},
    actionName(kind){return {plan:'确认项目方案与人员',basis:'核定账单毛利／提成',invoice:'办理实际开票',receipt:'查看回款资料',statement:'查看／登记账单',performance:'查看历史业绩归属'}[kind] || '查看资料'},
    prepareSource(row){this.selectedGroup=null;this.$emit('prepare',{...row,kind:row.actionKind})},
    preparePending(row){this.pendingVisible=false;this.$emit('prepare',row)},
    readRoute(){const q=this.$route.query || {};if(/^\d{4}-\d{2}$/.test(q.period || ''))this.period=q.period;for(const key of ['projectId','contractId','customerId'])this.$set(this.query,key,q[key] || undefined)},
    clearBusinessFilter(){for(const key of ['projectId','contractId','customerId'])this.$set(this.query,key,undefined)},
    async reload(selection){if(selection?.period){this.period=selection.period;this.batchId=selection.id || undefined}if(selection?.id)this.batchId=selection.id;const sequence=++this.sequence;this.loading=true;this.error='';this.selectedGroup=null;this.selectedEmployeeKeys=[]
      try{const response=await commission('/monthly','get',{period:this.period,batchId:this.batchId});if(sequence!==this.sequence)return;this.data=response.data || {lines:[],batches:[],pending:[]};this.error=this.data.calculationError || ''}
      catch(e){if(sequence===this.sequence){this.data={lines:[],batches:[],pending:[]};this.error=e.message || '月度提成加载失败，请重试'}}finally{if(sequence===this.sequence)this.loading=false}},
    monthChanged(){this.batchId=undefined;this.adjustment=null;this.bulkAdjustment=null;this.reload()},
    editContext(){return {batchId:this.editable?this.data.batch.id:0,revision:this.editable?this.data.batch.revision:undefined,period:this.period,cutoffDate:this.data.cutoffDate,editSignature:this.data.editSignature || this.data.previewSignature}},
    async requestGenerate(){if(!this.canGenerate || this.futureMonth || this.recalculating || this.saving || this.submitting || this.loading)return;this.recalculating=true;try{const response=await commission('/monthly/recalculate','post',{period:this.period,batchId:this.editable?this.data.batch.id:0});await this.reload({period:this.period});this.$emit('changed');this.$message.success(response.data?.empty?'本月暂无可计算的提成':response.data?.unchanged?'已是最新，无需更新':'本月提成已重新计算，手动修改的最终金额保留')}finally{this.recalculating=false}},
    requestSubmit(){if(!this.canSubmit || this.submitting)return;if(this.submitBlockedReason)return this.$message.warning(this.submitBlockedReason);this.submitting=true;this.$emit('submit',{...this.editContext(),monthlyWorksheet:true},()=>{this.submitting=false})},
    employeeAmountRows(user){const context=this.editContext();const lines=this.workingLines.filter(r=>context.batchId?Number(r.batchId)===Number(context.batchId):!Number(r.batchId));return employeeFinalAmounts(lines,this.data.progress || [],user)},
    openBulkAdjustment(){if(!this.canEditDraft || !this.selectedEmployees.length)return;const rows=this.selectedEmployees.flatMap(person=>this.employeeAmountRows(person.userId).map(source=>({...source,key:person.userId+':'+source.attributionId,userId:person.userId,name:person.name,deptName:person.deptName})));this.bulkAdjustment={...this.editContext(),employeeCount:this.selectedEmployees.length,rows}},
    closeBulkAdjustment(){if(!this.saving)this.bulkAdjustment=null},
    async saveBulkAdjustment(){if(this.saving || !this.canEditDraft || !this.bulkAdjustment)return;const draft=this.bulkAdjustment;const invalid=draft.rows.find(r=>r.amount==null || !Number.isFinite(Number(r.amount)));if(invalid)return this.$message.warning(invalid.name+'：请填写有效的最终提成金额');const employees=new Map();for(const row of draft.rows){if(!employees.has(row.userId))employees.set(row.userId,{userId:row.userId,sourceAmounts:[]});employees.get(row.userId).sourceAmounts.push({attributionId:row.attributionId,amount:row.amount})}this.saving=true;try{await commission('/monthly/employees/bulk-amounts','post',{batchId:draft.batchId,revision:draft.revision,period:draft.period,cutoffDate:draft.cutoffDate,editSignature:draft.editSignature,employees:[...employees.values()]});this.bulkAdjustment=null;await this.reload();this.$emit('changed');this.$message.success('已保存 '+employees.size+' 名员工的最终提成')}finally{this.saving=false}},
    openAdjustment(row){if(!this.canEditDraft)return;this.adjustment={userId:row?.userId,sources:[],batchId:this.editable?this.data.batch.id:0,revision:this.editable?this.data.batch.revision:undefined,period:this.period,cutoffDate:this.data.cutoffDate,editSignature:this.data.editSignature || this.data.previewSignature,lockedAmount:0};if(row)this.personChanged(row.userId)},
    sourceFinal(row){return row.amount},
    setSourceFinal(row,value){row.amount=value},
    personChanged(user){const lines=this.workingLines.filter(r=>this.adjustment.batchId?Number(r.batchId)===Number(this.adjustment.batchId):!Number(r.batchId));const locked=(this.data.lines || []).filter(r=>Number(r.userId)===Number(user)&&['approving','approved','linked'].includes(r.batchStatus)).reduce((sum,r)=>sum+Math.round(Number(r.amount || 0)*100),0)/100;this.adjustment={...this.adjustment,userId:user,sources:employeeFinalAmounts(lines,this.data.progress || [],user),lockedAmount:locked}},
    async saveAdjustment(){if(this.saving||!this.canEditDraft)return;if(!this.adjustment?.userId)return this.$message.warning('请选择内部员工');if(this.adjustment.sources.some(r=>r.amount==null||!Number.isFinite(Number(r.amount))))return this.$message.warning('请先核定项目资料，并填写有效的最终提成金额');this.saving=true
      try{const draft=this.adjustment;await commission('/monthly/employees/amounts','post',{batchId:draft.batchId,userId:draft.userId,sourceAmounts:draft.sources.map(r=>({attributionId:r.attributionId,amount:r.amount})),revision:draft.revision,period:draft.period,cutoffDate:draft.cutoffDate,editSignature:draft.editSignature});this.adjustment=null;await this.reload();this.$emit('changed');this.$message.success('员工最终提成已保存，提交审批前仍可修改')}finally{this.saving=false}}
  }
}
</script>
<style scoped>
.monthly-guide{padding:18px 20px;background:#f7fbfb;border:1px solid #e6f2ef;border-radius:8px;margin-bottom:20px}.monthly-guide p{margin:14px 0 0;color:#718096;line-height:1.7}.monthly-filters,.monthly-actions{display:flex;flex-wrap:wrap;gap:12px;align-items:center;margin-bottom:18px}.monthly-filters label{display:flex;align-items:center;gap:8px}.monthly-summary{display:flex;gap:14px 30px;flex-wrap:wrap;padding:16px 18px;background:#f7f9fc;border-radius:8px;margin-bottom:18px}.monthly-summary strong{color:var(--umm-primary,#0eb3a2);font-size:18px}.monthly-note,small{color:#7b8493}small{display:block;font-size:12px;margin-top:4px}.monthly-note{line-height:1.7}@media(max-width:700px){.monthly-guide{padding:12px}.monthly-guide /deep/ .ant-steps{display:block}.monthly-summary{gap:12px}}
</style>
