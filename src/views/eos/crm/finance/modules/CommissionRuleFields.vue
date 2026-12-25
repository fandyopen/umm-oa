<template>
  <div class="commission-rule-fields">
    <a-form-model-item label="项目净利润公式类型" required><a-select :value="rates.netProfitType" placeholder="选择公式类型，与方案名称独立关联" @change="setFormula"><a-select-option v-for="type in profitTypes" :key="type.value" :value="type.value">{{ type.label }}</a-select-option></a-select></a-form-model-item>
    <a-alert v-if="profitDefinition" class="notice" type="info" show-icon message="项目净利润" :description="'项目净利润＝'+profitDefinition.formula+'。应发业务提成对应销售提成，按本方案比例计算。'" />
    <a-alert class="notice" type="info" show-icon message="各部门提成＝同一份核定提成基数 × 对应比例。" description="应发业务提成即销售提成；公式不包含的部门比例固定为0，其他比例合计不超过100%。项目毛利润与提成基数分别沿用客户账单核定结果。" />
    <div class="rule-grid"><a-form-model-item v-for="f in fields" :key="f[0]" :label="f[1]"><a-input-number :value="rates[f[0]]" :disabled="profitDefinition && profitDefinition.excluded.includes(f[0])" :min="0" :max="100" :precision="4" @change="v => set(f[0], v)" /><small v-if="profitDefinition && profitDefinition.excluded.includes(f[0])">此公式不参与该项提成，固定为0</small></a-form-model-item></div>
    <p :class="{invalid:total>100}">比例合计：{{ total }}%<span v-if="total>100">，不能超过100%</span></p>
  </div>
</template>
<script>
import { fourDepartmentRates, netProfitTypes, netProfitDefinition } from '../departmentRules.js'
export default {
  name:'CommissionRuleFields',props:{value:{type:Object,required:true}},
  data:()=>({profitTypes:netProfitTypes,fields:[['salesRate','销售比例（%）'],['pmRate','PM比例（%）'],['commercialRate','商务比例（%）'],['backofficeRate','中后台比例（%）']]}),
  computed:{rates(){return fourDepartmentRates(this.value)},profitDefinition(){return netProfitDefinition(this.rates)},total(){return this.fields.reduce((sum,f)=>sum+Math.round(Number(this.rates[f[0]] || 0)*10000),0)/10000}},
  methods:{set(key,value){this.$emit('input',{...this.rates,[key]:value})},setFormula(type){const definition=netProfitTypes.find(item=>item.value===type);if(!definition)return;this.$emit('input',{...this.rates,netProfitType:type,...Object.fromEntries(definition.excluded.map(key=>[key,0]))})}}
}
</script>
<style scoped>.rule-grid{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:0 16px}.rule-grid .ant-input-number{width:100%}.notice{margin:16px 0}p{color:#788494;font-size:12px;line-height:1.7}.invalid{color:#f5222d}@media(max-width:760px){.rule-grid{grid-template-columns:1fr}}</style>
