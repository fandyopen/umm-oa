import assert from 'node:assert/strict'
import fs from 'node:fs'
import test from 'node:test'
import compiler from 'vue-template-compiler'

const read=file=>fs.readFileSync(new URL('../../'+file,import.meta.url),'utf8')
const path='src/views/eos/crm/contract/modules/'
function dialog(api=async()=>({data:{id:42,name:'新名称'}})) {
  const part=compiler.parseComponent(read(path+'ContractNameDialog.vue'))
  const definition=new Function('withModuleContexts','crmModules','renameContract',part.script.content.replace(/^import .*$/gm,'').replace('export default','return'))(()=>({}),{contract:{}},api)
  const events=[],messages=[];const record={id:42,name:'旧名称',code:'HT42',revision:3,status:'active',effectiveVersion:1}
  const vm={record,...definition.data.call({record}),...definition.methods,$emit:(...args)=>events.push(args),$message:{success:s=>messages.push(s),error:s=>messages.push(s)},checkModuleAction:async()=>true,$refs:{form:{validate:done=>done(true)}}}
  return {vm,events,messages}
}

test('contract rename dialog and both entry points compile',()=>{
  for(const file of ['ContractNameDialog','ContractWorkspace','ContractDetail'])assert.deepEqual(compiler.compile(compiler.parseComponent(read(path+file+'.vue')).template.content).errors,[],file)
})
test('name-only save sends identity and concurrency guards without contract business fields',async()=>{
  const calls=[];const {vm,events}=dialog(async(...args)=>{calls.push(args);return {data:{id:42,name:'新名称'}}})
  vm.form.name='  新名称  ';await vm.save()
  assert.deepEqual(calls,[[42,{name:'新名称',originalName:'旧名称',revision:3}]])
  assert.deepEqual(events,[['success',{id:42,name:'新名称'}],['close']]);assert.equal(vm.record.name,'旧名称')
})
test('permission or validation failures never call the rename endpoint',async()=>{
  let count=0;const {vm}=dialog(async()=>{count++;return {}})
  vm.checkModuleAction=async()=>false;await vm.save();assert.equal(count,0)
  vm.checkModuleAction=async()=>true;vm.$refs.form.validate=done=>done(false);await vm.save();assert.equal(count,0)
})
test('conflicts keep the edited name and modal open for correction',async()=>{
  const {vm,events}=dialog(async()=>{throw Object.assign(new Error('名称已修改'),{code:409})})
  vm.form.name='暂存新名称';await vm.save();assert.equal(vm.form.name,'暂存新名称');assert.equal(vm.saving,false);assert.deepEqual(events,[])
})
test('repeated saves during a pending request perform a single write',async()=>{
  let finish,count=0;const promise=new Promise(resolve=>finish=resolve)
  const {vm}=dialog(async()=>{count++;await promise;return {data:{id:42,name:'新名称'}}})
  const first=vm.save(),second=vm.save();await Promise.resolve();await Promise.resolve();finish();await Promise.all([first,second]);assert.equal(count,1)
})
