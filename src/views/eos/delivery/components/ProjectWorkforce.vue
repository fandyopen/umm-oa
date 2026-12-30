<template>
  <div class="project-workforce">
    <a-alert v-if="tab === 'employees'" type="info" show-icon class="notice" :message="staffNotice" />
    <a-tabs v-model="tab" :tab-bar-style="spaceMode ? {display: 'none'} : {}">
      <a-tab-pane key="employees" tab="项目员工">
        <project-personnel-ledger :rows="people" :batches="options.staffBatches || []" :members="members" :can-manage="canAddPeople" :loading="loading" @retry="retryBatch">
          <template slot="tools" slot-scope="{visible}">
            <a-button :loading="loading" @click="load">刷新台账</a-button>
            <a-button v-if="canAddPeople" type="primary" icon="user-add" @click="openPeople">录入 / 导入项目员工</a-button>
            <a-button v-if="options.canExport" :disabled="!visible.length" icon="download" @click="exportPeople(visible)">导出本项目员工</a-button>
          </template>
          <template slot="actions" slot-scope="{person}">
            <a v-if="!person.endDate && options.canManage && mutable" @click="endPerson(person)">结束项目关联</a>
            <span v-else>{{ person.endDate ? '历史关联' : '—' }}</span>
          </template>
        </project-personnel-ledger>
      </a-tab-pane>
      <a-tab-pane v-if="!spaceMode && (project.recruitmentRequired === false || project.recruitmentRequired === 0)" key="forms" tab="服务表单">
        <div class="toolbar"><a-button v-if="showModuleAction('projects', 'service_followup') && mutable" type="primary" icon="plus" @click="openForm()">新建服务表单</a-button><a-button icon="reload" @click="load">刷新</a-button></div>
        <section v-if="guidedForm" class="service-guide" aria-label="服务表单办理指引">
          <div class="guide-header"><strong>本期办理指引</strong><a-select :value="guidedForm.id" class="guide-month" @change="value => guideFormId=value"><a-select-option v-for="item in currentForms" :key="item.id" :value="item.id">{{ item.serviceMonth }} · V{{ item.documentVersion || 1 }} · {{ states[item.status] || item.status }}</a-select-option></a-select></div>
          <ol class="guide-steps"><li v-for="(step,index) in guidedStep.steps" :key="step.key" :class="{ done:step.done, current:guidedStep.key===step.key }"><span class="step-number"><a-icon v-if="step.done" type="check" /><template v-else>{{ index+1 }}</template></span><div><strong>{{ step.title }}</strong><small>{{ step.caption }}</small></div></li></ol>
          <div class="guide-next"><div><strong>{{ guidedStep.title }}</strong><p>{{ guidedStep.description }}</p></div><a-button v-if="guidedStep.action" type="primary" :loading="busy" @click="runServiceStep(guidedStep.action,guidedForm)">{{ guidedStep.button }}<a-icon type="arrow-right" /></a-button></div>
        </section>
        <a-alert v-else-if="!loading" class="notice" type="info" show-icon message="第一步：新建本月服务表单" description="先填写客户计费和员工资料，保存后提交生效；后续会按状态提示生成客户账单、项目工资及确认服务办结。" />
        <a-table :data-source="forms" :loading="loading" row-key="id" :pagination="{ pageSize: 10 }">
          <a-table-column title="服务月份"><template slot-scope="_,r">{{ r.serviceMonth }}<small>V{{ r.documentVersion || 1 }}<span v-if="r.previousId"> · 原单 #{{ r.previousId }}</span></small></template></a-table-column><a-table-column title="状态"><template slot-scope="_, r"><a-tag :color="r.status === 'approving' ? 'blue' : ['active','completed'].includes(r.status) ? 'green' : 'orange'">{{ states[r.status] || r.status }}</a-tag><pending-workflow :record="r" /></template></a-table-column><a-table-column title="办事负责人"><template slot-scope="_, r">{{ r.handlerName || '由审批节点指定' }}</template></a-table-column><a-table-column title="后续单据"><template slot-scope="_,r"><div v-if="contract.billingMode==='monthly'">账单：<a v-if="r.statementId && showModuleAction('finance')" @click="openStatement(r)">#{{ r.statementId }}</a><span v-else>{{ r.statementId ? '#'+r.statementId : '待生成' }}</span><small v-if="r.statementId">{{ nextStep(r).billLabel }}</small></div><div v-if="payrollEnabled(r)">工资：<a v-if="r.payrollId && showModuleAction('payroll')" @click="openPayroll(r.payrollId)">#{{ r.payrollId }}</a><span v-else>{{ r.payrollId ? '#'+r.payrollId : '待生成' }}</span><small v-if="r.payrollId">{{ nextStep(r).payrollLabel }}</small></div><span v-if="contract.billingMode!=='monthly' && !payrollEnabled(r)">按合同履约</span></template></a-table-column><a-table-column title="创建时间" data-index="createTime" :width="170"><template slot-scope="value">{{ value ? String(value).replace('T', ' ').slice(0, 19) : '—' }}</template></a-table-column><a-table-column title="操作" :width="240"><template slot-scope="_,r"><div class="actions guided-actions"><business-record-delete kind="service-form" :record="r" @deleted="editing = null; load()" /><a @click="openForm(r)">{{ canEdit(r) ? '修改' : '查看' }}</a><a-button v-if="nextStep(r).action" type="primary" size="small" :loading="busy" @click="runServiceStep(nextStep(r).action,r)">{{ nextStep(r).button }}</a-button><a-dropdown v-if="serviceMoreActions(r).length" :trigger="['click']"><a>更多<a-icon type="down" /></a><a-menu slot="overlay"><a-menu-item v-for="action in serviceMoreActions(r)" :key="action.key" @click="runServiceStep(action.key,r)">{{ action.label }}</a-menu-item></a-menu></a-dropdown></div><small v-if="r.status!=='void'" class="row-next">{{ nextStep(r).title }}</small></template></a-table-column>
        </a-table>
      </a-tab-pane>
    </a-tabs>
    <a-modal :body-style="{ maxHeight: '65vh', overflowY: 'auto' }" :style="{ top: '24px' }" :visible="peopleVisible" title="录入 / 导入项目员工" :ok-text="options.staffApproval ? '提交增员审批' : '确认增员'" width="min(1100px, 96vw)" :confirm-loading="busy" :mask-closable="!busy" @cancel="peopleVisible=false" @ok="savePeople">
      <a-alert type="info" show-icon message="按手机号匹配账号。新员工自动生成编号并归入项目子部门，已有外包员工只关联项目，保留原部门和档案。内部员工不会自动转入。" class="notice" />
      <a-alert v-if="options.staffApproval" type="warning" show-icon class="notice" message="本批员工一起提交审批，通过后才建档并关联项目。新账号使用系统初始密码。" />
      <div class="toolbar">
        <span v-if="parentDepartment.id" class="staff-department"><a-icon type="apartment" /> 新员工归属　{{ parentDepartment.name }} / <strong>{{ options.projectDepartmentName || project.name }}</strong>（增员生效后自动创建或复用）</span>
        <span v-else class="warning">请联系管理员启用“外包项目”部门或配置默认外包部门。</span>
        <a-input-password v-if="!options.staffApproval" v-model="peopleForm.initialPassword" autocomplete="new-password" placeholder="新增账号初始密码（至少8位）" style="width:280px" />
      </div>
      <div class="toolbar"><a-button @click="peopleTemplate">下载员工模板</a-button><a-upload :before-upload="beforeImportPeople" :show-upload-list="false" accept=".xlsx,.xls"><a-button icon="upload">导入员工</a-button></a-upload><a-button icon="plus" @click="peopleForm.rows.push(newPerson())">添加员工</a-button></div>
      <p>姓名、手机号和服务岗位必填。身份证号请用文本格式，劳动合同日期选填。入职日期按{{ options.staffApproval ? '审批通过' : '确认增员' }}当天记录。</p>
      <a-table :data-source="peopleForm.rows" :pagination="false" :columns="peopleColumns" row-key="key" :scroll="{ x: peopleWidth, y: 340 }" size="small">
        <template v-for="f in personFields" :slot="f[0]" slot-scope="_, r">
          <a-date-picker v-if="staffDateFields.includes(f[0])" :key="f[0]" v-model="r[f[0]]" value-format="YYYY-MM-DD" placeholder="选填" style="width:100%" />
          <a-input v-else :key="f[0]" v-model="r[f[0]]" :max-length="staffLimits[f[0]]" :placeholder="f[0] === 'personnelTypeName' ? '如门店全职' : ''" />
        </template>
        <template slot="actions" slot-scope="_,r"><a @click="peopleForm.rows=peopleForm.rows.filter(p=>p.key!==r.key)">移除</a></template>
      </a-table>
      <p class="muted">劳动合同、工作地、紧急联系人、发薪账户等完整资料可继续在“人事管理 → 员工档案”维护。项目结束不等于劳动关系终止。</p>
    </a-modal>
    <a-modal :body-style="{ maxHeight: '65vh', overflowY: 'auto' }" :style="{ top: '24px' }" :visible="!!editing" :title="readOnly ? '查看服务表单' : '维护服务表单'" width="min(1180px,96vw)" :confirm-loading="busy" :mask-closable="!busy" @cancel="editing=null" @ok="saveForm">
      <template v-if="editing">
        <a-alert v-if="readOnly" class="notice" type="info" show-icon message="审批中、生效或已经生成工资／账单的表单保留原始资料，不能覆盖修改。" />
        <project-service-form-details v-if="readOnly" :value="{ projectName: project.name, customerName: project.customerName, contractName: project.contractName, serviceMonth: editing.serviceMonth, settlementTemplate: editing.settlementTemplate, handlerName: editing.handlerName || '', details: editing.details }" />
        <a-form-model v-else layout="vertical"><a-row :gutter="20"><a-col :span="12"><a-form-model-item label="服务月份" required><a-month-picker v-model="editing.serviceMonth" value-format="YYYY-MM" :disabled="readOnly || !!editing.id" style="width:100%" /></a-form-model-item></a-col><a-col :span="12"><a-form-model-item label="办事负责人"><a-input :value="editing.handlerName || '按已发布审批流程，由审批人在节点中指定'" disabled /></a-form-model-item></a-col></a-row>
          <h4>客户计费明细</h4>
          <a-alert v-if="!detailed" type="info" show-icon class="notice" message="历史表单保留核定实发口径。需要按应发、个人扣款和公司承担拆分时，请先依据原始资料补录，不会自动倒推。" /><a-button v-if="!detailed && !readOnly && peopleEnabled" @click="enableDetailed">改用个人应发与缴费明细</a-button>
          <p>{{ billHint }}</p><div v-if="!readOnly" class="toolbar"><a-button @click="downloadFeeTemplate">下载费用明细模板</a-button><a-upload :show-upload-list="false" :before-upload="importFees" accept=".xlsx,.xls"><a-button icon="upload">导入费用明细</a-button></a-upload><a-button @click="editing.details.lines.push(newLine())">添加费用明细</a-button></div>
          <a-table :columns="feeColumns" :data-source="editing.details.lines" :pagination="{ pageSize: 8 }" :scroll="{ x: feeWidth }" row-key="key" size="small"><template v-for="f in feeInputFields" :slot="f[0]" slot-scope="_,r"><a-input-number v-if="f[0]==='serviceFeeTotal'" :key="f[0]" :value="lineServiceFee(r)" :min="0" :precision="2" style="width:100%" placeholder="清空后自动计算" @change="value=>setLineServiceFee(r,value)" /><a-select v-else-if="f[0]==='unit'" :key="f[0]" v-model="r.unit" :disabled="readOnly" style="width:100%"><a-select-option value="hour">小时</a-select-option><a-select-option value="day">人天</a-select-option><a-select-option value="person_month">人月</a-select-option><a-select-option value="piece">次／件</a-select-option></a-select><a-input v-else-if="textFields.includes(f[0])" :key="f[0]" v-model="r[f[0]]" :disabled="readOnly" /><a-input-number v-else :key="f[0]" v-model="r[f[0]]" :disabled="readOnly" :min="0" :precision="2" style="width:100%" /></template><template slot="actions" slot-scope="_,r"><a v-if="!readOnly" @click="editing.details.lines=editing.details.lines.filter(p=>p.key!==r.key)">移除</a></template></a-table>
          <template v-if="peopleEnabled">
            <a-form-model-item v-if="config.payrollService===true" label="是否由本公司承担员工个税"><a-radio-group :value="editing.details.companyBearsIncomeTax===true" @change="event=>$set(editing.details,'companyBearsIncomeTax',event.target.value)"><a-radio :value="false">否（员工承担）</a-radio><a-radio :value="true">是（本公司承担）</a-radio></a-radio-group><p class="muted">{{ editing.details.companyBearsIncomeTax===true ? '本期全部人员的个税由公司承担，不扣员工工资，计入公司成本；客户结算金额和约定服务费不自动增加。税额仍由财务核定录入。' : '本期个税从员工应发工资中扣除，已包含在工资中，不重复计费。' }}</p></a-form-model-item>
            <h4>{{ config.payrollService ? '员工工资及已选服务录入' : '服务人员及购买资料录入' }}</h4><p class="muted">仅显示合同生效版本勾选的服务内容；填写的资料供后续人事、财务和提成模块引用。</p>
            <p>新员工归属　{{ parentDepartment.name ? parentDepartment.name + ' / ' + (options.projectDepartmentName || project.name) : '未配置，请联系管理员配置默认外包部门' }}</p>
            <div class="toolbar"><a-button v-if="!detailed" @click="copyWages">从人员费用明细带入</a-button><a-button @click="wageTemplate">下载工资明细模板</a-button><a-upload :before-upload="importWages" :show-upload-list="false" accept=".xlsx,.xls"><a-button>导入工资明细</a-button></a-upload><a-button @click="editing.details.payrollRows.push(newWage())">添加员工工资</a-button></div>
            <project-employee-wages :rows="editing.details.payrollRows" :check="employeeCheck" :detailed="detailed" :billing-lines="editing.details.lines" :company-bears-income-tax="editing.details.companyBearsIncomeTax===true" :service-config="config" @remove="removeWage" @change="employeeCheck={}" />
          </template>
          <a-row :gutter="20"><a-col v-for="f in visibleNotes" :key="f[0]" :span="12"><a-form-model-item :label="f[1]"><a-textarea v-model="editing.details[f[0]]" :rows="3" :max-length="4000" :disabled="readOnly" /></a-form-model-item></a-col></a-row>
          <a-alert v-if="calculation.error" class="notice" type="warning" :message="calculation.error" />
          <a-descriptions title="金额汇总" bordered size="small" :column="{xs:1,sm:2}" class="notice amount-summary"><a-descriptions-item v-for="field in amountView.summary" :key="field.key" :label="field.label"><strong v-if="field.key==='amount'">{{ field.value }}</strong><span v-else>{{ field.value }}</span></a-descriptions-item></a-descriptions>
          <p class="muted">{{ amountView.summaryNote }}</p>
        </a-form-model>
      </template><template slot="footer"><a-button @click="editing=null">关闭</a-button><a-button v-if="!readOnly" type="primary" :loading="busy" @click="saveForm">保存草稿</a-button></template>
    </a-modal>
    <a-modal :visible="!!supplement" title="补齐员工资料并关联" width="min(1100px,96vw)" :style="{ top: '24px' }" :body-style="{ maxHeight:'65vh',overflowY:'auto' }" :confirm-loading="busy" :mask-closable="!busy" @cancel="supplement=null" @ok="saveSupplement">
      <template v-if="supplement"><a-alert type="info" show-icon message="仅补齐员工建档和项目关联资料，原表单金额、员工身份和审批记录保持不变，无需重新审批。" /><div class="toolbar"><a-button :loading="checking" @click="checkEmployees(true)">匹配员工并补齐已有资料</a-button></div><project-employee-wages :rows="supplement.rows" :check="employeeCheck" supplement @change="employeeCheck={}" /></template>
    </a-modal>
    <a-modal :body-style="{ maxHeight: '65vh', overflowY: 'auto' }" :style="{ top: '24px' }" :visible="!!ending" title="结束项目关联" :confirm-loading="busy" @cancel="ending=null" @ok="saveEnd"><template v-if="ending"><p>只结束 {{ ending.nickName }} 在本项目的关联，保留账号和劳动关系。</p><a-date-picker v-model="endDate" value-format="YYYY-MM-DD" placeholder="项目结束日期" /></template></a-modal>
    <document-void-dialog :target="voiding" @close="voiding=null" @done="documentVoided" />
  </div>
</template>
<script>
import * as XLSX from 'xlsx/xlsx.mjs'
import { saveAs } from 'file-saver'
import DocumentVoidDialog from '/src/components/DocumentVoidDialog/index.vue'
import { withdrawDocument } from '/src/api/documentLifecycle.js'
import { workforceRequest } from '/src/api/eos/delivery/index.js'
import { withModuleContexts } from '/src/utils/moduleContext.js'
import { settlementSchema, calculateCustomerBill, customerLineAmount, newSettlementLine, normalizeSettlementLine, readSettlementRows } from '../../crm/finance/settlementTemplates.js'
import { downloadSettlementTemplate } from '../../crm/finance/settlementWorkbook.js'
import { previousServiceMonth } from '../../crm/finance/statement.js'
import ProjectPersonnelLedger from './ProjectPersonnelLedger.vue'
import ProjectServiceFormDetails from './ProjectServiceFormDetails.vue'
import ProjectEmployeeWages, { employeeWageFields } from './ProjectEmployeeWages.vue'
import { employeeCostFields, projectEmployeeCostFieldsFor, projectEmployeeInput, aggregateEmployeeCosts, detailedEmployeeCosts, hasEmployeeServices } from '../../crm/finance/employeeCosts.js'
import { serviceFormGuidance } from '../serviceFormGuidance.js'
import { serviceFormView } from '../serviceFormPresentation.js'
import { serviceFeeRuleDefinition } from '../../crm/contract/serviceFeeRules.js'
const key = () => Date.now() + '-' + Math.random().toString(36).slice(2)
const personFields = [
  ['name','姓名'],['phone','手机号'],['positionName','服务岗位'],
  ['cityName','城市名称'],['idCard','身份证号'],['personnelTypeName','人员类型名称'],
  ['contractStart','劳动合同开始日期'],['contractEnd','劳动合同截止日期'],
  ['accountName','户名'],['bankName','银行名称'],['bankAccount','银行账号']
]
const staffAliases = {name:['员工姓名'],phone:['手机号码'],positionName:['岗位名称','计费岗位／服务地点'],cityName:['城市'],idCard:['身份证号码'],personnelTypeName:['人员类型']}
const wageFields = employeeWageFields
const staffDateFields = ['contractStart','contractEnd']
function staffCell(row, raw, key, label, date1904) {
  const header = [label, ...(staffAliases[key] || [])].find(name => String(row[name] ?? '').trim())
  if (!header) return ''
  const value = raw[header]
  const line = row.__rowNum__ + 1
  if (staffDateFields.includes(key)) return staffDate(value, date1904, line, label)
  if (key === 'idCard') {
    const text = String(value).trim()
    if ((typeof value === 'number' && text.length > 15) || /^[\d.]+e[+-]?\d+$/i.test(text)) {
      throw new Error('第' + line + '行身份证号可能已丢失精度，请将单元格设为文本后重新粘贴原始号码')
    }
    return text
  }
  return String(row[header]).trim()
}
function staffDate(value, date1904, rowNumber, label) {
  if (!String(value ?? '').trim()) return ''
  const serial = typeof value === 'number' && XLSX.SSF.parse_date_code(value, { date1904 })
  const parts = serial ? [serial.y, serial.m, serial.d] : String(value).trim().match(/^(\d{4})[-/.年](\d{1,2})[-/.月](\d{1,2})日?$/)?.slice(1)
  if (parts) {
    const iso = parts.map(part => String(part).padStart(2, '0')).join('-')
    const date = new Date(iso + 'T00:00:00Z')
    if (Number.isFinite(date.getTime()) && date.toISOString().slice(0, 10) === iso) return iso
  }
  throw new Error('第' + rowNumber + '行的' + label + '无效，请填写有效日期或留空')
}
export default {
  name: 'ProjectWorkforce', props: { canSubmitStaff: Boolean, members: { type: Array, default: () => [] }, project: { type: Object, required: true }, initialTab: { type: String, default: 'employees' },projectReadOnly:{type:Boolean,default:false},servicePositions:{type:Array,default:()=>[]},spaceMode:{type:Boolean,default:false} },
  components: { ProjectPersonnelLedger, ProjectServiceFormDetails, ProjectEmployeeWages, DocumentVoidDialog },
  mixins: [withModuleContexts({ projects: { component: 'eos/delivery/projects/index' }, payroll: { component: 'enterprise/hr/payroll' }, finance: { component: 'eos/crm/finance/index' } })],
  data: () => ({ tab:'employees', guideFormId:null, locatedFormId:null, loading:false,busy:false,people:[],forms:[],options:{},contract:{},peopleVisible:false,peopleForm:{rows:[]},editing:null,voiding:null,supplement:null,employeeCheck:{},checking:false,ending:null,endDate:'',personFields,wageFields,textFields:['name','remark','idNo','phone','bankAccount','bankName'],states:{draft:'草稿',approving:'审批中',rejected:'已退回',active:'已生效 / 待办理',completed:'已办理',void:'已作废'},notes:[['socialInsurance','社保购买说明'],['housingFund','公积金购买说明'],['commercialInsurance','商保购买说明'],['remark','备注']] }),
  computed: {
    parentDepartment() {
      return this.options.defaultDepartment?.id ? this.options.defaultDepartment : this.options.departments?.length === 1 ? this.options.departments[0] : {}
    },
    staffDateFields() { return staffDateFields },
    canAddPeople() {
      if (!this.options.canManage || !this.mutable || [1, true].includes(this.project.recruitmentRequired)) return false
      return !this.options.staffApproval || (this.spaceMode ? this.canSubmitStaff : this.showModuleAction('projects', 'recruit_staff'))
    },
    staffNotice() {
      if ([1, true].includes(this.project.recruitmentRequired)) return '招聘项目请进入项目空间，在招聘进度确认实际入职，再到人员台账办理外包入职或派驻。'
      if (this.options.staffApproval && this.options.canManage && this.mutable && !this.canAddPeople) return '增员需要审批，请联系管理员开通“确认项目增员”权限。'
      if (this.options.staffApproval) return '录入或导入的员工按批次提交审批，通过后关联项目。已退回或已撤回的申请可由原提交人修改后重新提交。'
      return this.spaceMode ? '录入或导入员工后，系统按手机号匹配外包账号并关联项目。结束项目关联会保留员工档案、劳动关系及工资记录。' : '服务表单生效后可自动建档并关联员工。已有员工无需重复录入，结束项目关联会保留劳动关系及工资记录。'
    },
    currentForms(){return this.forms.filter(row=>row.status!=='void').slice().sort((a,b)=>String(b.serviceMonth).localeCompare(String(a.serviceMonth))||Number(b.documentVersion||1)-Number(a.documentVersion||1)||Number(b.id)-Number(a.id))},
    guidedForm(){return this.currentForms.find(row=>String(row.id)===String(this.guideFormId))||this.currentForms[0]||null},
    guidedStep(){return this.guidedForm?this.nextStep(this.guidedForm):null},
    mutable() { return !this.projectReadOnly && !!this.project.managerUserId && !['completed','cancelled','paused'].includes(this.project.status) },
    currentUser() { return Number(this.$store.getters.userInfo?.userId) }, isAdmin() { return this.$store.getters.roles?.includes('admin') },
    staffLimits() { return {name:100,phone:11,positionName:200,cityName:64,idCard:32,personnelTypeName:100,accountName:100,bankName:200,bankAccount:100} },
    peopleColumns() {
      const widths={name:124,phone:148,positionName:140,cityName:126,idCard:222,personnelTypeName:160,bankAccount:230}
      return [...this.personFields.map(([k,title])=>({key:k,title,width:widths[k] || 180,scopedSlots:{customRender:k}})),{key:'actions',title:'操作',width:80,scopedSlots:{customRender:'actions'}}]
    },
    peopleWidth() {return this.peopleColumns.reduce((sum,c)=>sum+c.width,0)},
    template() { return this.editing?.settlementTemplate || this.contract.settlementTemplate || 'payroll_service_fee_percentage' },
    config() { const c=this.editing?.details?.serviceConfig || this.contract.serviceConfig||{};return {...c,pricingMode:c.pricingMode||this.editing?.details?.pricingMode||'separate',serviceFeeRule:this.editing?.details?.serviceFeeRule||this.contract.serviceFeeRule} },
    detailed(){return detailedEmployeeCosts(this.editing?.details)},
    peopleEnabled(){return hasEmployeeServices(this.config)},
    billDetails(){const source={...this.editing?.details};if(Number(source.billQuoteVersion)===2)source.payrollRows=(source.payrollRows||[]).map(projectEmployeeInput);const details={...aggregateEmployeeCosts(source,this.config)};delete details.additionalAmount;delete details.additionalCost;delete details.taxAmount;details.lines=(details.lines||[]).map(input=>{const row={...input};for(const field of ['actualCost','directCostAmount','defaultSocialBase','defaultFundBase','laborCost','employeeTaxAmount','employeePersonalContribution'])delete row[field];return row});details.payrollRows=(details.payrollRows||[]).map(input=>{const row={...input};delete row.laborCost;return row});return details},
    schema() { return settlementSchema(this.template,this.config,this.editing?.details) },
    billHint(){return this.config.payrollService===true?this.editing?.details?.companyBearsIncomeTax===true?'岗位行总额已包含本行其他费用；代发工资按下方约定工资汇总，公司承担的个税只计公司成本，不扣员工工资，也不自动加收客户。':'岗位服务费按合同规则计算，本行总额已包含本行其他费用，可手工调整；代发工资按人员税前工资汇总，员工承担个税已含在工资内，不要重复计费。':'岗位服务费按合同规则计算，本行总额已包含本行其他费用，可手工调整；未勾选代发工资，不另计人员工资。'},
    feeInputFields(){return [...this.schema.fields.filter(([field])=>['name','unit','quantity','unitPrice','baseAmount','fixedFeeAmount','amount'].includes(field)).map(([field,label])=>[field,field==='unitPrice'?'结算单价（元）':label]),['otherFees','其他费用（元）'],['serviceFeeTotal','服务费总额（元）'],['remark','备注']]},
    visibleNotes(){return this.notes.filter(([field])=>field!=='remark'&&this.config[{socialInsurance:'socialInsuranceService',housingFund:'housingFundService',commercialInsurance:'commercialInsuranceService'}[field]]===true)},
    wageInputFields(){const profile=wageFields.filter(([field])=>field!=='startDate'&&(!this.detailed||!['payrollAmount','incomeTax'].includes(field))&&(this.config.payrollService||!['payrollAmount','incomeTax','accountName','bankName','bankAccount'].includes(field)));return this.detailed?[...profile,...projectEmployeeCostFieldsFor(this.config)]:profile},
    feeColumns() { return [...this.feeInputFields.map(([k,title])=>({key:k,title,width:({name:170,quantity:120,unitPrice:140,otherFees:140,serviceFeeTotal:160,remark:220,unit:90})[k]||140,scopedSlots:{customRender:k}})),{key:'actions',title:'操作',width:70,scopedSlots:{customRender:'actions'}}] },
    feeWidth() { return this.feeColumns.reduce((sum,c)=>sum+c.width,0) },
    calculation() { return calculateCustomerBill(this.template,this.billDetails,this.config) },
    amountView(){return serviceFormView({serviceMonth:this.editing?.serviceMonth,settlementTemplate:this.template,details:{...this.billDetails,serviceConfig:this.config,serviceFeeRule:this.config.serviceFeeRule}})},
    readOnly() { return this.editing ? !this.canEdit(this.editing) : true }
  },
  watch: { 'project.id'() { this.load() } },
  mounted() {this.tab=this.initialTab;this.load()},
  methods: {
    canCreateBill(row){return ['active','completed'].includes(row.status)&&!row.statementId&&this.contract.billingMode==='monthly'&&this.showModuleAction('finance','add')},
    canGenerateWages(row){return ['active','completed'].includes(row.status)&&!row.payrollId&&!!this.options.canGeneratePayroll&&this.payrollEnabled(row)},
    canConfirmService(row){return this.showModuleAction('projects','service_followup')&&row.status==='active'&&(Number(row.handlerUserId)===this.currentUser||Number(this.project.managerUserId)===this.currentUser||this.isAdmin)},
    nextStep(row){return serviceFormGuidance(row,{billingMode:this.contract.billingMode,canSubmit:this.canEdit(row),canBill:this.canCreateBill(row),canGenerate:this.canGenerateWages(row),canViewPayroll:this.showModuleAction('payroll'),canViewBill:this.showModuleAction('finance'),canComplete:this.canConfirmService(row),needsSupplement:this.payrollEnabled(row)&&row.employeeAssociationReady===false,canSupplement:this.canSupplement(row)})},
    serviceMoreActions(row){const primary=this.nextStep(row).action,actions=[];const add=(key,label,allowed)=>{if(allowed&&key!==primary)actions.push({key,label})};add('withdraw','撤回审批',row.canWithdraw);add('supplement','补齐员工资料并关联',this.canSupplement(row));add('bill','生成客户账单',this.canCreateBill(row));add('generate','生成项目工资',this.canGenerateWages(row));add('complete','确认办理完成',this.canConfirmService(row));add('statement','查看客户账单',row.statementId&&this.showModuleAction('finance'));add('payroll','查看项目工资',row.payrollId&&this.showModuleAction('payroll'));add('void','作废 / 重新新建',['draft','rejected','active','completed'].includes(row.status)&&this.showModuleAction('projects','service_void'));return actions},
    runServiceStep(action,row){this.guideFormId=row.id;if(action==='submit')return this.submit(row);if(action==='bill'&&this.canCreateBill(row))return this.bill(row);if(action==='generate'&&this.canGenerateWages(row))return this.generate(row);if(action==='complete'&&this.canConfirmService(row))return this.complete(row);if(action==='payroll'&&row.payrollId&&this.showModuleAction('payroll'))return this.openPayroll(row.payrollId);if(action==='statement'&&row.statementId)return this.openStatement(row);if(action==='supplement'&&this.canSupplement(row))return this.openSupplement(row);if(action==='withdraw'&&row.canWithdraw)return this.withdrawForm(row);if(action==='void'&&this.showModuleAction('projects','service_void'))return this.voidForm(row)},
    async openStatement(row){if(!row.statementId||!(await this.checkModuleAction({module:'finance',label:'查看客户账单'})))return;return this.$router.push({path:'/finance/statements',query:{statementId:String(row.statementId)}})},
    money(v) {return Number(v||0).toLocaleString('zh-CN',{minimumFractionDigits:2,maximumFractionDigits:2})},
    api(path,method='get',data) {return workforceRequest(this.project.id,path,method,data)},
    async load() {this.loading=true;try {const values=await Promise.all([this.api('/workforce'),this.api('/workforce/options'),this.spaceMode?Promise.resolve({data:{rows:[],contract:{}}}):this.api('/service-forms')]);this.people=values[0].data||[];this.options=values[1].data||{};this.forms=values[2].data?.rows||[];this.contract=values[2].data?.contract||{};const formId=Number(this.$route?.query.formId);if(formId && this.locatedFormId!==formId){this.locatedFormId=formId;const target=this.forms.find(row=>Number(row.id)===formId);if(target)this.openForm(target)}} catch(e){this.$message.error(e.message||'加载失败')}finally{this.loading=false}},
    newPerson() {return {key:key(),...Object.fromEntries(personFields.map(([field])=>[field,''])),positionName:this.servicePositions.length===1?this.servicePositions[0].name:''}},
    newLine() {return {...newSettlementLine(),lineId:key(),otherFees:0,remark:''}},newWage() {return {key:key(),...Object.fromEntries(wageFields.map(([f])=>[f,f==='payrollAmount'?0:''])),...Object.fromEntries(employeeCostFields.map(([f])=>[f,0])),billingLineId:'',allocationConfirmed:false}},
    retryBatch(batch) {
      this.peopleForm = { deptId: this.parentDepartment.id, source: batch.source, initialPassword: '', rows: batch.rows.map(row => {
        const person = this.newPerson()
        for (const [field] of personFields) if (row[field] != null) person[field] = row[field]
        return person
      }) }
      this.peopleVisible = true
    },
    openPeople() {this.peopleForm={source:'manual',deptId:this.parentDepartment.id,initialPassword:'',rows:[this.newPerson()]};this.peopleVisible=true},
    excel(fields,rows,name) {
      const book=XLSX.utils.book_new()
      const sheet=XLSX.utils.aoa_to_sheet([fields.map(f=>f[1]),...rows.map(r=>fields.map(f=>r[f[0]]??''))])
      sheet['!cols']=fields.map(([field])=>({wch:['idCard','bankAccount'].includes(field)?26:23}))
      if (fields === personFields && !rows.length) {
        fields.forEach(([field],c)=>{
          if (!['phone','idCard','bankAccount'].includes(field)) return
          for (let r=1;r<=500;r++) sheet[XLSX.utils.encode_cell({r,c})]={t:'s',v:'',z:'@'}
        })
        sheet['!ref']=XLSX.utils.encode_range({s:{r:0,c:0},e:{r:500,c:fields.length-1}})
      }
      XLSX.utils.book_append_sheet(book,sheet,'数据')
      saveAs(new Blob([XLSX.write(book,{bookType:'xlsx',type:'array'})]),name+'.xlsx')
    },
    peopleTemplate() {this.excel(personFields,[],'项目员工导入模板')},async exportPeople(rows) {if(!this.options.canExport)return;const {data}=await this.api('/workforce/export');const ids=new Set(rows.map(p=>p.id));this.excel([['employeeNo','员工编号'],...personFields],(data||[]).filter(p=>ids.has(p.id)).map(p=>({...p,name:p.nickName,phone:p.phonenumber})),this.project.name+'项目员工')},
    async parse(file,fields) {
      const book=XLSX.read(await file.arrayBuffer(),{type:'array'})
      const sheet=book.Sheets[book.SheetNames[0]]
      const rows=XLSX.utils.sheet_to_json(sheet,{defval:'',raw:false})
      if (fields === personFields) {
        const raw=XLSX.utils.sheet_to_json(sheet,{defval:'',raw:true})
        const people=rows.map((r,i)=>Object.fromEntries(personFields.map(([k,label])=>
          [k,staffCell(r,raw[i],k,label,book.Workbook?.WBProps?.date1904)]
        ))).filter(row=>Object.values(row).some(Boolean))
        if(!people.length||people.length>500)throw new Error('请导入1至500行项目员工数据')
        return people.map(person=>({key:key(),...person}))
      }
      if(!rows.length||rows.length>500)throw new Error('请导入1至500行数据')
      const aliases={name:'姓名',payrollAmount:'实发工资',accountName:'户名',positionName:'计费岗位／服务地点'}
      return rows.map(r=>({key:key(),...Object.fromEntries(fields.map(([k,label])=>[k,r[label]??r[aliases[k]]??'']))}))
    },
    // Ant Design Vue 1.x starts a separate upload when a Promise resolves to false.
    beforeImportPeople(file) { this.importPeople(file); return false },
    async importPeople(file) {
      const form = this.peopleForm
      try {
        form.rows=await this.parse(file,personFields)
        form.source='import'
      } catch(e) {
        if(!e.notified)this.$message.error(e.message||String(e))
      }
    },
    async savePeople() {
      if (this.busy) return
      if (!this.peopleForm.deptId) return this.$message.warning('请联系管理员启用“外包项目”部门或配置默认外包部门')
      if (!this.peopleForm.rows.length) return this.$message.warning('请至少添加一名项目员工')
      this.busy = true
      try {
        const { data } = await this.api('/workforce', 'post', this.peopleForm)
        const result = data.result || data
        if (data.status === 'pendingApproval') this.$message.success('本批增员已提交审批，通过后自动关联项目')
        else this.$message.success(`新增账号 ${result.createdCount} 人，新增关联 ${result.associatedCount} 人，已有 ${result.unchangedCount} 人`)
        this.peopleVisible = false
        this.peopleForm.initialPassword = ''
        await this.load()
        this.$emit('changed')
      } catch (e) {
        if (!e.notified) this.$message.error(e.message || String(e))
      } finally {
        this.busy = false
      }
    },
    endPerson(r) {this.ending=r;this.endDate=new Date().toLocaleDateString('sv-SE')},
    async saveEnd() {if(!this.endDate||this.busy)return;this.busy=true;try {await this.api('/workforce/'+this.ending.id+'/end','post',{revision:this.ending.revision,endDate:this.endDate});this.ending=null;await this.load();this.$emit('changed')}catch(e){if(!e.notified)this.$message.error(e.message||String(e))}finally{this.busy=false}},
    canEdit(r) {return this.mutable && !r.payrollId && !r.statementId && (!r.id || ['draft','rejected'].includes(r.status)) && this.showModuleAction('projects','service_followup')},
    openForm(r) {
      this.employeeCheck={};this.editing=r?JSON.parse(JSON.stringify(r)):{serviceMonth:previousServiceMonth(),details:{companyBearsIncomeTax:false,employeeCostVersion:2,billQuoteVersion:2,payrollBillingMode:'separate',lines:[this.newLine()],payrollRows:[]}}
      if(r&&this.canEdit(this.editing)&&Number(this.editing.details.billQuoteVersion)===2)this.$set(this.editing.details,'payrollBillingMode','separate')
      this.editing.details.lines=this.editing.details.lines.map(v=>({...normalizeSettlementLine(v,this.template,this.config),lineId:v.lineId||key(),key:key()}))
      if(this.canEdit(this.editing)&&Number(this.editing.details.billQuoteVersion)!==2){
        const previous=aggregateEmployeeCosts(this.editing.details,this.config),rule=serviceFeeRuleDefinition(this.config.serviceFeeRule)
        const separate=this.config.pricingMode!=='bundled'&&(!!rule||this.template==='payroll_service_fee_percentage')
        this.editing.details.lines=this.editing.details.lines.map((row,index)=>{
          const source=previous.lines[index]||row,extra=(separate?['socialInsuranceAmount','housingFundAmount','commercialInsuranceAmount','payableAmount','passThroughAmount',...(!(previous.payrollRows||[]).length?['payrollAmount']:[])].reduce((sum,field)=>sum+Number(source[field]||0),0):0)+(index===0?Number(previous.additionalAmount||0):0)
          const hadOverride=row.serviceFeeTotal!=null&&row.serviceFeeTotal!==''&&(rule?.management||!rule&&this.template==='unit_price_quantity')
          const percentage=rule?.management&&rule?.percentage?Math.round(Number(row.baseAmount||0)*Number(this.config.serviceFeePercent||0))/100:0
          return {...row,otherFees:extra,serviceFeeTotal:hadOverride?Math.round((Number(row.serviceFeeTotal)+extra+percentage)*100)/100:null,remark:row.remark||''}
        })
        this.$set(this.editing.details,'billQuoteVersion',2)
      }
      this.$set(this.editing.details,'payrollRows',(this.editing.details.payrollRows||[]).map(v=>({...this.newWage(),...v,key:key()})))
    },
    async saveForm() {if(this.busy||this.readOnly)return;if(this.calculation.error)return this.$message.warning(this.calculation.error);this.busy=true;try {const {data}=await this.api('/service-forms'+(this.editing.id?'/'+this.editing.id:''),this.editing.id?'put':'post',{...this.editing,details:this.billDetails});this.editing=null;if(data?.employeeCheck && !data.employeeCheck.ready)this.$message.warning('草稿已保存，员工资料尚未齐全；请修改表单，匹配并补齐员工资料后提交生效');else this.$message.success('草稿已保存，下一步请提交生效');await this.load();this.$emit('changed')}catch(e){if(!e.notified)this.$message.error(e.message||String(e))}finally{this.busy=false}},
    async submit(r) {if(this.busy)return;this.busy=true;try {const {data}=await this.api('/service-forms/'+r.id+'/employees');if(data?.check&&!data.check.ready){this.openForm(r);this.employeeCheck=data.check;this.$message.warning('员工资料与已有档案存在冲突或缺项，已打开表单标出具体原因');return}const response=await this.submitConfiguredAction('service_followup',{projectId:this.project.id,formId:r.id,formRevision:r.revision,title:this.project.name+' '+r.serviceMonth+'服务表单'},'提交服务表单','projects');if(!response)return;await this.load();this.$emit('changed')}catch(e){if(!e.notified)this.$message.error(e.message||String(e))}finally{this.busy=false}},
    payrollEnabled(r) {return r.details?.serviceConfig?.payrollService===true},
    async generate(r) {this.$antdconfirm({title:'按已核定实发工资生成项目工资？',content:'使用服务表单生效时关联的员工；旧表单缺少关联时，请先点击“补齐员工资料并关联”。生成后到工资管理核对、审批、登记发放并发布工资条。',onOk:async()=>{const {data}=await this.api('/service-forms/'+r.id+'/payroll','post',{revision:r.revision});await this.load();this.openPayroll(data.payrollId)}})},
    openPayroll(id) {this.$router.push({path:'/hr/payroll',query:{payrollId:String(id)}})},
    bill(r) {this.$router.push({path:'/finance/statements',query:{create:'1',contractId:String(this.project.contractId),projectId:String(this.project.id),serviceMonth:r.serviceMonth,sourceFormId:String(r.id)}})},
    voidForm(r) {this.voiding={type:'service-form',id:r.id,rebuild:!['draft','rejected'].includes(r.status)}},
    async documentVoided(result) {await this.load();this.$emit('changed');if(result.replacementId){const draft=this.forms.find(row=>Number(row.id)===Number(result.replacementId));if(draft)this.openForm(draft)}},
    withdrawForm(r) {this.$antdconfirm({title:'确认撤回尚未办理的审批？',content:'当前审批待办将取消，修改后需要重新提交。',onOk:async()=>{await withdrawDocument('service-form',r.id,{revision:r.revision});await this.load();this.$emit('changed')}})},
    complete(r) {this.$antdconfirm({title:'确认本月服务事项已办理完成？',content:'请确认本期约定的服务事项已实际办妥。确认服务办结不会登记工资发放，也不会替代人事核对或财务审批。',onOk:async()=>{await this.api('/service-forms/'+r.id+'/complete','post',{revision:r.revision});await this.load();this.$emit('changed')}})},
    downloadFeeTemplate() {this.excel(this.feeInputFields,[],'客户账单计费明细模板')},
    lineServiceFee(row){return row.serviceFeeTotal==null||row.serviceFeeTotal===''?customerLineAmount(row,this.template,this.config):Number(row.serviceFeeTotal)},
    setLineServiceFee(row,value){this.$set(row,'serviceFeeTotal',value==null||value===''?null:value)},
    async importFees(file) {try {const book=XLSX.read(await file.arrayBuffer(),{type:'array'});const labels=new Set([...this.feeInputFields.map(([,label])=>label),'计量单位','实际工作量','客户结算单价','计费人月','计费人天','汇总工时','实际服务人次','管理费单价','综合含税单价','结算单价（元）','其他费用（元）','备注']);const rows=XLSX.utils.sheet_to_json(book.Sheets[book.SheetNames[0]],{defval:''}).map(row=>Object.fromEntries(Object.entries(row).filter(([label])=>labels.has(label))));this.editing.details.lines=readSettlementRows(rows,this.template,this.config).map(v=>({...v,lineId:key()}))}catch(e){if(!e.notified)this.$message.error(e.message||String(e))}return false},
    wageTemplate() {this.excel(this.wageInputFields,[],'项目服务人员录入模板')},
    async importWages(file) {try {this.editing.details.payrollRows=(await this.parse(file,this.wageInputFields)).map(v=>{const name=String(v.positionName||'').trim(),lines=name?this.editing.details.lines.filter(l=>String(l.name||'').trim()===name):[];return {...this.newWage(),...v,billingLineId:lines.length===1?lines[0].lineId:''}})}catch(e){if(!e.notified)this.$message.error(e.message||String(e))}return false},
    copyWages() {const existing=this.editing.details.payrollRows;this.editing.details.payrollRows=this.editing.details.lines.filter(r=>Number(r.payrollAmount)>0).map(r=>({...this.newWage(),...Object.fromEntries(wageFields.filter(([f])=>r[f]!=null).map(([f])=>[f,r[f]])),...(existing.find(w=>w.phone && w.phone===r.phone)||{}),key:key()}));this.employeeCheck={}},
    enableDetailed(){this.$antdconfirm({title:'改为按人填写应发与缴费？',content:'原实发只作为参考，不能倒推应发。请补录每人的应发、个人扣款及公司承担，并选择对应计费岗位。',onOk:()=>{this.$set(this.editing.details,'employeeCostVersion',2);this.editing.details.payrollRows=this.editing.details.payrollRows.map(r=>({...this.newWage(),...r,legacyNetReference:r.payrollAmount,grossPay:0,payrollAmount:0,billingLineId:this.editing.details.lines.length===1?this.editing.details.lines[0].lineId:''}))}})},
    removeWage(row) {this.editing.details.payrollRows=this.editing.details.payrollRows.filter(r=>r.key!==row.key);this.employeeCheck={}},
    async checkEmployees(isSupplement=false) {
      if(this.checking)return false
      const target=isSupplement?this.supplement:this.editing
      if(!target?.serviceMonth)return this.$message.warning('请先选择服务月份')
      const rows=isSupplement?target.rows:target.details.payrollRows,signature=JSON.stringify(rows),month=target.serviceMonth
      this.checking=true
      try {
        const {data}=await this.api('/service-form-employees/check','post',{serviceMonth:month,rows,formId:target.id})
        if(target!==(isSupplement?this.supplement:this.editing) || signature!==JSON.stringify(isSupplement?target.rows:target.details.payrollRows) || month!==target.serviceMonth)return false
        this.employeeCheck=data
        data.rows.forEach((match,index)=>{Object.entries(match.profile||{}).forEach(([field,value])=>{if(!rows[index][field] && value)this.$set(rows[index],field,value)})})
        return data.ready
      }catch(e){this.$message.error(e.message);return false}finally{this.checking=false}
    },
    canSupplement(r) {return ['active','completed'].includes(r.status) && !r.payrollId && !r.employeeAssociationReady && this.payrollEnabled(r) && this.showModuleAction('projects','service_followup')},
    async openSupplement(r) {try {const {data}=await this.api('/service-forms/'+r.id+'/employees');this.employeeCheck=data.check;this.supplement={id:r.id,revision:r.revision,serviceMonth:r.serviceMonth,rows:data.rows.map(v=>({...this.newWage(),...v,key:key(),_locked:Object.fromEntries(wageFields.map(([f])=>[f,!!v[f]]))}))}}catch(e){if(!e.notified)this.$message.error(e.message||String(e))}},
    async saveSupplement() {if(this.busy)return;this.busy=true;try {const {data}=await this.api('/service-forms/'+this.supplement.id+'/employees','post',this.supplement);this.$message.success(`资料已补齐，新增员工 ${data.createdCount} 人，新增关联 ${data.associatedCount} 人`);this.supplement=null;await this.load();this.$emit('changed')}catch(e){if(!e.notified)this.$message.error(e.message||String(e))}finally{this.busy=false}}
  }
}
</script>
<style scoped>
.toolbar{display:flex;flex-wrap:wrap;align-items:center;gap:12px;margin:16px 0}.toolbar .ant-input-search{width:270px}.notice{margin:14px 0}.actions{display:flex;flex-wrap:wrap;gap:10px}small{display:block;color:#8590a2}.muted{font-size:12px;color:#8590a2;margin-top:12px}.warning{color:#d46b08}.project-workforce{min-width:0}
.service-guide{padding:18px;margin:16px 0;border:1px solid #c9eae4;border-radius:8px;background:#f5fcfa;min-width:0}.guide-header{display:flex;align-items:center;justify-content:space-between;gap:12px;flex-wrap:wrap}.guide-month{min-width:260px;max-width:100%}.guide-steps{display:grid;grid-template-columns:repeat(auto-fit,minmax(135px,1fr));gap:16px;list-style:none;margin:20px 0;padding:0}.guide-steps li{display:flex;align-items:flex-start;gap:8px;color:#7a8795;min-width:0}.step-number{display:flex;align-items:center;justify-content:center;flex:0 0 26px;height:26px;border:1px solid #cbd5df;border-radius:50%;background:#fff}.guide-steps strong{font-size:13px;font-weight:500;line-height:26px}.guide-steps small{font-size:12px;line-height:18px}.guide-steps .done{color:#188671}.guide-steps .done .step-number{background:#e4f6ef;border-color:#8cd5bf}.guide-steps .current strong{color:#126f60;font-weight:600}.guide-steps .current .step-number{border-color:#159d85;color:#126f60}.guide-next{display:flex;align-items:center;justify-content:space-between;gap:20px;padding-top:14px;border-top:1px solid #dceee8}.guide-next p{margin:6px 0 0;color:#647383;font-size:13px;line-height:1.7}.guide-next .ant-btn{flex-shrink:0}.guided-actions{align-items:center}.row-next{margin-top:8px;color:#647383}@media(max-width:650px){.service-guide{padding:12px}.guide-next{align-items:flex-start;flex-direction:column;gap:12px}.guide-steps{grid-template-columns:repeat(2,minmax(0,1fr))}.guide-month{width:100%;min-width:0}}
</style>
