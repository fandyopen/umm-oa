<template>
  <page-header-wrapper :breadcrumb="$store.getters.breadcrumb">
    <div class="personal-project-workspace">
      <a-alert v-if="error" class="notice" type="error" show-icon :message="error" />
      <a-alert v-if="query.contractId" class="notice" type="info" show-icon :message="`当前查看合同 #${query.contractId} 的关联项目，仅展示本人有权查看的项目。`"><template slot="description"><a @click="clearContractFilter">清除合同筛选</a></template></a-alert>
      <a-card :bordered="false" class="section-card">
        <div class="section-heading"><h3>经营看板</h3><span class="muted">按当前客户、职责及招聘服务筛选，包含历史项目</span></div>
        <template v-if="canViewBusiness">
          <div class="period"><span>统计月份</span><a-radio-group v-model="period" size="small" @change="changePeriod"><a-radio-button value="all">累计</a-radio-button><a-radio-button value="month">本月</a-radio-button><a-radio-button value="year">本年</a-radio-button><a-radio-button value="custom">自定义</a-radio-button></a-radio-group><a-input v-model="query.startMonth" type="month" aria-label="开始月份" @change="customPeriod" /><span>至</span><a-input v-model="query.endMonth" type="month" aria-label="结束月份" @change="customPeriod" /></div>
          <p class="muted period-note">月份只筛选金额，不隐藏没有当期账单或回款的项目。待回款按截止日 {{ asOf || '—' }} 统计。</p>
        </template>
        <a-spin :spinning="loading">
          <div class="metric-grid" :class="{'with-profit':canViewProfit,'counts-only':!canViewBusiness}"><div v-for="card in cards" :key="card.key" class="metric-card"><span>{{ card.label }}</span><button v-if="canOpenCard(card.key)" type="button" class="metric-value-link" :aria-label="`查看${card.label}`" @click="openCard(card.key)">{{ summary[card.key] || 0 }}</button><strong v-else-if="['estimatedCommission','receivedCommission'].includes(card.key)"><commission-balance :row="summary" :field="card.key" /></strong><strong v-else :class="{loss:Number(summary[card.key])<0}">{{ card.count ? summary[card.key] || 0 : card.percent ? percent(summary[card.key]) : money(summary[card.key]) }}</strong><small>{{ card.hint }}</small></div></div>
          <template v-if="canViewBusiness">
            <div class="secondary"><span>签约金额（合同去重）：{{ money(summary.signedAmount) }}</span><span>退款／冲销：{{ money(summary.refundedAmount) }}</span><span>逾期未收：{{ money(summary.overdueAmount) }}</span><span>已核销：{{ money(summary.writeoffAmount) }}</span></div>
            <a-alert v-if="canViewProfit && summary.pendingCostCount" class="notice" type="warning" show-icon :message="`${summary.pendingCostCount} 个项目暂无完整成本核对依据，毛利合计仅包含已核对的账单部分。`" />
            <a-alert v-if="!canViewProfit" class="notice" type="info" show-icon message="成本与毛利按独立权限开放，当前账号可查看结算、回款及本人提成。" />
            <a-collapse v-if="unassigned.length || pendingCosts.length" class="notice">
              <a-collapse-panel v-if="unassigned.length" key="unassigned" :header="`客户／合同待分配项目金额（${unassigned.length} 项）`"><p class="muted">这些金额计入本人负责客户的经营汇总，尚未分配到项目，不重复摊入下方各项目。</p><div v-for="c in unassigned" :key="c.sourceKey" class="pending-row"><span>{{ c.customerName }} · {{ c.contractName || '手工应收' }}<small>{{ c.title }} · {{ c.serviceMonth || '未设置月份' }}</small></span><span>结算 {{ money(c.settlementAmount) }}<small>净回款 {{ money(c.netReceivedAmount) }} · 待收 {{ money(c.outstandingAmount) }}</small></span></div></a-collapse-panel>
              <a-collapse-panel v-if="canViewProfit && pendingCosts.length" key="costs" :header="`待分配及核对成本（${pendingCosts.length} 笔）`"><div v-for="c in pendingCosts" :key="c.id" class="pending-row"><span>{{ c.customerName }} · {{ c.contractName || '客户成本' }} · {{ c.category }}</span><strong>{{ money(c.amount) }}</strong></div></a-collapse-panel>
            </a-collapse>
          </template>
          <a-alert v-else class="notice" type="info" show-icon message="当前账号可查看本人关联项目。经营金额及本人提成需另行授权，项目查看权限保留。" />
        </a-spin>
      </a-card>
      <a-card id="my-projects" ref="projectSection" :bordered="false" class="section-card project-section">
        <div class="section-heading"><div><h3>我的项目 <span class="count">{{ total }}</span></h3><p class="muted">项目状态：{{ listStateLabel }}，共 {{ total }} 个；上方关联项目总数 {{ summary.projectCount || 0 }} 个。项目状态和排序只影响本列表，客户、职责和招聘服务筛选同步更新经营汇总。</p></div><div class="list-tools"><div class="project-state-filter"><span class="muted">项目状态</span><a-select v-model="query.listStatus" aria-label="项目状态" @change="listChanged"><a-select-option value="all">全部项目状态</a-select-option><a-select-option v-for="s in states" :key="s.value" :value="s.value">{{ s.label }}</a-select-option></a-select></div><a-button icon="reload" :loading="loading" @click="load">刷新</a-button><a-select v-model="query.sort" aria-label="项目排序" @change="listChanged"><a-select-option value="newest">创建时间最新</a-select-option><a-select-option v-if="canViewBusiness" value="netReceivedAmount">净回款从高到低</a-select-option><a-select-option v-if="canViewProfit" value="grossMargin">毛利从高到低</a-select-option></a-select></div></div>
        <a-form layout="inline" class="filters" @submit.prevent="search">
          <a-form-item><a-input v-model="query.keyword" allow-clear placeholder="项目 / 客户 / 合同 / 负责人" @pressEnter="search" /></a-form-item>
          <a-form-item><a-select v-model="query.customerId" allow-clear show-search option-filter-prop="children" placeholder="全部客户" @change="search"><a-select-option v-for="c in customers" :key="c.id" :value="String(c.id)">{{ c.name }}</a-select-option></a-select></a-form-item>
          <a-form-item><a-select v-model="query.role" allow-clear placeholder="我在项目中的职责" @change="search"><a-select-option v-for="r in roles" :key="r.code" :value="r.code">{{ r.label }}</a-select-option></a-select></a-form-item>
          <a-form-item><a-select v-model="query.recruitmentRequired" allow-clear placeholder="全部招聘服务" @change="recruitmentChanged"><a-select-option value="1">需要招聘</a-select-option><a-select-option value="0">不需要招聘</a-select-option></a-select></a-form-item>
          <a-form-item><a-button type="primary" html-type="submit">查询</a-button><a-button class="reset" @click="reset">重置</a-button></a-form-item>
        </a-form>
        <div class="table-wrap" :class="{ 'with-money': canViewBusiness }"><a-table class="project-action-table" :columns="columns" :data-source="rows" row-key="id" :loading="loading" :pagination="pagination" :expanded-row-keys="expandedKeys" size="middle" @change="changePage" @expand="expand">
          <template slot="actions" slot-scope="_,r">
            <project-row-actions
              :row="r" personal :expanded="expandedKeys.includes(r.id)"
              @open="(tab, intent) => openSpace(r, tab, intent)"
              @action="expand(!expandedKeys.includes(r.id), r)" @changed="load"
            />
          </template>
          <template slot="expandedRowRender" slot-scope="r"><a-descriptions size="small" :column="{xs:1,sm:2,lg:3}"><a-descriptions-item label="项目起止日期">{{ r.projectStartDate || '—' }} ～ {{ r.projectEndDate || '—' }}</a-descriptions-item><a-descriptions-item label="销售负责人">{{ r.salesName || '—' }}</a-descriptions-item><a-descriptions-item label="项目负责人">{{ r.managerName || '未指定' }}</a-descriptions-item><a-descriptions-item v-if="r.recruitmentRequired" label="交付负责人">{{ r.ownerName || '待分配' }}</a-descriptions-item><a-descriptions-item label="办事负责人">{{ r.handlerName || '—' }}</a-descriptions-item><a-descriptions-item label="服务内容">{{ (r.serviceContents || []).join('、') || '未设置' }}</a-descriptions-item><a-descriptions-item v-if="r.recruitmentRequired" label="招聘进度">需求 {{ r.headcount || 0 }} 人 · 已入职 {{ r.hired || 0 }} 人 · 保证期通过 {{ r.guaranteed || 0 }} 人</a-descriptions-item><a-descriptions-item label="交接状态">{{ handoverStates[r.handoverStatus] || '待填写' }}</a-descriptions-item><a-descriptions-item v-if="perspective==='delivery'" label="最近月度履约">{{ r.latestFulfillmentMonth ? r.latestFulfillmentMonth + ' · ' + (fulfillmentStates[r.latestFulfillmentStatus] || r.latestFulfillmentStatus) : '暂无记录' }}</a-descriptions-item></a-descriptions></template>
        </a-table></div>
        <a-collapse class="notice"><a-collapse-panel key="rules" header="统计口径与金额说明"><ul class="rules"><li>按本人用户 ID 的销售、项目、交付、办理、招聘顾问、协作及创建关系展示，兼任多个职责只计一次。项目毛利不代表个人提成。</li><li>上方统计包含历史项目，下方默认履约中；草稿和无当期账单的项目仍可查询。结算、回款和提成按所选月份统计，待收按截止日计算。</li><li>关联合同包含本人负责、创建及项目关联且有权查看的各状态合同，已删除合同不计入；未签署合同只计数量。点击客户和合同卡片进入同范围列表，点击项目总数查看下方全部状态项目。</li><li>经营金额只取生效收费节点、已确认账单及实际到账。草稿、审批中和作废财务单不计入；缺少成本依据显示待核对，不按成本为零计算毛利。</li><li>月结提成按账单服务月份统计，财务确认发布后显示金额。未发布显示待财务人员核查，重新核查期间保留上次发布金额。点击金额可查看明细。实际入薪以财务核算审批为准。</li><li><template v-if="perspective==='customer'">客户／合同未分配项目的金额单列展示。</template><template v-else>仅统计本人关联项目，客户未建项目的合同及手工应收不计入。</template>工资个人明细、成本毛利及项目维护操作继续各自授权。</li></ul></a-collapse-panel></a-collapse>
      </a-card>

    </div>
  </page-header-wrapper>
</template>
<script>
import dayjs from 'dayjs'
import { getPersonalWorkspace } from '/src/api/personalDashboard.js'
import { projectStatuses, statusInfo, handoverStatusLabels } from '/src/views/eos/delivery/shared.js'
import ProjectRowActions from '../delivery/components/ProjectRowActions.vue'
import ProjectListCell from '../delivery/components/ProjectListCell.vue'
import { projectListColumns } from '../delivery/projectList.js'
import { myProjectRoles, projectSpaceLocation } from '/src/utils/projectPortfolio.js'
export default {
  name: 'PersonalProjectWorkspace',
  components: { ProjectRowActions },
  props: { perspective: {type:String,default:'customer'} },
  data() { return { query:this.defaultQuery(),period:'all',rows:[],summary:{},customers:[],unassigned:[],pendingCosts:[],total:0,canViewBusiness:false,canViewProfit:false,asOf:'',canViewContracts:false,contractQuery:{},canViewCustomers:false,customerQuery:{},loading:false,error:'',requestVersion:0,expandedKeys:[],states:projectStatuses,roles:myProjectRoles,handoverStates:handoverStatusLabels,fulfillmentStates:{pending:'待办理',approving:'待审批',completed:'本月已完成',rejected:'已退回',withdrawn:'已撤回'} } },
  computed: {
    pagination() { return {current:this.query.pageNum,pageSize:this.query.pageSize,total:this.total,showSizeChanger:true,showTotal:total=>`共 ${total} 个项目`} },
    listStateLabel() { return this.query.listStatus==='all'?'全部项目状态':statusInfo(this.query.listStatus).label },
    cards() { return [{key:'customerCount',label:'关联客户',count:true,hint:'按客户去重'},{key:'contractCount',label:'关联合同',count:true,hint:this.canViewContracts?'所有状态按合同去重，点击查看':'所有状态按合同去重'},{key:'projectCount',label:'关联项目总数',count:true,hint:'包含草稿及历史项目'},...(this.canViewBusiness?[{key:'settlementAmount',label:'客户结算总额',hint:'所选月份有效账单／收费节点'},{key:'netReceivedAmount',label:'净回款总额',hint:'实际到账扣除退款和冲销'},{key:'outstandingAmount',label:'待回款总额',hint:'截至期末，已扣核销'},{key:'estimatedCommission',label:'预估提成（未回款）',hint:'已发布且尚未回款部分'},{key:'receivedCommission',label:'已回款提成',hint:'按累计净回款计算，点击查看'}]:[]),...(this.canViewProfit?[{key:'grossMargin',label:'已核对部分预计毛利',hint:'不包含待核对成本的部分'},{key:'grossMarginRate',label:'预计毛利率',percent:true,hint:'按已核对账单金额计算'}]:[])] },
    columns() {
      return projectListColumns(this.$createElement, ProjectListCell, {
        personal: true, business: this.canViewBusiness, profit: this.canViewProfit,
        commission: this.canViewBusiness, open: row => this.openSpace(row)
      })
    }
  },
  watch: {
    '$route.hash'(value) { if(value==='#my-projects') this.scrollProjects() },
    '$route.query'() { if(this.$route.path===`/${this.perspective==='customer'?'crm':this.perspective}/my-dashboard`){this.applyRouteQuery();this.load()} }
  },
  created() { this.applyRouteQuery();this.load() },
  beforeDestroy() { this.requestVersion++ },
  methods: {
    canOpenCard(key) { return key==='projectCount'||key==='contractCount'&&this.canViewContracts||key==='customerCount'&&this.canViewCustomers },
    openCard(key) { if(!this.canOpenCard(key))return;if(key==='contractCount')return this.openContracts();if(key==='customerCount')return this.$router.push({path:'/crm/customers',query:{...this.customerQuery}}).catch(error=>{if(error.name!=='NavigationDuplicated')throw error});this.query.listStatus='all';this.query.pageNum=1;this.load();this.scrollProjects() },
    openContracts() { if(this.canViewContracts)return this.$router.push({path:'/crm/contracts/list',query:{...this.contractQuery}}).catch(error=>{if(error.name!=='NavigationDuplicated')throw error}) },
    defaultQuery() { return {listStatus:'active',sort:'newest',pageNum:1,pageSize:20,...(this.perspective==='recruitment'?{recruitmentRequired:'1'}:{})} },
    applyRouteQuery() { this.query=this.defaultQuery();const q=this.$route.query;for(const key of ['keyword','customerId','contractId','role','recruitmentRequired','listStatus','startMonth','endMonth'])if(q[key]!==undefined)this.$set(this.query,key,q[key]);this.period=this.query.startMonth||this.query.endMonth?'custom':'all' },
    clearContractFilter() { this.$delete(this.query,'contractId');if(this.$route.query.contractId){const query={...this.$route.query};delete query.contractId;return this.$router.replace({path:this.$route.path,query,hash:'#my-projects'})}this.search() },
    recruitmentChanged(value) { this.$set(this.query,'recruitmentRequired',value==null?'':value);this.search() },
    money(value) { return value==null?'—':Number(value).toLocaleString('zh-CN',{minimumFractionDigits:2,maximumFractionDigits:2}) },
    percent(value) { return value==null?'—':Number(value).toFixed(2)+'%' },
    async load() { const version=++this.requestVersion;this.loading=true;this.error='';try{const response=await getPersonalWorkspace(this.perspective,{...this.query});if(version!==this.requestVersion)return;const data=response.data;this.rows=data.rows||[];this.total=data.total||0;this.summary=data.summary||{};this.canViewContracts=data.canViewContracts===true;this.contractQuery=data.contractQuery||{};this.canViewCustomers=data.canViewCustomers===true;this.customerQuery=data.customerQuery||{};this.customers=data.customers||[];this.unassigned=data.unassigned||[];this.pendingCosts=data.pendingCosts||[];this.canViewBusiness=data.canViewBusiness===true;this.canViewProfit=data.canViewProfit===true;this.asOf=data.asOf||'';this.expandedKeys=[];if(/^[1-9][0-9]*$/.test(String(this.$route.query.projectId||'')))this.openSpace({id:this.$route.query.projectId},this.$route.query.tab||'overview');if(this.$route.hash==='#my-projects')this.scrollProjects()}catch(error){if(version===this.requestVersion){this.error=error.message||'加载失败，请重试';this.rows=[];this.total=0;this.summary={};this.canViewContracts=false;this.contractQuery={};this.canViewCustomers=false;this.customerQuery={};this.unassigned=[];this.pendingCosts=[];this.canViewBusiness=false;this.canViewProfit=false}}finally{if(version===this.requestVersion)this.loading=false} },
    search() { this.query.pageNum=1;this.load() },
    listChanged() { this.query.pageNum=1;this.load() },
    changePage(page) { this.query.pageNum=page.current;this.query.pageSize=page.pageSize;this.load() },
    reset() { this.query=this.defaultQuery();this.period='all';this.load() },
    changePeriod() { const now=dayjs();this.$set(this.query,'startMonth',this.period==='month'?now.format('YYYY-MM'):this.period==='year'?now.format('YYYY')+'-01':undefined);this.$set(this.query,'endMonth',['all','custom'].includes(this.period)?undefined:now.format('YYYY-MM'));this.search() },
    customPeriod() { this.period='custom';if(this.query.startMonth&&this.query.endMonth&&this.query.startMonth>this.query.endMonth){this.error='开始月份不能晚于结束月份';return}this.search() },
    expand(open,row) { this.expandedKeys=open?[...new Set([...this.expandedKeys,row.id])]:this.expandedKeys.filter(id=>id!==row.id) },
    scrollProjects() { this.$nextTick(()=>this.$refs.projectSection?.$el?.scrollIntoView({behavior:'smooth',block:'start'})) },
    openSpace(row,tab='overview',intent) {
      const location=projectSpaceLocation(row.id,this.perspective,tab)
      if (intent) location.query.intent=intent
      return this.$router.push(location).catch(error=>{if(error.name!=='NavigationDuplicated')this.$message.error(error.message)}) },

  }
}
</script>
<style scoped>
.personal-project-workspace{min-width:0}.section-heading{display:flex;align-items:flex-start;justify-content:space-between;gap:16px}.section-heading h3{margin:0 0 8px}.section-heading p{margin:0}.muted,small{font-size:12px;color:var(--umm-text-secondary,#86909c)}small{display:block}.filters{display:flex;gap:10px;flex-wrap:wrap;margin-top:16px}.filters .ant-form-item{margin:0}.filters .ant-input{width:265px}.filters .ant-select{min-width:155px}.reset{margin-left:8px}.section-card + .section-card{margin-top:16px}.period{display:flex;gap:10px;flex-wrap:wrap;align-items:center;margin:16px 0 8px}.period .ant-input{width:150px}.period-note{margin-bottom:14px}.metric-grid{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:12px}.metric-grid.with-profit{grid-template-columns:repeat(5,minmax(0,1fr))}.metric-grid.counts-only{grid-template-columns:repeat(3,minmax(0,1fr))}.metric-card{position:relative;display:flex;flex-direction:column;gap:10px;min-width:0;padding:16px;border:1px solid var(--umm-border-color,#e5e6eb);border-radius:8px}.metric-card>span{font-size:13px;color:var(--umm-text-secondary,#86909c)}.metric-card strong{font-size:24px;line-height:1.3;overflow-wrap:anywhere;font-variant-numeric:tabular-nums}.metric-value-link{display:block;align-self:flex-start;border:0;background:transparent;padding:0;color:var(--umm-primary-color,#0eaa9b);font-size:24px;line-height:1.3;font-weight:600;font-variant-numeric:tabular-nums;cursor:pointer;text-align:left}.metric-value-link::after{content:"";position:absolute;inset:0;border-radius:8px}.metric-value-link:hover::after,.metric-value-link:focus-visible::after{box-shadow:inset 0 0 0 1px var(--umm-primary-color,#0eaa9b)}.metric-value-link:hover{text-decoration:underline}.metric-value-link:focus-visible{outline:2px solid var(--umm-primary-color,#0eaa9b);outline-offset:4px}.metric-card small{min-height:32px;line-height:16px}.secondary{display:flex;flex-wrap:wrap;gap:12px 22px;margin-top:16px;font-size:12px}.notice{margin:16px 0}.project-section{scroll-margin-top:110px}.count{display:inline-block;background:var(--umm-primary-light,#e6f7f5);color:var(--umm-primary-color,#0eaa9b);border-radius:12px;padding:0 8px;font-size:13px;line-height:22px}.list-tools{display:flex;flex-wrap:wrap;gap:10px}.list-tools .ant-select{min-width:155px}.table-wrap{max-width:100%;overflow-x:auto;margin-top:16px}.table-wrap /deep/ table{width:100%;min-width:1310px}.table-wrap.with-money /deep/ table{min-width:1840px}.table-wrap /deep/ th,.table-wrap /deep/ td{white-space:normal;overflow-wrap:anywhere}.table-wrap /deep/ .ant-table-thead>tr>th,.table-wrap /deep/ .ant-table-tbody>tr>td{padding:12px 10px}.loss{color:#f5222d}.pending-row{display:flex;justify-content:space-between;gap:16px;padding:10px 0;border-bottom:1px solid var(--umm-border-color,#eee);font-size:12px}.rules{font-size:12px;line-height:1.9;padding-left:18px;margin:0}@media(max-width:1200px){.section-heading{flex-wrap:wrap}.metric-grid,.metric-grid.with-profit{grid-template-columns:repeat(2,minmax(0,1fr))}}@media(max-width:600px){.filters .ant-form-item,.filters .ant-select,.filters .ant-input{width:100%}.metric-grid{grid-template-columns:repeat(2,minmax(0,1fr))}.metric-card{padding:12px}.metric-card strong{font-size:20px}.section-heading{gap:8px}.period{gap:8px}.period .ant-input{width:135px}.pending-row{flex-direction:column;gap:4px}}
.project-state-filter{display:flex;align-items:center;gap:8px}.project-state-filter>span{white-space:nowrap}.table-wrap /deep/ .ant-table-thead>tr>th{white-space:nowrap;word-break:keep-all}
</style>
