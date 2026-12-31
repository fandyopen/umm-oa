import assert from 'node:assert/strict'
import fs from 'node:fs'
import test from 'node:test'
import {createRequire} from 'node:module'
import compiler from 'vue-template-compiler'
const require=createRequire(import.meta.url)
const XLSX=require('xlsx')
const XLSXStyle=require('xlsx-js-style')
const read=path=>fs.readFileSync(new URL('../../'+path,import.meta.url),'utf8')
const load=(file,deps,names)=>{const source=read(file).replace(/^import .*$/gm,'').replace(/export /g,'');return new Function(...Object.keys(deps),source+';return {'+names.join(',')+'}')( ...Object.values(deps))}
const catalog=JSON.parse(read('public/templates/hr/catalog.json'))
const templatesModule=load('src/views/enterprise/hr/templates.js',{XLSX,Vue:require('vue'),saveAs:()=>{},getHrTemplateCatalog:async()=>({data:catalog}),downloadFixedTemplate:()=>{}},['templateState','loadTemplateCatalog','buildWorkbook','convertCell','suggestColumn','normalizeEmploymentStatus','normalizeEmployeeSex','importableRows','fillEmployeeTemplate'])
await templatesModule.loadTemplateCatalog()
const {buildWorkbook,convertCell,suggestColumn,normalizeEmploymentStatus,normalizeEmployeeSex,importableRows}=templatesModule
const {groups:templateGroups}=catalog
const templates=templatesModule.templateState.templates
const shared=load('src/views/enterprise/hr/hrShared.js',{},['statusNames','eventNames'])
const reports=load('src/views/enterprise/hr/reports.js',shared,['employeeRecords','salaryImportRecords','projectEmployeeRecords','payrollReportEntries','payrollSummary','changeRecords'])

test('all templates are downloadable in one valid workbook with instructions and empty data',()=>{
  const types=templateGroups.flatMap(g=>g.types)
  assert.deepEqual([...types].sort(),Object.keys(templates).sort())
  assert.ok(types.every(type=>templates[type].fields.every(field=>field.key!=='dingtalkUserId')))
  assert.equal(types.length,15)
  const restored=XLSX.readFile(new URL('../../public/templates/hr/all.xlsx',import.meta.url),{cellNF:true,sheetStubs:true})
  assert.equal(restored.SheetNames.length,16)
  assert.ok(restored.SheetNames.includes('填写说明'))
  types.forEach((type,index)=>{
    const single=XLSX.readFile(new URL('../../public/templates/hr/'+type+'.xlsx',import.meta.url),{cellNF:true,sheetStubs:true})
    assert.deepEqual(single.SheetNames,['数据','填写说明'])
    const singleSheet=single.Sheets['数据']
    const singleHeaders=XLSX.utils.sheet_to_json(singleSheet,{header:1})[0]
    assert.deepEqual(singleHeaders,templates[type].fields.map(f=>f.label))
    assert.ok(!singleHeaders.includes('钉钉人员ID'))
    const sheet=restored.Sheets[restored.SheetNames[index]]
    assert.deepEqual(XLSX.utils.sheet_to_json(sheet,{header:1})[0],templates[type].fields.map(f=>f.label))
    const filled=XLSX.utils.sheet_to_json(sheet,{header:1,defval:'',raw:true}).slice(1).filter(row=>row.some(value=>value!==''&&value!==null))
    assert.equal(filled.length,0)
    assert.equal(sheet.A1.v,templates[type].fields[0].label)
    templates[type].fields.forEach((field,c)=>{
      if(field.type==='text'||field.type==='date'){
        assert.equal(sheet[XLSX.utils.encode_cell({r:1,c})].z,'@')
        assert.equal(sheet[XLSX.utils.encode_cell({r:500,c})].z,'@')
        assert.equal(singleSheet[XLSX.utils.encode_cell({r:1,c})].z,'@')
        assert.equal(singleSheet[XLSX.utils.encode_cell({r:500,c})].z,'@')
      }
    })
  })
})
test('identity and banking numbers keep leading zeros; money retains numeric values',()=>{
  const book=buildWorkbook([{type:'payment',records:[{employeeNo:'000123',bankAccount:'001234567890123456789',netAmount:1234.56,paidAmount:0,remainingAmount:1234.56}]}])
  const restored=XLSX.read(XLSX.write(book,{type:'buffer',bookType:'xlsx'}),{type:'buffer'})
  const rows=XLSX.utils.sheet_to_json(restored.Sheets['数据']);assert.equal(rows[0]['员工编号'],'000123');assert.equal(rows[0]['银行卡号'],'001234567890123456789');assert.equal(rows[0]['实发金额'],1234.56)
})
test('salary exports can be imported with the same headers and raw pay types',()=>{
  for (const payType of ['monthly','daily']) {
    const record={employeeNo:'000012',employeeName:'测试',effectiveDate:'2026-11-01',payType,baseAmount:120,allowance:0,reason:'测试调薪'}
    const book=buildWorkbook([{type:'salaryReport',records:[record]}])
    const restored=XLSX.read(XLSX.write(book,{type:'buffer',bookType:'xlsx'}),{type:'buffer'})
    const matrix=XLSX.utils.sheet_to_json(restored.Sheets['数据'],{header:1})
    for (const field of templates.salary.fields) {
      const header=suggestColumn(matrix[0],field)
      assert.ok(header)
      const actual=convertCell(matrix[1][matrix[0].indexOf(header)],field)
      if (record[field.key]!==undefined) assert.equal(actual,record[field.key])
    }
  }
})
test('all-employee salary import export carries identifiers and known salary fields, defaulting only allowance and reason',()=>{
  assert.deepEqual(reports.salaryImportRecords([
    {employeeNo:'E001',nickName:'甲',effectiveDate:'2026-10-01',payType:'monthly',baseAmount:8000,allowance:500,reason:'已确认标准'},
    {employeeNo:'E002',employeeName:'乙',baseAmount:6200},
    {employeeNo:'P001',employeeName:'项目员工',workforceType:'outsourced',baseAmount:10000}
  ]),[
    {employeeNo:'E001',employeeName:'甲',effectiveDate:'2026-10-01',payType:'monthly',baseAmount:8000,allowance:500,reason:'已确认标准'},
    {employeeNo:'E002',employeeName:'乙',effectiveDate:'',payType:'',baseAmount:6200,allowance:0,reason:'员工薪资导入'}
  ])
})
test('salary import export preserves the current salary record reason and effective fields',()=>{
  assert.deepEqual(reports.salaryImportRecords([
    {employeeNo:'E001',nickName:'甲',baseAmount:8000,allowance:500},
    {employeeNo:'E002',nickName:'乙',baseAmount:6200}
  ],[
    {employeeNo:'E001',effectiveDate:'2026-10-01',payType:'monthly',baseAmount:8000,allowance:500,reason:'正式定薪'},
    {employeeNo:'E001',effectiveDate:'2026-08-01',payType:'monthly',baseAmount:7000,allowance:300,reason:'历史标准'}
  ]),[
    {employeeNo:'E001',employeeName:'甲',effectiveDate:'2026-10-01',payType:'monthly',baseAmount:8000,allowance:500,reason:'正式定薪'},
    {employeeNo:'E002',employeeName:'乙',effectiveDate:'',payType:'',baseAmount:6200,allowance:0,reason:'员工薪资导入'}
  ])
})
test('project employee export includes permitted salary values and excludes payroll management fields',()=>{
  const row=reports.projectEmployeeRecords([{employeeNo:'P001',nickName:'项目员工',deptName:'项目部',positionName:'技术员',phonenumber:'13800000001',workProvince:'广东省',workCity:'广州市',entryDate:'2026-12-01',employmentStatus:'active',effectiveDate:'2026-12-01',payType:'monthly',baseAmount:9000,allowance:500,salaryDescription:'基础工资',salaryStatus:'confirmed'}])[0]
  assert.deepEqual(row,{employeeNo:'P001',employeeName:'项目员工',deptName:'项目部',positionName:'技术员',phonenumber:'13800000001',workLocation:'广东省 / 广州市',entryDate:'2026-12-01',employmentStatus:'在职',effectiveDate:'2026-12-01',payType:'monthly',baseAmount:9000,allowance:500,salaryDescription:'基础工资'})
  assert.equal(Object.keys(row).some(key=>['salaryStatus','reason','salaryId'].includes(key)),false)
})

test('employee exports preserve the agreed 22 columns and roundtrip protected text values',()=>{
  const labels=['员工编号','姓名','部门','职位','手机','身份证号','紧急联系电话','性别','任职状态','入职日期','转正日期','离职日期','开户人','开户银行','银行卡号','社保（五险）','公积金','合同开始日期','合同结束日期','工资标准','月固定补贴','薪资说明']
  assert.deepEqual(templates.employee.fields.map(f=>f.label),labels)
  const record={employeeNo:'UMM000012',employeeName:'测试人员',deptName:'测试部门',positionName:'项目PM',phonenumber:'13900000001',idCard:'001234567890123456',emergencyPhone:'02012345678',sex:'1',employmentStatus:'active',entryDate:'2026-01-01',contractStart:'2026-01-01',contractEnd:'2027-01-01',baseAmount:6200,allowance:0,salaryDescription:'6200底薪+绩效',bankAccount:'001234567890123456789'}
  const exported=reports.employeeRecords([record])[0]
  const book=XLSXStyle.readFile(new URL('../../public/templates/hr/employee.xlsx',import.meta.url),{cellStyles:true,cellNF:true})
  templatesModule.fillEmployeeTemplate(XLSXStyle,book,templates.employee.fields,[exported])
  const restored=XLSX.read(XLSXStyle.write(book,{type:'buffer',bookType:'xlsx'}),{type:'buffer'})
  const matrix=XLSX.utils.sheet_to_json(restored.Sheets['数据'],{header:1,defval:''})
  assert.deepEqual(matrix[0],labels)
  for(const field of templates.employee.fields){
    const value=matrix[1][labels.indexOf(field.label)]
    assert.equal(convertCell(value,field),exported[field.key]??'')
  }
  const masked={...exported,...Object.fromEntries(templates.employee.fields.filter(f=>f.salarySensitive).map(f=>[f.key,'***']))}
  const maskedBook=XLSXStyle.readFile(new URL('../../public/templates/hr/employee.xlsx',import.meta.url),{cellStyles:true,cellNF:true})
  templatesModule.fillEmployeeTemplate(XLSXStyle,maskedBook,templates.employee.fields,[masked])
  const maskedRestored=XLSX.read(XLSXStyle.write(maskedBook,{type:'buffer',bookType:'xlsx'}),{type:'buffer'})
  const maskedMatrix=XLSX.utils.sheet_to_json(maskedRestored.Sheets['数据'],{header:1,defval:''})
  assert.equal(templates.employee.fields.filter(f=>f.salarySensitive).length,10)
  for(const field of templates.employee.fields.filter(f=>f.salarySensitive)){
    assert.equal(maskedMatrix[1][labels.indexOf(field.label)],'***')
    assert.equal(convertCell('***',field),'')
  }
})

test('employee contract dates match import labels and previous roster headers without mixing start and end',()=>{
  const cases=[['contractStart',['合同开始日期','劳动合同开始','劳动合同开始日期']],['contractEnd',['合同结束日期','劳动合同结束','劳动合同结束日期']]]
  for(const [key,headers] of cases){
    const field=templates.employee.fields.find(field=>field.key===key)
    assert.equal(templates.employeeReport.fields.find(field=>field.key===key).label,field.label)
    for(const header of [...headers,key])assert.equal(suggestColumn([header],field),header)
    const unrelated=key==='contractStart'?['入职日期','劳动合同结束']:['转正日期','劳动合同开始']
    assert.equal(suggestColumn(unrelated,field),'')
    assert.equal(convertCell('',field),'')
  }
})

test('payroll exports default tax as numeric zero and allows blank tax imports',()=>{
  const batch={id:21,period:'2026-11',revision:2,rows:[
    {id:7,tax:0,taxEntered:0,netAmount:1000,paidAmount:0,snapshot:{employeeNo:'0001',nickName:'待填写'}},
    {id:8,tax:0,taxEntered:1,netAmount:1000,paidAmount:0,snapshot:{employeeNo:'0002',nickName:'零税额'}}
  ]}
  const entries=reports.payrollReportEntries(batch)
  const records=entries.find(e=>e.type==='payroll').records
  assert.equal(records[0].tax,0);assert.equal(records[0].taxStatus,'默认0')
  assert.equal(records[1].tax,0);assert.equal(records[1].taxStatus,'已填写')
  const book=buildWorkbook(entries)
  const matrix=XLSX.utils.sheet_to_json(book.Sheets['工资表（草稿可回传）'],{header:1,defval:'',raw:true})
  const field=templates.payroll.fields.find(f=>f.key==='tax')
  assert.ok(!field.required)
  const index=matrix[0].indexOf(field.label)
  assert.equal(convertCell(matrix[1][index],field),0)
  assert.equal(convertCell(matrix[2][index],field),0)
})
test('member invitation uses the employee import schema without credentials or roles',()=>{
  const schema=templates.employee
  assert.equal(schema.fields.find(f=>f.key==='employeeName').label,'姓名')
  assert.ok(schema.fields.find(f=>f.key==='deptName').required)
  assert.ok(schema.fields.find(f=>f.key==='phonenumber').required)
  assert.equal(schema.fields.find(f=>f.key==='employeeNo').importable,false)
  for(const key of ['positionName','idCard','baseAmount','allowance','salaryDescription']) assert.ok(schema.fields.some(field=>field.key===key))
  for(const key of ['effectiveDate','payType','reason']) assert.ok(!schema.fields.some(field=>field.key===key))
  assert.ok(!schema.fields.some(f=>f.key==='salaryStatus'))
  assert.ok(!schema.fields.some(f=>['password','roleIds','tenantId_'].includes(f.key)))
})
test('employee import and roster export share one ordered archive schema',()=>{
  assert.equal(catalog.templates.employeeReport.schemaRef,'employee')
  assert.deepEqual(templates.employeeReport.fields,templates.employee.fields)
  assert.deepEqual(templates.employee.fields.map(f=>f.label),templates.employeeReport.fields.map(f=>f.label))
  assert.ok(templates.employee.fields.some(f=>f.key==='employmentStatus'))
  assert.ok(templates.employee.fields.some(f=>f.key==='exitDate'))
  assert.equal(templates.employee.fields.find(f=>f.key==='employeeNo').importable,false)
  assert.ok(!templates.employee.fields.some(f=>f.key==='salaryStatus'))
  assert.deepEqual(importableRows(templates.employee,[{employeeNo:'UMM000001',employeeName:'员工',baseAmount:6200,salaryStatus:'confirmed'}]),[
    {employeeName:'员工',baseAmount:6200}
  ])
  assert.deepEqual(importableRows(templates.employee,[{employeeNo:'UMM000001',employeeName:'员工',employmentStatus:'active'}]),[
    {employeeName:'员工',employmentStatus:'active'}
  ])
  assert.equal(normalizeEmploymentStatus('在职'),'active')
  assert.equal(normalizeEmploymentStatus('待离职'),'leaving')
  assert.equal(normalizeEmploymentStatus('已离职'),'departed')
  assert.throws(()=>normalizeEmploymentStatus('未知状态'),/任职状态/)
  assert.equal(normalizeEmployeeSex('男'),'0')
  assert.equal(normalizeEmployeeSex('1'),'1')
  assert.equal(normalizeEmployeeSex('未知'),'2')
  assert.throws(()=>normalizeEmployeeSex('其他'),/性别/)
})
test('catalog loading deduplicates concurrent requests and permits retry after failure',async()=>{
  let calls=0
  const module=load('src/views/enterprise/hr/templates.js',{XLSX,Vue:require('vue'),saveAs:()=>{},getHrTemplateCatalog:async()=>{calls++;if(calls===1)throw new Error('测试失败');return {data:catalog}},downloadFixedTemplate:()=>{}},['templateState','loadTemplateCatalog','getTemplateSchema'])
  assert.deepEqual(module.getTemplateSchema('salary').fields,[])
  const pending=module.loadTemplateCatalog()
  assert.equal(module.loadTemplateCatalog(),pending)
  await assert.rejects(pending,/测试失败/)
  assert.equal(module.templateState.ready,false)
  await module.loadTemplateCatalog()
  assert.equal(module.getTemplateSchema('salary').name,templates.salary.name)
  await module.loadTemplateCatalog()
  assert.equal(calls,2)
})
test('customer and recruitment templates match backend fields and preserve text identifiers after dynamic lookup is appended',()=>{
  const business=JSON.parse(read('public/templates/business/catalog.json'))
  const customerWorkbook=load('src/views/eos/crm/customer/customerWorkbook.js',{},['customerArchiveMatrix','customerSheetName','fillCustomerTemplate'])
  assert.equal(customerWorkbook.customerSheetName,'数据')
  const customerRows=[{name:'示例客户',serial:'C001',receivedAmount:1500}]
  assert.deepEqual(customerWorkbook.customerArchiveMatrix(business.templates.customer.fields,customerRows),[
    business.templates.customer.fields.map(field=>field.label),
    business.templates.customer.fields.map(field=>({name:'示例客户',serial:'C001',receivedAmount:1500}[field.key] ?? ''))
  ])
  const customerTemplate=XLSXStyle.readFile(new URL('../../public/templates/business/customer.xlsx',import.meta.url),{cellStyles:true})
  customerWorkbook.fillCustomerTemplate(XLSXStyle,customerTemplate,business.templates.customer.fields,customerRows)
  assert.deepEqual(XLSXStyle.utils.sheet_to_json(customerTemplate.Sheets['数据'],{header:1})[0],business.templates.customer.fields.map(field=>field.label))
  assert.deepEqual(XLSXStyle.utils.sheet_to_json(customerTemplate.Sheets['数据'])[0],Object.fromEntries(business.templates.customer.fields.map(field=>[field.label,customerRows[0][field.key] ?? ''])))
  assert.equal(customerTemplate.Sheets['数据'].A1.s.fill.fgColor.rgb,'164E63')
  const restoredCustomer=XLSXStyle.read(XLSXStyle.write(customerTemplate,{type:'buffer',bookType:'xlsx'}),{type:'buffer',cellStyles:true})
  assert.deepEqual(restoredCustomer.SheetNames,['数据','填写说明'])
  assert.deepEqual(XLSXStyle.utils.sheet_to_json(restoredCustomer.Sheets['数据'],{header:1})[0],business.templates.customer.fields.map(field=>field.label))
  assert.equal(restoredCustomer.Sheets['数据'].A1.s.patternType,'solid')
  assert.equal(restoredCustomer.Sheets['数据'].A1.s.fgColor.rgb,'164E63')
  for(const [type,schema] of Object.entries(business.templates)) {
    const book=XLSX.readFile(new URL('../../public/templates/business/'+type+'.xlsx',import.meta.url),{cellNF:true,cellStyles:true,sheetStubs:true})
    assert.deepEqual(XLSX.utils.sheet_to_json(book.Sheets['数据'],{header:1})[0],schema.fields.map(f=>f.label))
    assert.equal(XLSX.utils.sheet_to_json(book.Sheets['数据']).length,0)
    let restored=book
    if(type!=='customer') {
      const source=read('src/views/eos/recruitment/components/RecruitmentWorkspace.vue')
      const preserve=source.slice(source.indexOf('        const data = wb.Sheets[wb.SheetNames[0]]'),source.indexOf('        const lookup =',source.indexOf('    async downloadTemplate()')))
      new Function('XLSX','wb',preserve)(XLSX,book)
      XLSX.utils.book_append_sheet(book,XLSX.utils.json_to_sheet([{类型:'负责人',ID:'000012',名称:'测试人员'}]),'可选编号')
      restored=XLSX.read(XLSX.write(book,{type:'buffer',bookType:'xlsx'}),{type:'buffer',cellNF:true,sheetStubs:true})
    }
    schema.fields.forEach((f,index)=>{
      if(f.type==='text') assert.equal(restored.Sheets['数据'][XLSX.utils.encode_cell({r:500,c:index})].z,'@')
    })
    if(type!=='customer') assert.equal(XLSX.utils.sheet_to_json(restored.Sheets['可选编号'])[0].ID,'000012')
  }
})
test('DingTalk fields, Excel dates and explicit zeros are normalized without inventing missing values',()=>{
  assert.equal(suggestColumn(['工号','姓名'],templates.monthly.fields[0]),'工号')
  assert.equal(convertCell('2026年11月05日',{type:'date',label:'日期'}),'2026-11-05')
  const date=XLSX.SSF.parse_date_code(46331);assert.equal(convertCell(46331,{type:'date',label:'日期'}),`${date.y}-${String(date.m).padStart(2,'0')}-${String(date.d).padStart(2,'0')}`)
  assert.equal(convertCell(0,{type:'number',label:'金额'}),0);assert.equal(convertCell('',{type:'number',label:'金额'}),'');assert.throws(()=>convertCell('无效',{type:'number',label:'金额'}))
})
test('payroll roundtrip preserves version; reports separate failed and successful payment attempts',()=>{
  const batch={id:21,period:'2026-10',revision:3,rows:[{id:7,userId:2,baseAmount:1000,netAmount:1000,paidAmount:600,snapshot:{employeeNo:'0002',nickName:'测试人员',deptId:101,deptName:'研发部',bankAccount:'00123'},payments:[{id:1,amount:1000,status:'failed',referenceNo:'FAIL'},{id:2,amount:600,status:'paid',referenceNo:'OK',paymentDate:'2026-11-05'}]}]}
  const entries=reports.payrollReportEntries(batch)
  assert.equal(entries.length,5);assert.equal(entries[0].records[0].revision,3);assert.equal(entries[0].records[0].batchId,21)
  assert.equal(entries.find(e=>e.type==='paymentDetail').records.length,2)
  assert.equal(entries.find(e=>e.type==='payment').records[0].referenceNo,'OK')
  assert.equal(entries.find(e=>e.type==='departmentPayroll').records[0].remainingAmount,400)
  const book=buildWorkbook(entries);const grossCell=XLSX.utils.encode_cell({r:2,c:templates.payslip.fields.findIndex(f=>f.key==='grossAmount')});assert.ok(book.Sheets['员工工资明细'][grossCell].f.startsWith('SUM('))
  assert.equal(reports.changeRecords([{eventType:'regular',status:'effective'}])[0].eventType,'转正')
})
test('new Vue pages and reusable components compile without template errors',()=>{
  const files=['src/views/enterprise/hr/employees.vue','src/views/enterprise/hr/changes.vue','src/views/enterprise/hr/AttendanceWorkspace.vue','src/views/enterprise/hr/PayrollWorkspace.vue','src/views/enterprise/hr/PayrollRules.vue','src/views/enterprise/hr/self.vue','src/components/HrExcelImport/index.vue','src/components/HrTemplateDownloads/index.vue','src/components/HrApprovalDetail/index.vue','src/views/docs/pages/TemplateLibrary.vue','src/views/docs/pages/SharedFiles.vue']
  files.forEach(file=>{const parsed=compiler.parseComponent(read(file));assert.deepEqual(compiler.compile(parsed.template.content).errors,[],file)})
})
