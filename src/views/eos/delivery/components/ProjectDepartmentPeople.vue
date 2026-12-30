<template>
  <div class="project-department-people">
    <p class="muted">按系统设置中项目管理的业务部门及下属部门统计授权人员，包含零业绩人员。项目数包含历史；点击项目数查看该人员全部状态的关联项目。同一项目多人参与时，人员毛利不可直接相加。</p>
    <div class="table-wrap"><a-table :columns="columns" :data-source="people" row-key="userId" :pagination="{pageSize:10,showSizeChanger:true}" size="middle">
      <template slot="person" slot-scope="_,row"><a @click="$emit('select',row)">{{ row.userName }}</a><small>{{ row.deptName }}</small></template>
      <template slot="count" slot-scope="value,row"><a @click="$emit('select',row)">{{ value || 0 }}</a></template>
      <template slot="estimatedCommission" slot-scope="_, person"><commission-balance :row="person" field="estimatedCommission" /></template>
        <template slot="receivedCommission" slot-scope="_, person"><commission-balance :row="person" field="receivedCommission" /></template>
        <template slot="money" slot-scope="value"><span :class="{loss:Number(value)<0}">{{ money(value) }}</span></template>
      <template slot="profit" slot-scope="_,row"><span :class="{loss:Number(row.grossMargin)<0}">{{ money(row.grossMargin) }}</span><small>{{ row.grossMarginRate==null?'—':Number(row.grossMarginRate).toFixed(2)+'%' }}</small><a-tag v-if="row.pendingCostCount" color="orange">{{ row.pendingCostCount }} 个项目待核对</a-tag></template>
      <template slot="action" slot-scope="_,row"><a @click="$emit('select',row)">关联项目</a></template>
    </a-table></div>
  </div>
</template>
<script>
export default {
  name:'ProjectDepartmentPeople',
  props:{people:{type:Array,default:()=>[]},canViewBusiness:Boolean,canViewProfit:Boolean,canViewCommission:Boolean},
  computed:{columns(){const amount=(title,key)=>({title,dataIndex:key,scopedSlots:{customRender:['estimatedCommission','receivedCommission'].includes(key)?key:'money'},sorter:(a,b)=>Number(a[key]||0)-Number(b[key]||0)});return [{title:'人员 / 部门',key:'person',scopedSlots:{customRender:'person'}},{title:'关联项目（含历史）',dataIndex:'projectCount',scopedSlots:{customRender:'count'}},...(this.canViewBusiness?[amount('客户结算（元）','settlementAmount'),amount('净回款（元）','netReceivedAmount'),amount('待回款（元）','outstandingAmount')]:[]),...(this.canViewProfit?[amount('已核对成本（元）','costAmount'),{title:'项目毛利 / 毛利率',key:'profit',scopedSlots:{customRender:'profit'},sorter:(a,b)=>Number(a.grossMargin||0)-Number(b.grossMargin||0)}]:[]),...(this.canViewCommission?[amount('预估提成（未回款）','estimatedCommission'),amount('已回款提成','receivedCommission')]:[]),{title:'操作',key:'action',scopedSlots:{customRender:'action'}}]}},
  methods:{money(value){return value==null?'—':Number(value).toLocaleString('zh-CN',{minimumFractionDigits:2,maximumFractionDigits:2})}}
}
</script>
<style scoped>
.table-wrap{max-width:100%;overflow-x:auto}.table-wrap /deep/ table{width:100%;min-width:760px}.table-wrap /deep/ th,.table-wrap /deep/ td{white-space:normal;overflow-wrap:anywhere}.muted,small{font-size:12px;color:var(--umm-text-secondary,#86909c);line-height:1.8}small{display:block}.loss{color:#f5222d}
</style>
