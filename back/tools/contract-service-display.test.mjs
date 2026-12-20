import assert from 'node:assert/strict'
import fs from 'node:fs'
import test from 'node:test'
import compiler from 'vue-template-compiler'
import { contractServiceSummary } from '../../src/views/eos/crm/contract/shared.js'
import * as shared from '../../src/views/eos/crm/contract/shared.js'

test('contract list and detail compile with service information',()=>{
  for(const file of ['ContractWorkspace','ContractDetail']) {
    const source=fs.readFileSync(new URL('../../src/views/eos/crm/contract/modules/'+file+'.vue',import.meta.url),'utf8')
    assert.deepEqual(compiler.compile(compiler.parseComponent(source).template.content).errors,[],file)
  }
})
test('unsigned contracts show the checked services and explicit recruitment setting',()=>{
  assert.deepEqual(contractServiceSummary({effectiveVersion:0,serviceType:'full_risk_transfer',serviceTypeLabel:'自定义服务类型',serviceConfig:{recruitmentRequired:true,payrollService:true,socialInsuranceService:false,housingFundService:true,commercialInsuranceService:true},effectiveServiceConfig:{recruitmentRequired:false}}),{responsibilityLabel:'\u65e0\u8d23\u4efb',typeLabel:'自定义服务类型',recruitmentRequired:true,services:['代发工资','代缴公积金','商业保险']})
})
test('signed contracts use one effective version even when an unfinished revision changes the type and services',()=>{
  const result=contractServiceSummary({effectiveVersion:1,versionNo:2,serviceType:'position_outsourcing',serviceTypeLabel:'岗位外包',serviceConfig:{recruitmentRequired:true,socialInsuranceService:true},effectiveServiceType:'full_risk_transfer',effectiveServiceTypeLabel:'全风险服务已改名',effectiveServiceConfig:{recruitmentRequired:false,payrollService:true,commercialInsuranceService:true}})
  assert.deepEqual(result,{responsibilityLabel:'\u65e0\u8d23\u4efb',typeLabel:'岗位外包',recruitmentRequired:false,services:['代发工资','商业保险']})
})
test('false legacy values are not treated as selected, and empty data does not invent recruitment',()=>{
  assert.deepEqual(contractServiceSummary({serviceType:'position_outsourcing',serviceConfig:{recruitmentRequired:'false',payrollService:'false',socialInsuranceService:'1',housingFundService:1,commercialInsuranceService:0}}),{responsibilityLabel:'\u65e0\u8d23\u4efb',typeLabel:'position_outsourcing',recruitmentRequired:false,services:['代缴社保','代缴公积金']})
  assert.deepEqual(contractServiceSummary(),{responsibilityLabel:'\u65e0\u8d23\u4efb',typeLabel:'—',recruitmentRequired:null,services:[]})
})
test('classification codes do not imply recruitment or service settings',()=>{
  assert.equal(contractServiceSummary({serviceType:'全风险转移外包'}).recruitmentRequired,null)
  assert.equal(contractServiceSummary({serviceType:'position_outsourcing'}).recruitmentRequired,null)
  assert.deepEqual(contractServiceSummary({serviceType:'payroll_only'}).services,[])
})
test('draft editing uses edit permission and reuses the full contract form with an immutable contract identity',()=>{
  const source=compiler.parseComponent(fs.readFileSync(new URL('../../src/views/eos/crm/contract/modules/ContractWorkspace.vue',import.meta.url),'utf8')).script.content
  let guards
  const dependencies={...shared,withModuleContexts:(_,actions)=>{guards=actions;return{}},crmModules:{contract:{},customer:{}},normalizeContractId:v=>Number(v)>0?Number(v):null,contractDetailTabs:['overview'],ContractLifecycleDialog:{},ContractApprovalButton:{},ContractNameDialog:{},ContractForm:{name:'SharedContractForm'},ContractDetail:{},CustomerDetail:{}}
  const options=new Function(...Object.keys(dependencies),source.replace(/^import .*$/gm,'').replace('export default','return'))(...Object.values(dependencies))
  assert.equal(guards.openForm({},42).action,'edit');assert.equal(guards.openForm({}).action,'add')
  const draft={id:42,status:'draft',canEditCustomer:true};assert.equal(options.methods.canEditDraft(draft),true);assert.equal(options.methods.canEditDraft({...draft,status:'rejected'}),true)
  for(const record of [{...draft,status:'active'},{...draft,lifecyclePending:true},{...draft,canEditCustomer:false}])assert.equal(!!options.methods.canEditDraft(record),false)
  let modal,loaded=0,opened=0
  options.methods.openForm.call({$createAntdModal:m=>modal=m,load:()=>loaded++,openDetail:()=>opened++},{},42)
  assert.equal(modal.content.template,dependencies.ContractForm);assert.equal(modal.content.props.contractId,42);assert.equal(modal.modalProps.title,'修改合同草稿')
  modal.onOk({payload:{id:42}});assert.equal(loaded,1);assert.equal(opened,0)
})
