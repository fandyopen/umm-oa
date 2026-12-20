<template>
  <div class="statement-payroll">
    <h4>本期员工工资核对</h4>
    <p class="muted">姓名、手机号沿用来源人员。{{ companyBearsIncomeTax ? '个税由本公司另行承担，不扣员工工资，计入公司成本，不自动增加客户结算金额。' : '个税默认0，从税前工资中扣除，已包含在工资成本中。' }}</p>
    <a-table :data-source="rows" row-key="phone" :pagination="false" :scroll="{x:width}" size="small" bordered>
      <a-table-column title="员工姓名" data-index="name" :width="115" />
      <a-table-column title="手机号" data-index="phone" :width="140" />
      <a-table-column :title="companyBearsIncomeTax ? '约定工资（元）' : '税前工资（元）'" :width="155"><template slot-scope="row"><span v-if="readOnly">{{ money(employee(row).grossAmount) }}</span><a-input-number v-else :value="row.grossPay || 0" :min="0" :precision="2" :disabled="locked" class="full" @change="value=>setAmount(row,'grossPay',value)" /></template></a-table-column>
      <a-table-column title="个人所得税（元）" :width="155"><template slot-scope="row"><span v-if="readOnly">{{ money(row.incomeTax) }}</span><a-input-number v-else :value="row.incomeTax || 0" :min="0" :precision="2" :disabled="locked" class="full" @change="value=>setAmount(row,'incomeTax',value)" /></template></a-table-column>
      <a-table-column v-if="hasDeductions" title="其他个人代扣（元）" :width="160"><template slot-scope="row">{{ money(deductions(row)) }}</template></a-table-column>
      <a-table-column title="实发工资（元）" :width="150"><template slot-scope="row">{{ money(employee(row).payrollAmount) }}</template></a-table-column>
    </a-table>
    <p v-if="!rows.length" class="muted">引用已生效服务表单后自动带入本期人员，无需重新录入员工档案。</p>
  </div>
</template>
<script>
import { employeeCost } from '../employeeCosts.js'
import { financeMoney } from '../history.js'
export default {
  name:'StatementPayrollTable',
  props:{rows:{type:Array,default:()=>[]},serviceConfig:{type:Object,default:()=>({payrollService:true})},readOnly:Boolean,locked:Boolean,companyBearsIncomeTax:Boolean},
  computed:{hasDeductions(){return this.rows.some(row=>this.deductions(row)>0)},width(){return this.hasDeductions?875:715}},
  methods:{money:financeMoney,employee(row){return employeeCost({...row,companyBearsIncomeTax:this.companyBearsIncomeTax})},deductions(row){return Number(row.employeeSocial||0)+Number(row.employeeFund||0)+Number(row.otherDeduction||0)},setAmount(row,field,value){this.$set(row,field,value==null?0:value);this.$emit('change')}}
}
</script>
<style scoped>
.statement-payroll{min-width:0;margin:22px 0}.full{width:100%}.muted{color:#8590a2;font-size:12px;line-height:1.8}
</style>
