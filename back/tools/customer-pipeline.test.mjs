import assert from 'node:assert/strict'
import test from 'node:test'
import { nextAction, followupTarget, salesDraft } from '../../src/views/eos/crm/customer/pipeline.js'
import { groupedPermissionTree, allPermissionKeys } from '../../src/utils/modulePermissionTree.js'

const allow = () => true
const row = { id: 1, opportunityId: 7, opportunityStage: '初步接洽', pipelineStage: '待跟进' }
const guide = fields => nextAction({ ...row, ...fields }, allow).key

test('a customer has one suggested action, with approval, pool and stage precedence', () => {
  assert.equal(guide({}), 'followup')
  assert.equal(guide({ publicPool: '1' }), 'claim')
  assert.equal(guide({ salesPending: '审批中' }), 'detail')
  assert.equal(guide({ pendingWorkflows: [{}] }), 'detail')
  assert.equal(guide({ pipelineStage: '初步接洽' }), 'advance')
  assert.equal(guide({ pipelineStage: '待完善', opportunityId: undefined }), 'start')
  assert.equal(guide({ pipelineStage: '输单', opportunityStage: '输单' }), 'reactivate')
  assert.equal(guide({ pipelineStage: '赢单', opportunityStage: '赢单' }), 'create')
  assert.equal(nextAction({ ...row, pipelineStage: '需求确认' }, () => false).key, 'detail')
  assert.equal(followupTarget(row), '需求确认')
  assert.equal(followupTarget({ ...row, opportunityStage: '商务谈判' }), '')
  assert.equal(followupTarget({ ...row, salesPending: '修改中' }), '')
  assert.equal(salesDraft({expectedAmount:0}).expectedAmount,0)
})

test('existing contracts supersede first followup, handovers require an effective contract', () => {
  const primary = pipelineContract => guide({ opportunityId: undefined, pipelineContract })
  for (const status of ['draft', 'rejected', 'approved', 'pending', 'completed'])
    assert.equal(primary({ status, canCreateHandover: true }), 'contract')
  assert.equal(primary({ status:'active', canCreateHandover:true }), 'handover')
  assert.equal(primary({ status:'active', handoverDraftId:14 }), 'handover')
  assert.equal(primary({ status:'active', handoverCount:1 }), 'handovers')
  assert.equal(primary({ status:'active', canViewProjects:true, projectCount:1 }), 'projects')
  assert.equal(primary({ status:'active', canCreateHandover:false }), 'contract')
})

test('one permission group preserves both access controls', () => {
  const nodes=[340352,340590].map(id=>({id, children:[{id:'action:'+id+':track',isAction:true}]}))
  const groups=groupedPermissionTree(nodes)
  assert.equal(groups.length,1)
  assert.deepEqual(new Set(allPermissionKeys(groups)),new Set(allPermissionKeys(nodes)))
})

import { quoteEstimate, quotedRow, importedRow } from '../../src/views/eos/crm/customer/quote.js'
test('quotes apply monthly headcount, consolidated units and a separate percent base', () => {
  const rows = [
    {name:'A',count:10,unit:'m',price:80},
    {name:'B',count:10,unit:'h',price:5,quantity:100},
    {name:'C',count:20,unit:'percent',price:5,quantity:2500},
    {unit:'c',quantity:2,price:0},
    {unit:'t',quantity:10,price:3}
  ]
  const result = quoteEstimate(rows, 300)
  assert.equal(result.serviceFeeAmount,1455)
  assert.equal(result.grossMargin,1155)
  assert.equal(quoteEstimate(rows,undefined).grossMargin,null)
  assert.equal(quoteEstimate(rows,0).grossMargin,1455)
  assert.equal(quoteEstimate(rows,1600).grossMargin,-145)
  assert.ok(quoteEstimate([{unit:'h',price:5}],0).error)
  const original={positions:rows, opportunityTypes:['A1','B1']}
  const draft=salesDraft(original)
  draft.positions[0].count=99
  assert.equal(original.positions[0].count,10)
  const reloaded=importedRow(quotedRow(original))
  assert.equal(reloaded.positions.length,5)
  assert.equal(reloaded.positions[3].price,'0')
  assert.equal(reloaded.positions[2].unit,'percent')
  assert.equal(quoteEstimate(reloaded.positions,300).grossMargin,1155)
})
