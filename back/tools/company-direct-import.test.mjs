import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import { createRequire } from 'node:module'
const require=createRequire(import.meta.url),Vue=require('vue'),XLSX=require('xlsx'),compiler=require('vue-template-compiler')
const root=new URL('../../',import.meta.url),read=path=>fs.readFileSync(new URL(path,root),'utf8')
const schema=JSON.parse(read('public/templates/hr/catalog.json')).templates.employee
const source=read('src/views/enterprise/hr/templates.js').replace(/^import .*$/gm,'').replace(/export /g,'')
const helpers=new Function('XLSX','Vue',source+';return {convertCell,suggestColumn,normalizeEmploymentStatus,normalizeEmployeeSex,importableRows}')(XLSX,Vue)
function importer(commit=async()=>({data:{}})){
  const parsed=compiler.parseComponent(read('src/components/HrExcelImport/index.vue'))
  const deps={XLSX,...helpers,templateState:{ready:true},getTemplateSchema:()=>schema,loadTemplateCatalog:async()=>{},exportTemplate:async()=>{},loadEmploymentTypes:async()=>[],normalizeEmploymentType:value=>String(value||'')}
  const options=new Function(...Object.keys(deps),parsed.script.content.replace(/^import .*$/gm,'').replace('export default','return'))(...Object.values(deps))
  const vm=new Vue({...options,created:undefined,propsData:{visible:true,type:'employee',commitApi:commit}})
  vm.$message={success(){},error(message){throw new Error(message)}}
  return vm
}
function spreadsheet(values){
  const book=XLSX.utils.book_new();XLSX.utils.book_append_sheet(book,XLSX.utils.aoa_to_sheet([['员工编号','姓名','部门','手机','任职状态'],...values]),'数据')
  return XLSX.read(XLSX.write(book,{type:'buffer',bookType:'xlsx'}),{type:'buffer'})
}

test('company-direct department labels survive Excel parsing, validation and preview without mutating employee IDs',async()=>{
  const calls=[],vm=importer(async payload=>{calls.push(payload);return {data:{}}})
  vm.book=spreadsheet(['公司直属','公司直属成员','公司直属人员','公司直属员工'].map((label,index)=>['UMM999999','直属员工'+index,' '+label+' ','1398120000'+index,'在职']))
  vm.sheetNames=['数据'];vm.sheetName='数据';vm.selectSheet()
  const payload=vm.payload([]);assert.equal(vm.errors.length,0);assert.equal(payload.rows.length,4)
  for(const row of payload.rows){assert.equal(row.deptName,'公司直属');assert.equal(row.employmentStatus,'active')}
  await vm.submit();assert.equal(vm.previewed,true);assert.equal(calls.length,0)
  await vm.submit();assert.equal(calls.length,1)
  for(const row of calls[0].rows){assert.equal(row.deptName,'公司直属');assert.equal(row.employeeNo,undefined)}
  vm.$destroy()
})

test('empty departments explain company-direct membership while arbitrary department values retain their validation path',()=>{
  const vm=importer();vm.book=spreadsheet([['UMM000001','空部门员工','','13981200021','在职']]);vm.sheetNames=['数据'];vm.sheetName='数据';vm.selectSheet();vm.payload([])
  assert.equal(vm.errors.length,1);assert.match(vm.errors[0],/第2行部门为空.*公司直属.*当前部门/)
  assert.equal(helpers.convertCell(' 公司直署 ',{key:'deptName',type:'text'}),'公司直署','Unknown names must reach the server for rejection')
  vm.$destroy()
})

test('company-direct import hints and organization import pages compile',()=>{
  for(const file of ['src/components/HrExcelImport/index.vue','src/views/enterprise/components/memberElement/index.vue','src/views/enterprise/hr/employees.vue']){
    const parsed=compiler.parseComponent(read(file));assert.deepEqual(compiler.compile(parsed.template.content).errors,[],file)
  }
})

test('selecting an Excel file synchronously disables the upload components default HTTP request',()=>{
  const vm=importer(),selected=[],file={name:'员工信息.xlsx'}
  vm.read=value=>{selected.push(value);return Promise.resolve(false)}
  assert.equal(vm.beforeRead(file),false,'Ant Design Vue 1.x uploads when a Promise resolves to false')
  assert.deepEqual(selected,[file]);vm.$destroy()
})
