<template>
  <div class="employee-wages">
    <a-alert class="notice" type="info" show-icon message="姓名须为员工真实姓名；岗位、平台等名称请填入服务岗位。按手机号匹配，已有资料可复用，生效后自动进入项目员工名册。" />
    <div v-for="(row,index) in rows" :key="row.key || row.phone || index" class="wage-card">
      <div class="wage-heading"><strong>员工 {{ index + 1 }} {{ row.name }}</strong><a v-if="!supplement" @click="$emit('remove',row)">移除</a></div>
      <div class="wage-fields">
        <div v-for="field in visibleFields" :key="field[0]" class="wage-field">
          <label>{{ field[1] }}<span v-if="!['contractStart','contractEnd','incomeTax'].includes(field[0])" class="required"> *</span></label>
          <a-auto-complete v-if="field[0]==='positionName'" :value="row.positionName" :data-source="positionOptions" :filter-option="filterPosition" :disabled="locked(row,field[0])" :max-length="200" placeholder="选择上方岗位，也可直接输入" style="width:100%" @change="value=>setPosition(row,value)" />
          <a-input-number v-else-if="['payrollAmount','incomeTax'].includes(field[0])" :value="row[field[0]] || 0" :disabled="supplement" :min="0" :precision="2" style="width:100%" @change="value=>{$set(row,field[0],value==null?0:value);$emit('change')}" />
          <a-date-picker v-else-if="['startDate','contractStart','contractEnd'].includes(field[0])" v-model="row[field[0]]" value-format="YYYY-MM-DD" :disabled="locked(row,field[0])" style="width:100%" @change="$emit('change')" />
          <a-input v-else v-model="row[field[0]]" :disabled="locked(row,field[0])" :max-length="field[0]==='phone'?11:200" @change="$emit('change')" />
        </div>
      </div>
      <template v-if="detailed && serviceFields.length">
        <div class="wage-heading"><strong>本月服务录入（元）</strong></div>
        <p v-if="row.legacyNetReference != null" class="muted">原核定实发 {{ row.legacyNetReference }} 元，请根据原始资料填写应发及扣款，不自动倒推。</p>
        <div class="wage-fields"><div v-for="field in serviceFields" :key="field[0]" class="wage-field"><label>{{ field[0]==='grossPay'&&companyBearsIncomeTax ? '约定工资（公司另承担个税）' : field[1] }}</label><a-input-number :value="row[field[0]] || 0" :min="field[0]==='wageAdjustment'?undefined:0" :precision="2" style="width:100%" @change="value=>{$set(row,field[0],value==null?0:value);$emit('change')}" /></div></div>
        <p class="muted">{{ companyBearsIncomeTax ? '个税默认0，由公司另行承担，不从约定工资扣除；填写财务核定税额。' : '个税默认0，从应发工资扣除，已包含在工资中。' }}社保、公积金、商保由后续人事、财务核对补录。</p>
      </template>
      <div v-if="check.rows && check.rows[index]" class="match-result"><a-tag :color="check.rows[index].status === 'conflict' ? 'red' : check.rows[index].ready ? 'green' : 'orange'">{{ labels[check.rows[index].status] || '待检查' }}</a-tag>{{ check.rows[index].message }} <a v-if="check.rows[index].employeePath" @click="$router.push(check.rows[index].employeePath)">查看员工档案</a></div>
    </div>
    <a-empty v-if="!rows.length" description="请添加本期服务人员" />
    <p class="muted">首次录入补齐人员及本项目所需资料；劳动合同日期可选填。新账号仅有本人已发布工资条权限，首次登录请管理员在组织架构设置密码，已有账号密码和角色保持原设置。</p>
  </div>
</template>
<script>
import { AutoComplete } from 'ant-design-vue'
import { projectEmployeeCostFieldsFor } from '../../crm/finance/employeeCosts.js'
export const employeeWageFields = [['name','员工真实姓名'],['phone','手机号'],['positionName','服务岗位'],['startDate','项目开始日期'],['accountName','收款户名'],['bankName','银行名称'],['bankAccount','银行账号'],['payrollAmount','核定实发工资'],['incomeTax','税费（个人所得税）'],['contractStart','劳动合同开始日期'],['contractEnd','劳动合同截止日期']]
export default {
  name:'ProjectEmployeeWages',
  components:{AAutoComplete:AutoComplete},
  props:{rows:{type:Array,default:()=>[]},check:{type:Object,default:()=>({})},supplement:Boolean,detailed:Boolean,companyBearsIncomeTax:Boolean,billingLines:{type:Array,default:()=>[]},serviceConfig:{type:Object,default:()=>({payrollService:true,socialInsuranceService:true,housingFundService:true,commercialInsuranceService:true})}},
  data:()=>({fields:employeeWageFields,editedPositions:new WeakSet(),labels:{new:'新员工',associate:'待关联',linked:'已关联',conflict:'信息冲突'}}),
  computed:{
    visibleFields(){return this.fields.filter(([field])=>field!=='startDate'&&(!this.supplement||field!=='incomeTax')&&(!this.detailed||!['payrollAmount','incomeTax'].includes(field))&&(this.serviceConfig.payrollService||!['payrollAmount','incomeTax','accountName','bankName','bankAccount'].includes(field)))},
    serviceFields(){return projectEmployeeCostFieldsFor(this.serviceConfig)},
    positionOptions(){return [...new Set(this.billingLines.map(line=>String(line.name||'').trim()).filter(Boolean))]}
  },
  watch:{billingLines:{deep:true,immediate:true,handler(){this.syncPositions()}},rows:{immediate:true,handler(){this.syncPositions()}}},
  methods:{
    locked(row,field) {return this.supplement && (['name','phone'].includes(field) || !!row._locked?.[field])},
    filterPosition(value,option){return String(option.componentOptions.children[0].text||'').toLowerCase().includes(String(value||'').toLowerCase())},
    setPosition(row,value){this.editedPositions.add(row);this.$set(row,'positionName',value||'');const name=String(value||'').trim(),matches=name?this.billingLines.filter(line=>String(line.name||'').trim()===name):[];const line=matches.find(line=>line.lineId===row.billingLineId)||(matches.length===1?matches[0]:null);this.$set(row,'billingLineId',line?.lineId||'');this.$emit('change')},
    syncPositions(){
      if(this.supplement)return
      let changed=false
      for(const row of this.rows){
        if(row.billingLineId){
          const line=this.billingLines.find(line=>line.lineId===row.billingLineId)
          if(!line){this.$set(row,'billingLineId','');changed=true}
          else if(line.name&&row.positionName!==line.name){this.$set(row,'positionName',line.name);changed=true}
          continue
        }
        if(!String(row.positionName||'').trim()&&!this.editedPositions.has(row)&&this.positionOptions.length===1){this.$set(row,'positionName',this.positionOptions[0]);changed=true}
        const name=String(row.positionName||'').trim(),matches=name?this.billingLines.filter(line=>String(line.name||'').trim()===name):[]
        if(matches.length===1){this.$set(row,'billingLineId',matches[0].lineId);changed=true}
      }
      if(changed)this.$emit('change')
    }
  }
}
</script>
<style scoped>
.employee-wages,.wage-card,.wage-field{min-width:0}.wage-card{padding:16px;margin:14px 0;border:1px solid #e8edf4;border-radius:6px;background:#fafcff}.wage-heading{display:flex;justify-content:space-between;margin:12px 0}.wage-heading:first-child{margin-top:0}.wage-fields{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:16px}.wage-field label{display:block;min-height:20px;line-height:20px;margin:0 0 6px;color:#606c80}.required{color:#d46b08}.match-result{margin-top:14px;color:#606c80}.muted{font-size:12px;color:#8590a2;margin:12px 0}.notice{margin:12px 0}@media(max-width:900px){.wage-fields{grid-template-columns:repeat(2,minmax(0,1fr))}}@media(max-width:600px){.wage-fields{grid-template-columns:minmax(0,1fr)}}
</style>
