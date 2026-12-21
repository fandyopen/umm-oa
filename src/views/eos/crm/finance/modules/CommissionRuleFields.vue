<template>
  <div class="commission-rule-fields">
    <a-alert class="notice" type="info" show-icon message="字典编码用于引用，改名不改变计算。编辑规则后仅影响后续选用；项目方案及已核定月份保留快照。" />
    <a-form-model-item label="计算模板"><a-select :value="value.template" @change="changeTemplate"><a-select-option value="transfer">转移外包</a-select-option><a-select-option value="position">岗位外包</a-select-option><a-select-option value="recruitment">代理招聘</a-select-option></a-select></a-form-model-item>
    <div class="rule-grid"><a-form-model-item v-for="f in fields" :key="f[0]" :label="f[1]"><a-input-number :value="value[f[0]]" :min="0" :max="f[0] === 'commercialThreshold' ? 10000000 : 100" :precision="f[0] === 'commercialThreshold' ? 0 : 4" @change="v => set(f[0], v)" /></a-form-model-item></div>
    <p>各项顺序：销售按毛利计提；商务、PM按扣销售应发后的余额计提；中后台扣除前序应发后计提。PM额外乘项目系数；风险暂扣只影响本期待结算，不增加下游分配预算。</p>
    <a-form-model-item label="季度销售奖励"><a-switch :checked="value.quarterEnabled" @change="v=>set('quarterEnabled',v)" /></a-form-model-item>
    <a-form-model-item label="税源地奖励"><a-switch :checked="value.taxBonusEnabled" @change="v=>set('taxBonusEnabled',v)" /></a-form-model-item>
    <div v-for="kind in tierKinds" :key="kind[0]" class="notice"><h4>{{ kind[1] }}</h4><p>{{ kind[2] }}</p><div v-for="(row,index) in value[kind[0]] || []" :key="index" class="tier"><span>起点（元）</span><a-input-number :value="row.from" :min="0" :precision="2" @change="v=>setTier(kind[0],index,'from',v)" /><span>比例（%）</span><a-input-number :value="row.rate" :min="0" :max="100" :precision="4" @change="v=>setTier(kind[0],index,'rate',v)" /><a @click="removeTier(kind[0],index)">移除</a></div><a-button size="small" @click="addTier(kind[0])">添加档位</a-button></div>
    <a-alert type="warning" show-icon message="当前统一口径" description="代理招聘默认销售10%、PM余额×10%×项目系数；风险暂扣按应发提成15%；税源地封顶3%；主管阶梯连续累进。实际税费与已确认返税由财务填写，不按示例税率自动推定。" />
  </div>
</template>
<script>
import { defaultDepartmentRule } from '../departmentRules.js'
export default {
  name: 'CommissionRuleFields', props: { value: { type: Object, required: true } },
  data:()=>({ fields: [['salesRate','销售基础比例（%）'],['pmRate','PM基础比例（%）'],['commercialLow','商务低人数档（%）'],['commercialHigh','商务高人数档（%）'],['commercialThreshold','商务高档起始人数'],['backofficeRate','中后台比例（%）'],['operationRate','运营分摊默认比例（%）'],['riskRate','风险暂扣比例（%）'],['renewalReduction','每年折减百分点'],['renewalFloor','续年最低发放比例（%）'],['marginFloor','最低毛利率（%）'],['taxSiteRate','每个有效税源地比例（%）'],['taxBonusCap','税源地奖励上限（%）']], tierKinds:[['supervisorTiers','主管团队月度分段累进','按起点从小到大填写，每段只按本段比例计算。起始利润保留，低于第一档不计提。'],['quarterTiers','销售季度奖励档位','个人季度毛利达标选择最高一档，不叠加；奖励基数不含风险暂扣及之后释放金额。']] }),
  methods:{
    set(k,v){this.$emit('input',{...this.value,[k]:v})},
    changeTemplate(type){this.$emit('input',defaultDepartmentRule(type))},
    setTier(kind,index,key,value){this.set(kind,this.value[kind].map((row,i)=>i===index?{...row,[key]:value}:row))},
    addTier(kind){const rows=this.value[kind]||[];this.set(kind,[...rows,{from:Number(rows[rows.length-1]?.from||0)+10000,rate:0}])},
    removeTier(kind,index){this.set(kind,this.value[kind].filter((_,i)=>i!==index))}
  }
}
</script>
<style scoped>.rule-grid{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:0 16px}.rule-grid .ant-input-number{width:100%}.tier{display:flex;gap:8px;align-items:center;margin:8px 0;flex-wrap:wrap}.notice{margin:16px 0}p{color:#788494;font-size:12px;line-height:1.7}@media(max-width:760px){.rule-grid{grid-template-columns:1fr}}</style>
