<template>
  <div class="department-profit">
    <div class="filters">
      <a-select v-model="query.deptId" allow-clear placeholder="全部部门" @change="changeDepartment"><a-select-option v-for="d in departments" :key="d.id" :value="d.id">{{ d.name }}</a-select-option></a-select>
      <a-select v-model="query.userId" allow-clear show-search option-filter-prop="children" placeholder="全部人员" @change="load"><a-select-option v-for="u in filteredMembers" :key="u.userId" :value="u.userId">{{ u.userName }}</a-select-option></a-select>
      <a-select v-model="query.customerId" allow-clear show-search option-filter-prop="children" placeholder="全部客户" @change="load"><a-select-option v-for="c in customers" :key="c.id" :value="c.id">{{ c.name }}</a-select-option></a-select>
      <a-input v-model="query.startMonth" type="month" aria-label="开始月份" @change="load" /><span>至</span><a-input v-model="query.endMonth" type="month" aria-label="结束月份" @change="load" />
      <a-button @click="reset">全部期间</a-button><a-button icon="reload" :loading="loading" @click="load">刷新收益</a-button>
    </div>
    <a-alert v-if="error" type="error" show-icon :message="error" />
    <a-spin :spinning="loading">
      <div class="metrics"><div v-for="m in metrics" :key="m.key"><span>{{ m.label }}</span><button v-if="perspective==='customer' && m.key==='projectCount'" class="metric-link" type="button" aria-label="查看部门全部关联项目" @click="$refs.projects.showAll()">{{ summary[m.key] || 0 }}</button><strong v-else :class="{loss:Number(summary[m.key])<0}">{{ m.count ? summary[m.key] || 0 : money(summary[m.key]) }}</strong></div></div>
      <p class="muted">按{{ departmentName }}及下属内部部门、当前账号数据范围统计，包含零业绩人员。点击人员可查看关联项目。部门汇总按项目去重，同一项目多人参与时不重复累加；人员行各自展示关联项目的完整毛利，不作为个人分成。</p>
      <a-alert v-if="!canViewProfit" class="notice" type="info" show-icon message="当前角色未授权查看成本与毛利，可在本部门看板的按钮权限中配置“查看成本与预计毛利”。" />
      <div class="table-wrap"><a-table row-key="userId" :data-source="people" :columns="columns" :pagination="{pageSize:10,showSizeChanger:true}" size="middle">
        <template slot="person" slot-scope="_,r"><a @click="openPerson(r)">{{ r.userName }}</a><div class="muted">{{ r.deptName }}</div></template>
        <template slot="money" slot-scope="value"><span :class="{loss:Number(value)<0}">{{ money(value) }}</span></template>
        <template slot="profit" slot-scope="_,r"><strong :class="{loss:Number(r.grossMargin)<0}">{{ money(r.grossMargin) }}</strong><div class="muted">{{ percent(r.grossMarginRate) }}</div><a-tag v-if="r.pendingCostCount" color="orange">{{ r.pendingCostCount }} 个项目待核对</a-tag></template>
        <template slot="action" slot-scope="_,r"><a @click="openPerson(r)">关联项目</a></template>
      </a-table></div>
      <p class="muted">毛利沿用财务账单的核算结果，缺少成本依据显示待核对；个人提成按核算月份统计，草稿及审批中列为待审批，通过后才计入已核算，纳入工资不等于实际发放。跨多个项目的合同级提成只计个人汇总，未明确项目时不重复摊入各项目。</p>
    </a-spin>
    <department-project-list v-if="perspective==='customer'" ref="projects" :filters="query" />
    <a-drawer :visible="!!selected" :title="selected ? selected.userName + '的关联项目' : ''" width="min(1400px,96vw)" destroy-on-close @close="selected=null"><personal-dashboard v-if="selected" :perspective="perspective" :department-user-id="selected.userId" :subject-name="selected.userName" :initial-period="{startMonth:query.startMonth,endMonth:query.endMonth,customerId:query.customerId}" /></a-drawer>
  </div>
</template>
<script>
import { getDepartmentDashboard } from '/src/api/personalDashboard.js'
import PersonalDashboard from './PersonalDashboard.vue'
import DepartmentProjectList from './DepartmentProjectList.vue'
export default {
  name: 'DepartmentProfitBoard', components: { PersonalDashboard, DepartmentProjectList }, props: { perspective: {type:String,required:true} },
  data:()=>({query:{},people:[],members:[],customers:[],summary:{},canViewProfit:false,canViewCommission:false,loading:false,error:'',selected:null,requestVersion:0}),
  computed:{
    departmentName(){return {customer:'拓展客户部',delivery:'项目部',recruitment:'招聘交付部'}[this.perspective] || '项目部'},
    departments(){return [...new Map(this.members.map(u=>[u.deptId,{id:u.deptId,name:u.deptName}])).values()]},
    filteredMembers(){return this.members.filter(u=>!this.query.deptId||u.deptId===this.query.deptId)},
    metrics(){return [{key:'projectCount',label:'关联项目',count:true},{key:'settlementAmount',label:'客户结算总额'},{key:'netReceivedAmount',label:'净回款总额'},{key:'outstandingAmount',label:'待回款总额'},...(this.canViewProfit?[{key:'costAmount',label:'已核对成本'},{key:'grossMargin',label:'已核对项目毛利'}]:[]),...(this.canViewCommission?[{key:'accountedCommission',label:'人员已核算提成'},{key:'pendingApprovalCommission',label:'待审批提成'}]:[])]},
    columns(){const amount=(title,key)=>({title,dataIndex:key,scopedSlots:{customRender:'money'},sorter:(a,b)=>Number(a[key]||0)-Number(b[key]||0)});return [{title:'人员 / 部门',key:'person',scopedSlots:{customRender:'person'}},{title:'关联项目',dataIndex:'projectCount'},amount('客户结算（元）','settlementAmount'),amount('净回款（元）','netReceivedAmount'),amount('待回款（元）','outstandingAmount'),...(this.canViewProfit?[amount('已核对成本（元）','costAmount'),{title:'项目毛利 / 毛利率',key:'profit',scopedSlots:{customRender:'profit'},sorter:(a,b)=>Number(a.grossMargin||0)-Number(b.grossMargin||0)}]:[]),...(this.canViewCommission?[amount('个人已核算提成','accountedCommission'),amount('待审批提成','pendingApprovalCommission')]:[]),{title:'操作',key:'action',scopedSlots:{customRender:'action'}}]}
  },
  created(){this.load()},beforeDestroy(){this.requestVersion++},
  methods:{
    money(v){return v==null?'—':Number(v).toLocaleString('zh-CN',{minimumFractionDigits:2,maximumFractionDigits:2})},percent(v){return v==null?'—':Number(v).toFixed(2)+'%'},
    changeDepartment(){this.$set(this.query,'userId',undefined);this.load()},reset(){this.query={};this.load()},openPerson(row){this.selected=row},
    async load(){const version=++this.requestVersion;this.loading=true;this.error='';try{const {data}=await getDepartmentDashboard(this.perspective,{...this.query});if(version!==this.requestVersion)return;this.people=data.people||[];this.members=data.members||[];this.customers=data.customers||[];this.summary=data.summary||{};this.canViewProfit=data.canViewProfit;this.canViewCommission=data.canViewCommission}catch(e){if(version!==this.requestVersion)return;this.error=e.message||'部门收益加载失败';this.people=[];this.summary={};this.canViewProfit=false;this.canViewCommission=false}finally{if(version===this.requestVersion)this.loading=false}}
  }
}
</script>
<style scoped>
.department-profit{min-width:0}.filters{display:flex;align-items:center;flex-wrap:wrap;gap:10px;margin:12px 0 18px}.filters .ant-select{width:180px}.filters .ant-input{width:160px}.metrics{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:12px;margin-bottom:14px}.metrics>div{display:flex;flex-direction:column;gap:12px;border:1px solid var(--umm-border-color,#e5e6eb);border-radius:8px;padding:16px;min-width:0}.metrics strong{font-size:23px;overflow-wrap:anywhere}.metrics span,.muted{color:var(--umm-text-secondary,#86909c);font-size:12px}.muted{line-height:1.8}.loss{color:#f5222d}.notice{margin:14px 0}.table-wrap{max-width:100%;overflow-x:auto}.table-wrap /deep/ table{min-width:1050px}.table-wrap /deep/ th,.table-wrap /deep/ td{white-space:normal;overflow-wrap:anywhere}@media(max-width:900px){.metrics{grid-template-columns:repeat(2,minmax(0,1fr))}}
.metric-link{align-self:flex-start;padding:0;border:0;background:transparent;color:var(--umm-primary-color,#0eaa9b);font-size:23px;font-weight:600;cursor:pointer}.metric-link:hover{text-decoration:underline}
</style>
