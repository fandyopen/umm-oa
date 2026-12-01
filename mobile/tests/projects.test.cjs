const test = require('node:test')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const compiler = require('vue-template-compiler')

function projects(grants) {
  const calls = []
  const code = fs.readFileSync(path.join(__dirname, '../src/services/projects.js'), 'utf8')
    .replace(/^import .*$/gm, '').replace(/^export \{.*\} from .*$/gm, '').replace(/export /g, '')
  const service = new Function('can', 'submitAction', code + '\nreturn { canProjectAction, saveProjectAction }')(
    (module, action) => module === 'myProjects' && grants.includes(action),
    async (...args) => { calls.push(args); return { data: { status: 'pendingApproval' } } }
  )
  return { ...service, calls }
}

test('mobile project pages compile and catalog routes to dedicated card and detail pages', () => {
  for (const name of ['projects', 'project']) {
    const page = compiler.parseComponent(fs.readFileSync(path.join(__dirname, '../src/pages', name, 'index.vue'), 'utf8'))
    assert.deepEqual(compiler.compile(page.template.content).errors, [])
  }
  const source = fs.readFileSync(path.join(__dirname, '../src/services/catalog.js'), 'utf8')
  const catalog = new Function(source.replace(/export /g, '') + '\nreturn catalog')()
  assert.equal(catalog.myProjects.component, 'eos/recruitment/myProjects/index')
  assert.equal(catalog.myProjects.page, 'projects')
  assert.equal(catalog.myProjects.detailPage, 'project')
})

test('mobile project action visibility respects ownership, workflow state and individual grants', () => {
  const service = projects(['accept', 'jobs', 'followup'])
  const project = { status: 'pending', canAccept: true, canManageJobs: true }
  assert(service.canProjectAction(project, 'accept'))
  assert(service.canProjectAction(project, 'jobs'))
  assert(!service.canProjectAction({ ...project, canAccept: false }, 'accept'))
  assert(!service.canProjectAction({ ...project, canManageJobs: false }, 'jobs'))
  assert(!service.canProjectAction(project, 'unlink_job'))
  assert(!service.canProjectAction(project, 'assign_job'))
  assert(!service.canProjectAction({ ...project, workflowStatus: 'running' }, 'followup'))
  assert(!service.canProjectAction({ ...project, status: 'completed' }, 'followup'))
})

test('mobile submits project action through configured flow with actual record identity and revision', async () => {
  const service = projects(['followup'])
  const project = { id: 8, revision: 3, name: '招聘交付项目', status: 'active' }
  const response = await service.saveProjectAction(project, 'followup', { content: '进展', projectId: 999, revision: 0 })
  assert.equal(response.data.status, 'pendingApproval')
  assert.equal(service.calls.length, 1)
  assert.equal(service.calls[0][0], 'myProjects')
  assert.equal(service.calls[0][1], 'followup')
  assert.equal(service.calls[0][2].projectId, 8)
  assert.equal(service.calls[0][2].revision, 3)
  await assert.rejects(service.saveProjectAction(project, 'assign_job', {}), /没有此项目的操作权限/)
  assert.equal(service.calls.length, 1)
})
