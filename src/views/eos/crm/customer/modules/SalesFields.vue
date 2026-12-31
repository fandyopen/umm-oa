<template>
  <section class="sales-fields">
    <a-row type="flex" :gutter="16">
      <a-col :xs="24" :md="12">
        <a-form-model-item label="商机类型" :required="required">
          <choice-tags title="商机类型" multiple grouped :value="value.opportunityTypes" :options="options.types" placeholder="选择 A / B / C / D 类，可多选" @input="update('opportunityTypes',$event)" />
        </a-form-model-item>
      </a-col>
      <a-col :xs="24" :md="12">
        <a-form-model-item label="跟进节奏">
          <a-select :value="value.frequency" placeholder="请选择跟进节奏" @change="update('frequency',$event)">
            <a-select-option v-for="item in options.frequencies" :key="item.value" :value="item.value">{{ item.label }} · {{ item.dictSort }} 天</a-select-option>
          </a-select>
        </a-form-model-item>
      </a-col>
      <a-col :xs="24" :md="12">
        <a-form-model-item label="预估签约毛利/月">
          <a-input-number :value="value.monthlyProfit" :precision="2" placeholder="元/月，可手填或测算" class="tw-w-full" @change="update('monthlyProfit',$event)" />
        </a-form-model-item>
      </a-col>
      <a-col :xs="24" :md="12">
        <a-form-model-item label="预估签约时间">
          <a-date-picker :value="value.expectedCloseDate" placeholder="请选择日期" value-format="YYYY-MM-DD" class="tw-w-full" @change="update('expectedCloseDate',$event)" />
        </a-form-model-item>
      </a-col>
    </a-row>
    <div class="demand-title">
      <strong>客户需求及报价</strong>
      <span>合计 {{ total }} 人</span>
      <a-button icon="plus" size="small" @click="add">添加岗位</a-button>
      <a-button icon="calculator" type="primary" ghost size="small" @click="showEstimate = !showEstimate">{{ showEstimate ? '收起测算' : '费用测算' }}</a-button>
    </div>
    <div class="positions">
      <div class="grid-row">
        <span>岗位名称</span><span>需求人数</span><span>报价单位</span><span>最新报价</span><span>当月计费量</span>
      </div>
      <div v-for="(row,index) in value.positions" :key="index" class="grid-row">
        <a-input :value="row.name" placeholder="代办业务可留空" :max-length="200" @change="line(index,'name',$event.target.value)" />
        <a-input-number :value="row.count" :min="0" :max="100000" :precision="0" placeholder="人数" @change="line(index,'count',$event)" />
        <a-select :value="row.unit" @change="line(index,'unit',$event)">
          <a-select-option v-for="(label,code) in quoteUnits" :key="code" :value="code">{{ label }}</a-select-option>
        </a-select>
        <a-input-number :value="row.price" :min="0" :precision="2" :max="row.unit==='percent' ? 100 : 999999999999" :placeholder="row.unit==='percent' ? '比例 %' : '单价（元）'" @change="line(index,'price',$event)" />
        <span v-if="row.unit==='m'">按需求人数</span>
        <a-input-number v-else :value="row.quantity" :min="0" :precision="2" :placeholder="quoteQuantity[row.unit]" @change="line(index,'quantity',$event)" />
        <a-button type="link" icon="delete" title="移除岗位" @click="remove(index)" />
      </div>
      <a v-if="!value.positions.length" @click="add">＋ 录入岗位、服务人数和最新报价</a>
    </div>
    <div v-if="showEstimate" class="measure">
      <div>按月填写总人天、总工时、服务人次或计提基数。月单价按人数计算，其他单位不再重复乘人数。</div>
      <div class="demand-title">
        当月服务成本
        <a-input-number :value="value.estimatedCost" :min="0" :precision="2" placeholder="合计（元）" style="width:145px" @change="update('estimatedCost',$event)" />
        <template v-if="!estimate.error">
          服务费 ¥{{ estimate.serviceFeeAmount.toFixed(2) }}
          <strong>{{ estimate.grossMargin == null ? '请确认成本' : '月毛利 ¥' + estimate.grossMargin.toFixed(2) }}</strong>
          <a-button size="small" type="primary" :disabled="estimate.grossMargin == null" @click="update('monthlyProfit',estimate.grossMargin)">回填月毛利</a-button>
        </template>
        <span v-else>{{ estimate.error }}</span>
      </div>
      <small>按服务费减服务成本估算，不含等额代收代付。实际毛利及提成以财务核定为准。</small>
    </div>
    <a-row type="flex" :gutter="16">
      <a-col :xs="24" :md="12"><a-form-model-item label="社保情况">
        <a-textarea :value="value.socialInsurance" :rows="2" placeholder="参保地、购买时间和险种" @change="update('socialInsurance',$event.target.value)" />
      </a-form-model-item></a-col>
      <a-col :xs="24" :md="12"><a-form-model-item label="开票类型">
        <choice-tags title="开票类型" multiple :value="value.invoiceTypes" :options="options.invoices" placeholder="选择客户开票要求，可多选" @input="update('invoiceTypes',$event)" />
      </a-form-model-item></a-col>
      <a-col :xs="24" :md="12"><a-form-model-item label="客户需求">
        <a-textarea :value="value.requirement" :rows="2" placeholder="说明服务范围及客户诉求" @change="update('requirement',$event.target.value)" />
      </a-form-model-item></a-col>
      <a-col :xs="24" :md="12"><a-form-model-item label="业务风险提示">
        <a-textarea :value="value.businessRisk" :rows="2" :max-length="4000" placeholder="垫资、账期、用工风险等" @change="update('businessRisk',$event.target.value)" />
      </a-form-model-item></a-col>
    </a-row>
    <a-collapse :bordered="false">
      <a-collapse-panel key="files" :header="'客户相关资料与商务合同附件（' + (value.customerFiles.length + value.contractDrafts.length) + '）'">
        <sales-files :value="value.customerFiles" @input="update('customerFiles',$event)" @busy="filesBusy=$event" />
        <sales-files draft :value="value.contractDrafts" @input="update('contractDrafts',$event)" @busy="draftsBusy=$event" />
        <small>正式附件由合同管理维护，此处上传签约前的草案。</small>
      </a-collapse-panel>
      <a-collapse-panel key="extra" header="扩展信息 · 预计成交金额、合作意向及历史业务说明">
        <a-form-model-item label="预计成交金额"><a-input-number :value="value.expectedAmount" :min="0" :precision="2" placeholder="用于合同预填和销售统计" style="width:100%" @change="update('expectedAmount',$event)" /></a-form-model-item>
        <a-form-model-item label="合作意向"><a-select :value="value.cooperationIntent" allow-clear @change="update('cooperationIntent',$event)"><a-select-option v-for="level in ['高','中','低']" :key="level">{{ level }}</a-select-option></a-select></a-form-model-item>
        <a-form-model-item v-if="value.potentialCooperation" label="历史潜在合作业务">{{ value.potentialCooperation }}</a-form-model-item>
      </a-collapse-panel>
    </a-collapse>
  </section>
</template>
<script>
import ChoiceTags from './ChoiceTags.vue'
import SalesFiles from './SalesFiles.vue'
import { quoteEstimate, quoteQuantity, quoteUnits, newPosition } from '../quote.js'
export default {
  components:{ ChoiceTags, SalesFiles },
  props:{ value:{type:Object,required:true}, options:{type:Object,required:true}, required:Boolean },
  data:() => ({ quoteUnits, quoteQuantity, showEstimate:false, filesBusy:false, draftsBusy:false }),
  computed:{
    total() { return this.value.positions.reduce((sum,row) => sum + Number(row.count || 0),0) },
    estimate() { return quoteEstimate(this.value.positions,this.value.estimatedCost) },
    busy() { return this.filesBusy || this.draftsBusy }
  },
  watch:{ busy(v) { this.$emit('busy',v) } },
  methods:{
    update(key, value) { this.$emit('input', { ...this.value, [key]:value }) },
    add() { this.update('positions',[...this.value.positions,newPosition()]) },
    remove(i) { this.update('positions',this.value.positions.filter((_,index) => i !== index)) },
    line(i,key,value) {
      const rows = this.value.positions.slice()
      rows[i] = { ...rows[i], ...(key==='unit' ? {quantity:null,price:null} : {}), [key]:value }
      this.update('positions',rows)
    }
  }
}
</script>
<style scoped>
.demand-title { display:flex; align-items:center; flex-wrap:wrap; gap:12px; margin:8px 0 12px }
.demand-title strong { font-size:16px; color:#1c3954 }
.demand-title span { margin-right:auto }
.positions { background:#f7fafc; border:1px solid #e3ebf2; border-radius:8px; padding:10px 16px; margin-bottom:15px; overflow:auto }
.grid-row { display:grid; grid-template-columns:1.5fr 1fr 1.3fr 1.2fr 1.3fr 32px; gap:8px; align-items:center; margin-bottom:7px; min-width:640px }
.grid-row .ant-input-number { width:100% }
.grid-row span { color:#59748c; font-size:13px }
.measure { background:#eaf9f6; padding:12px; margin-bottom:12px; color:#14564d }
</style>
