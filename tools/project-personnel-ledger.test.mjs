import assert from 'node:assert/strict'
import fs from 'node:fs'
import test from 'node:test'
import Vue from 'vue'
import compiler from 'vue-template-compiler'
import { stages, applicationStageFilters, applicationSubstate, guaranteeStates, jobStates } from '../src/views/eos/recruitment/shared.js'

const component = path => compiler.parseComponent(fs.readFileSync(new URL('../src/views/eos/' + path + '.vue', import.meta.url), 'utf8'))
const ledger = component('delivery/components/ProjectPersonnelLedger')
const options = new Function('guaranteeStates', ledger.script.content.replace(/^import .*$/gm, '').replace('export default', 'return'))(guaranteeStates)

test('both entry paths share the same Vue 2 ledger, with no direct import in the recruitment tab', () => {
  for (const path of ['delivery/components/ProjectWorkforce', 'delivery/space/modules/RecruitmentRoster']) {
    const view = component(path)
    assert.match(view.template.content, /<project-personnel-ledger/)
    assert.deepEqual(compiler.compile(view.template.content).errors, [])
    if (path.endsWith('RecruitmentRoster')) assert.doesNotMatch(view.template.content, /importPeople/)
  }
  assert.deepEqual(compiler.compile(ledger.template.content).errors, [])
})

test('confirmed candidates stay employed during and after guarantee while the job retains its own status', () => {
  assert.deepEqual(['entered', 'guarantee', 'completed'].map(key => stages[key]), ['在职中','在职中','在职中'])
  assert.equal(applicationStageFilters.employed, '在职中')
  assert.equal(Object.values(applicationStageFilters).filter(s => s === '在职中').length, 1)
  assert.equal(applicationSubstate({stage:'guarantee', guaranteeStatus:'active'}), '保证期中')
  assert.equal(applicationSubstate({stage:'completed', guaranteeStatus:'completed'}), '期满结案')
  assert.equal(jobStates.completed, '已完成')
})

test('internal members, future hires and pending batches cannot inflate current headcount or leak into filtered exports', () => {
  const rows = [
    { id: 1, staffName: '李一', employmentEmployer: 'client', guaranteeStatus: 'active', personnelStatus: '在职中' },
    { id: 2, nickName: '孙二', employeeNo: 'UMM000123', personnelStatus: '待入职' },
    { id: 3, nickName: '王三', personnelStatus: '已离职' }
  ]
  const members = [{ userId: 4, userName: '张四', roles: ['项目负责人', '销售负责人'] }]
  const batches = [{id: 6, status:'running', rows:[{name:'赵五',phone:'13800000001'}]}, {id: 7, status:'withdrawn', rows:[{name:'吴六',phone:'13800000002'}]}]
  const vm = new Vue({...options,propsData:{rows,members,batches}})
  assert.deepEqual(Object.fromEntries(vm.metrics.map(m => [m.name,m.count])), { 服务人员:3, 待审批:1, 在职中:1, 保证期中:1, 已离职:1, 内部协作:1 })
  assert.equal(vm.visible.length, 6)
  assert.deepEqual(vm.exportRows.map(r => r.id), [1,2,3])
  vm.group = 'internal'
  assert.equal(vm.visible[0].job, '项目负责人、销售负责人')
  assert.equal(vm.exportRows.length, 0)
  vm.group = 'service'
  vm.status = '在职中'
  assert.deepEqual(vm.visible.map(r => r.name), ['李一'])
  vm.status = 'all'
  vm.keyword = 'umm000123'
  assert.deepEqual(vm.exportRows.map(r => r.id), [2])
})
