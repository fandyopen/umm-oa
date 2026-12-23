<template>
  <div>
    <a-alert type="info" show-icon message="项目录入当月工资 → 提交人事核对 → 人事生成工资草稿 → 核对审批 → 财务发放并发布工资条。客户结算单独立登记。" />
    <div class="tools"><a-button v-if="canManage" :disabled="loading" type="primary" icon="plus" @click="edit()">录入本月工资</a-button><a-button :loading="loading" @click="load">刷新</a-button></div>
    <a-table :data-source="rows" row-key="id" :loading="loading" :pagination="{pageSize:10}">
      <a-table-column title="月份" data-index="serviceMonth" /><a-table-column title="状态"><template slot-scope="_,r"><a-tag :color="r.status==='generated'?'green':r.status==='submitted'?'blue':'orange'">{{ states[r.status] }}</a-tag></template></a-table-column>
      <a-table-column title="人数"><template slot-scope="_,r">{{ (r.details.rows||[]).length }}</template></a-table-column><a-table-column title="应发 / 实发"><template slot-scope="_,r">{{ total(r,'grossAmount') }} / {{ total(r,'payrollAmount') }}</template></a-table-column>
      <a-table-column title="创建时间" data-index="createTime" /><a-table-column title="操作"><template slot-scope="_,r"><a-space><business-record-delete kind="project-payroll" :record="r" @deleted="load" /><a @click="edit(r)">{{ ['draft','rejected'].includes(r.status)&&canManage?'修改':'查看' }}</a><a v-if="canManage&&['draft','rejected'].includes(r.status)" @click="submit(r)">提交人事核对</a><a v-if="canManage&&r.status==='submitted'" @click="withdraw(r)">撤回</a><a v-if="r.payrollId&&showModuleAction('payroll')" @click="openPayroll(r.payrollId)">查看工资批次</a></a-space></template></a-table-column>
    </a-table>
    <a-modal :visible="!!editing" title="项目月度工资资料" width="min(1200px,96vw)" :body-style="{maxHeight:'68vh',overflow:'auto'}" :confirm-loading="busy" @cancel="editing=null" @ok="save">
      <template v-if="editing"><a-month-picker v-model="editing.serviceMonth" :disabled="!!editing.id||readOnly" value-format="YYYY-MM" @change="fillPeople" /><a-checkbox :checked="editing.details.companyBearsIncomeTax" :disabled="readOnly" class="tax" @change="e=>$set(editing.details,'companyBearsIncomeTax',e.target.checked)">本公司承担员工个税（不扣员工工资）</a-checkbox><p>人员从本项目在岗名册带入，个税默认0。保险缴费先录已知金额，人事核对后可调整。</p>
      <a-space v-if="!readOnly"><a-button @click="fillPeople">带入当月项目人员</a-button><a-button @click="template">下载工资模板</a-button><a-upload :before-upload="importRows" :show-upload-list="false" accept=".xlsx,.xls"><a-button>导入工资</a-button></a-upload></a-space>
      <a-table :data-source="editing.details.rows" row-key="userId" :pagination="false" :scroll="{x:1550}" size="small" class="wages"><a-table-column title="员工" :width="150" fixed="left"><template slot-scope="_,r">{{ r.name }}<small>{{ r.phone }}</small></template></a-table-column><a-table-column v-for="f in fields" :key="f[0]" :title="f[1]" :width="140"><template slot-scope="_,r"><a-input-number v-model="r[f[0]]" :disabled="readOnly" :min="f[0]==='wageAdjustment'?undefined:0" :precision="2" style="width:100%" /></template></a-table-column><a-table-column title="预计实发" :width="140"><template slot-scope="_,r">{{ net(r) }}</template></a-table-column></a-table>
      <a-textarea v-model="editing.details.remark" :disabled="readOnly" :rows="2" placeholder="备注（选填）" /></template>
      <template slot="footer"><a-button @click="editing=null">关闭</a-button><a-button v-if="!readOnly" type="primary" :loading="busy" @click="save">保存草稿</a-button></template>
    </a-modal>
  </div>
</template>
<script>
import * as XLSX from 'xlsx'
import {workforceRequest} from '/src/api/eos/delivery/index.js'
import {withModuleContexts} from '/src/utils/moduleContext.js'
import {projectPayrollMonth} from '/src/utils/projectSpace.js'
import {previousServiceMonth} from '../../crm/finance/statement.js'
const fields=[['grossPay','应发工资'],['wageAdjustment','工资调整'],['incomeTax','个人所得税'],['employeeSocial','个人社保'],['employerSocial','公司社保'],['employeeFund','个人公积金'],['employerFund','公司公积金'],['commercialInsurance','商业保险'],['otherDeduction','其他扣款']]
export default {name:'ProjectMonthlyPayroll',props:{project:{type:Object,required:true},canManage:Boolean},mixins:[withModuleContexts({payroll:{component:'enterprise/hr/payroll'}})],data:()=>({rows:[],people:[],loading:false,busy:false,editing:null,fields,states:{draft:'草稿',rejected:'人事已退回',submitted:'待人事核对',generated:'已生成工资'}}),computed:{readOnly(){return !this.canManage||!!this.editing&&!['draft','rejected'].includes(this.editing.status)}},mounted(){this.load()},methods:{
  api(path='',method='get',data){return workforceRequest(this.project.id,'/payroll-sources'+path,method,data)},
  async load(){this.loading=true;try{const [sources,people]=await Promise.all([this.api(),workforceRequest(this.project.id,'/workforce')]);this.rows=sources.data||[];this.people=people.data||[]}finally{this.loading=false}},
  total(r,key){return (r.details.rows||[]).reduce((sum,p)=>sum+Number(p[key]||0),0).toFixed(2)},
  net(r){return (Number(r.grossPay||0)+Number(r.wageAdjustment||0)-Number(r.employeeSocial||0)-Number(r.employeeFund||0)-Number(r.otherDeduction||0)-(this.editing?.details.companyBearsIncomeTax?0:Number(r.incomeTax||0))).toFixed(2)},
  edit(row){if(this.loading)return;this.editing=row?JSON.parse(JSON.stringify(row)):{status:'draft',serviceMonth:projectPayrollMonth(this.project,previousServiceMonth()),details:{rows:[],companyBearsIncomeTax:false,remark:''}};if(!row)this.fillPeople()},
  fillPeople(){if(!this.editing||this.readOnly)return;const month=this.editing.serviceMonth;const seen=new Set();this.editing.details.rows=this.people.filter(p=>{if(seen.has(p.userId))return false;const valid=p.startDate?.slice(0,7)<=month&&(!p.endDate||p.endDate.slice(0,7)>=month);if(valid)seen.add(p.userId);return valid}).filter(p=>p.startDate?.slice(0,7)<=month&&(!p.endDate||p.endDate.slice(0,7)>=month)).map(p=>({...Object.fromEntries(fields.map(([f])=>[f,0])),...(this.editing.details.rows.find(r=>r.userId===p.userId)||{}),userId:p.userId,name:p.nickName,phone:p.phonenumber,employeeNo:p.employeeNo}))},
  async save(){if(this.busy||this.readOnly)return;this.busy=true;try{await this.api('','post',this.editing);this.editing=null;await this.load();this.$message.success('工资资料草稿已保存')}finally{this.busy=false}},
  submit(row){this.$antdconfirm({title:'提交人事核对本月工资？',content:'提交后锁定项目录入资料，可在人事生成工资前撤回。',onOk:async()=>{await this.api('/'+row.id+'/submit','post',{revision:row.revision});await this.load();this.$message.success('已提交人事核对')}})},
  withdraw(row){this.$antdconfirm({title:'撤回工资资料？',onOk:async()=>{await this.api('/'+row.id+'/withdraw','post',{revision:row.revision});await this.load()}})},
  openPayroll(id){this.$router.push({path:'/hr/payroll',query:{payrollId:String(id)}})},
  template(){const book=XLSX.utils.book_new();XLSX.utils.book_append_sheet(book,XLSX.utils.aoa_to_sheet([['手机号','姓名',...fields.map(f=>f[1])],...this.editing.details.rows.map(r=>[r.phone,r.name,...fields.map(([f])=>r[f]||0)])]),'项目工资');XLSX.writeFile(book,this.project.name+'-工资模板.xlsx')},
  async importRows(file){try{const book=XLSX.read(await file.arrayBuffer(),{type:'array'}),rows=XLSX.utils.sheet_to_json(book.Sheets[book.SheetNames[0]],{defval:''});const seen=new Set(),next=JSON.parse(JSON.stringify(this.editing.details.rows));for(const row of rows){const phone=String(row['手机号']).trim(),target=next.find(p=>String(p.phone)===phone);if(!target||seen.has(phone))throw new Error('存在未关联或重复手机号：'+phone);if(String(row['姓名']).trim()!==target.name)throw new Error('姓名与项目人员不一致：'+phone);seen.add(phone);for(const [f,label] of fields){const value=Number(row[label]||0);if(!Number.isFinite(value)||f!=='wageAdjustment'&&value<0)throw new Error(label+'金额无效');target[f]=value}}this.editing.details.rows=next;this.$message.success('工资已导入，保存草稿后生效')}catch(e){this.$message.error(e.message)}return false}
}}
</script>
<style scoped>.tools{display:flex;gap:12px;margin:16px 0}.tax{margin-left:20px}.wages{margin:16px 0}small{display:block;color:#8590a2}</style>
