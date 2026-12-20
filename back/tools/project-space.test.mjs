import test from 'node:test'
import assert from 'node:assert/strict'
import { projectSpaceTab, projectSpaceStep, projectPayrollMonth } from '../../src/utils/projectSpace.js'

test('project-space links retain useful legacy tabs and reject inaccessible tabs',()=>{
  assert.equal(projectSpaceTab('forms'),'handover')
  assert.equal(projectSpaceTab('workforce'),'people')
  assert.equal(projectSpaceTab('finance',false),'overview')
  assert.equal(projectSpaceTab('unknown'),'overview')
})
test('project-space guidance leads through manager, handover, review and personnel without billing dependencies',()=>{
  const info={writable:true,project:{managerUserId:null},handovers:[]}
  assert.equal(projectSpaceStep(info).action,'settings')
  info.project.managerUserId=7
  assert.equal(projectSpaceStep(info).tab,'handover')
  info.handovers=[{status:'submitted'}]
  assert.match(projectSpaceStep(info).title,/确认接收/)
  info.handovers[0].status='approving'
  assert.match(projectSpaceStep(info).title,/审批/)
  info.handovers=[{status:'rejected'},{status:'confirmed'}]
  assert.match(projectSpaceStep(info).description,/不会覆盖当前执行版本/)
  info.handovers=[{status:'confirmed'}]
  assert.equal(projectSpaceStep(info).tab,'people')
  assert.match(projectSpaceStep(info).description,/账单由财务独立/)
  info.writable=false
  assert.equal(projectSpaceStep(info).button,undefined)
})

test('default payroll month stays within the signed project service period',()=>{
 const project={projectStartDate:'2026-12-01',projectEndDate:'2027-02-28'}
 assert.equal(projectPayrollMonth(project,'2026-11'),'2026-12')
 assert.equal(projectPayrollMonth(project,'2027-01'),'2027-01')
 assert.equal(projectPayrollMonth(project,'2027-03'),'2027-02')
})
