<template>
  <section class="department-project-list">
    <div class="section-heading"><h3>部门项目 <span class="count">{{ total }}</span></h3><a-button icon="reload" :loading="loading" @click="load">刷新项目</a-button></div>
    <p class="muted">按部门人员关联的项目去重，使用本卡片的筛选条件。默认展示履约中项目，可切换查看历史；月份只筛选金额，没有当期账单的项目仍会显示。</p>
    <div class="scope-filters">
      <a-select v-model="query.deptId" allow-clear placeholder="全部部门" aria-label="部门项目部门" @change="changeDepartment"><a-select-option v-for="d in options.departments || []" :key="d.id" :value="d.id">{{ d.name }}</a-select-option></a-select>
      <a-select v-model="query.userId" allow-clear show-search option-filter-prop="children" placeholder="全部人员" aria-label="部门项目人员" @change="search"><a-select-option v-for="u in filteredMembers" :key="u.id" :value="u.id">{{ u.name }}</a-select-option></a-select>
      <a-select v-model="query.customerId" allow-clear show-search option-filter-prop="children" placeholder="全部客户" aria-label="部门项目客户" @change="search"><a-select-option v-for="c in options.customers || []" :key="c.id" :value="c.id">{{ c.name }}</a-select-option></a-select>
      <span>金额月份</span><a-input v-model="query.startMonth" type="month" aria-label="部门项目开始月份" @change="search" /><span>至</span><a-input v-model="query.endMonth" type="month" aria-label="部门项目结束月份" @change="search" />
    </div>
    <a-form layout="inline" class="project-filters" @submit.prevent="search">
      <a-form-item><a-input v-model="query.keyword" allow-clear placeholder="项目、编号、客户、合同或负责人" aria-label="部门项目关键词" @pressEnter="search" /></a-form-item>
      <a-form-item label="项目状态"><a-select v-model="query.status" aria-label="部门项目状态" @change="search"><a-select-option value="all">全部状态</a-select-option><a-select-option v-for="s in states" :key="s.value" :value="s.value">{{ s.label }}</a-select-option></a-select></a-form-item>
      <a-form-item><a-select v-model="query.recruitmentRequired" allow-clear placeholder="全部招聘服务" @change="search"><a-select-option value="1">需要招聘</a-select-option><a-select-option value="0">不需要招聘</a-select-option></a-select></a-form-item>
      <a-form-item><a-select v-model="query.sort" @change="search"><a-select-option value="newest">创建时间最新</a-select-option><a-select-option value="netReceivedAmount">净回款最高</a-select-option><a-select-option v-if="canViewProfit" value="grossMargin">项目毛利最高</a-select-option></a-select></a-form-item>
      <a-form-item><a-button type="primary" html-type="submit">查询</a-button><a-button class="reset" @click="reset">重置</a-button></a-form-item>
    </a-form>
    <a-alert v-if="error" class="notice" type="error" show-icon :message="error" />
    <div class="table-wrap"><a-table row-key="id" :columns="columns" :data-source="rows" :loading="loading" :pagination="pagination" :expanded-row-keys="expandedKeys" :locale="{emptyText:'当前筛选下没有部门项目，可切换项目状态或调整部门、人员及客户筛选。'}" size="middle" @change="changePage" @expand="expand">
      <template slot="project" slot-scope="_,r"><a v-if="r.canOpenSpace" @click="openSpace(r)">{{ r.name }}</a><strong v-else>{{ r.name }}</strong><small>{{ r.code }}</small><div>{{ r.customerName }}</div><small>合同：{{ r.contractName || '—' }}</small><a-tag :color="contractState(r).color">合同状态：{{ contractState(r).label }}</a-tag></template>
      <template slot="people" slot-scope="_,r"><div>销售：{{ r.salesName || '—' }}</div><small>项目负责人：{{ r.managerName || '未指定' }}</small><small>办事负责人：{{ r.handlerName || '—' }}</small></template>
      <template slot="projectStatus" slot-scope="_,r"><a-tag :color="state(r).color">{{ state(r).label }}</a-tag><pending-workflow :record="r" /></template>
      <template slot="service" slot-scope="_,r"><div>{{ r.serviceTypeLabel || r.serviceType || '未设置类型' }}</div><a-tag :color="r.recruitmentRequired?'blue':undefined">招聘：{{ r.recruitmentRequired?'是':'否' }}</a-tag><small>{{ (r.serviceContents || []).join('、') || '未设置服务内容' }}</small></template>
      <template slot="settlement" slot-scope="_,r"><div>{{ money(r.settlementAmount) }}</div><small>服务费 {{ money(r.serviceFeeAmount) }}</small></template>
      <template slot="cash" slot-scope="_,r"><div>净回款 {{ money(r.netReceivedAmount) }}</div><small>待收 {{ money(r.outstandingAmount) }}</small></template>
      <template slot="profit" slot-scope="_,r"><strong :class="{loss:Number(r.grossMargin)<0}">{{ money(r.grossMargin) }}</strong><small>成本 {{ money(r.costAmount) }}</small><small>毛利率 {{ percent(r.grossMarginRate) }}</small><a-tag v-if="r.costPending" color="orange">{{ r.costStatus }}</a-tag></template>
      <template slot="netProfit" slot-scope="_,r"><a-tooltip :title="r.netProfitFormula || r.netProfitStatus || '待核定账单与提成公式'"><strong :class="{loss:Number(r.projectNetProfit)<0}">{{ r.projectNetProfit==null?'待核定':money(r.projectNetProfit) }}</strong></a-tooltip><small>{{ r.netProfitStatus }}</small></template>
      <template slot="commission" slot-scope="_,r"><div>{{ money(r.accountedCommission) }}</div><small>待审批 {{ money(r.pendingApprovalCommission) }}</small></template>
      <template slot="time" slot-scope="value">{{ formatTime(value) }}</template>
      <template slot="action" slot-scope="_,r"><div class="row-actions"><a v-if="r.canOpenSpace" @click="openSpace(r)">项目空间</a><small v-else>未授权查看项目空间</small><a @click="expand(!expandedKeys.includes(r.id),r)">{{ expandedKeys.includes(r.id)?'收起资料':'项目资料' }}</a></div></template>
      <template slot="expandedRowRender" slot-scope="r"><a-descriptions size="small" :column="{xs:1,sm:2,lg:3}"><a-descriptions-item label="项目开始时间">{{ r.projectStartDate || '—' }}</a-descriptions-item><a-descriptions-item label="项目结束时间">{{ r.projectEndDate || '—' }}</a-descriptions-item><a-descriptions-item label="服务内容">{{ (r.serviceContents || []).join('、') || '未设置' }}</a-descriptions-item></a-descriptions></template>
    </a-table></div>
    <p class="muted">金额与人员收益使用相同核算依据，项目毛利不代表个人提成；提成仅汇总当前部门人员且明确归属该项目的记录。成本、毛利和项目空间操作继续按独立权限开放。</p>
  </section>
</template>
<script>
import { getCrmDepartmentProjects } from '/src/api/personalDashboard.js'
import { projectStatuses, statusInfo, projectLifecycleStatus, formatTime } from '/src/views/eos/delivery/shared.js'
import { displayContractStatus } from '/src/views/eos/crm/contract/shared.js'
import { projectSpaceLocation } from '/src/utils/projectPortfolio.js'
export default {
  name:'DepartmentProjectList',
  props:{options:{type:Object,default:()=>({})}},
  data(){return {query:this.defaultQuery(),rows:[],total:0,canViewProfit:false,canViewCommission:false,loading:false,error:'',requestVersion:0,expandedKeys:[],states:projectStatuses}},
  computed:{
    filteredMembers(){return (this.options.users || []).filter(u=>!this.query.deptId||String(u.deptId)===String(this.query.deptId))},
    pagination(){return {current:this.query.pageNum,pageSize:this.query.pageSize,total:this.total,showSizeChanger:true,showTotal:total=>`共 ${total} 个项目`}},
    columns(){const slot=(title,key,width)=>({title,key,width,scopedSlots:{customRender:key}});return [slot('项目 / 客户 / 合同','project',240),slot('相关负责人','people',180),slot('项目状态','projectStatus',140),slot('项目服务','service',180),slot('结算 / 服务费（元）','settlement',150),slot('回款情况（元）','cash',160),...(this.canViewProfit?[slot('毛利 / 成本（元）','profit',170),slot('项目净利润（元）','netProfit',160)]:[]),...(this.canViewCommission?[slot('部门人员提成（元）','commission',165)]:[]),{title:'创建时间',dataIndex:'createTime',width:165,scopedSlots:{customRender:'time'}},slot('操作','action',135)]}
  },
  created(){this.load()},beforeDestroy(){this.requestVersion++},
  methods:{
    formatTime,
    defaultQuery(){return {deptId:undefined,userId:undefined,customerId:undefined,startMonth:undefined,endMonth:undefined,keyword:'',status:'active',recruitmentRequired:undefined,sort:'newest',pageNum:1,pageSize:10}},
    money(value){return value==null?'—':Number(value).toLocaleString('zh-CN',{minimumFractionDigits:2,maximumFractionDigits:2})},percent(value){return value==null?'—':Number(value).toFixed(2)+'%'},
    state(row){return statusInfo(projectLifecycleStatus(row))},contractState(row){return displayContractStatus({status:row.contractStatus,deleted:row.contractDeleted})},
    async load(){const version=++this.requestVersion;this.loading=true;this.error='';try{const {data}=await getCrmDepartmentProjects({...this.query});if(version!==this.requestVersion)return;this.rows=data.rows||[];this.total=data.total||0;this.canViewProfit=data.canViewProfit===true;this.canViewCommission=data.canViewCommission===true;this.expandedKeys=[]}catch(e){if(version!==this.requestVersion)return;this.error=e.message||'部门项目加载失败，请刷新重试';this.rows=[];this.total=0;this.canViewProfit=false;this.canViewCommission=false}finally{if(version===this.requestVersion)this.loading=false}},
    changeDepartment(){this.query.userId=undefined;return this.search()},
    search(){this.query.pageNum=1;return this.load()},reset(){this.query=this.defaultQuery();return this.load()},
    async showAll(scope=this.query){const selected=Object.fromEntries(['deptId','userId','customerId','startMonth','endMonth'].filter(key=>scope[key]!=null).map(key=>[key,scope[key]]));this.query={...this.defaultQuery(),...selected,status:'all'};await this.load();this.$el?.scrollIntoView({behavior:'smooth',block:'start'})},
    changePage(page){this.query.pageNum=page.current;this.query.pageSize=page.pageSize;return this.load()},
    expand(open,row){this.expandedKeys=open?[...new Set([...this.expandedKeys,row.id])]:this.expandedKeys.filter(id=>id!==row.id)},
    async openSpace(row){if(!row.canOpenSpace)return;try{await this.$router.push(projectSpaceLocation(row.id,'customer-board'))}catch(error){if(error.name!=='NavigationDuplicated')this.$message.error(error.message)}}
  }
}
</script>
<style scoped>
.department-project-list{min-width:0;scroll-margin-top:110px}.section-heading{display:flex;align-items:center;justify-content:space-between;gap:12px}.section-heading h3{margin:0}.count{display:inline-block;padding:0 8px;border-radius:12px;background:var(--umm-primary-light,#e6f7f5);color:var(--umm-primary-color,#0eaa9b);font-size:13px;line-height:22px}
.scope-filters,.project-filters{display:flex;align-items:center;flex-wrap:wrap;gap:10px;margin:16px 0}.scope-filters .ant-select{width:180px}.scope-filters .ant-input{width:155px}.project-filters .ant-form-item{margin:0}.project-filters .ant-input{width:280px}.project-filters .ant-select{min-width:145px}.reset{margin-left:8px}
.table-wrap{max-width:100%;overflow-x:auto;margin:16px 0}.table-wrap /deep/ table{min-width:1550px}.table-wrap /deep/ th,.table-wrap /deep/ td{white-space:normal;overflow-wrap:anywhere}.table-wrap .ant-tag{white-space:normal;margin:4px 4px 3px 0}.row-actions{display:flex;flex-direction:column;gap:10px}.muted,small{font-size:12px;color:var(--umm-text-secondary,#86909c);line-height:1.8}small{display:block}.loss{color:#f5222d}.notice{margin:16px 0}@media(max-width:650px){.project-filters .ant-input,.project-filters .ant-select,.project-filters .ant-form-item,.scope-filters .ant-select{width:100%}}
</style>
