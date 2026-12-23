const test = require('node:test')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const compiler = require('vue-template-compiler')
const transpileTemplate = require('vue-template-es2015-compiler')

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
    const result = compiler.compile(page.template.content)
    assert.deepEqual(result.errors, [])
    // Match the H5 render compiler: parsing with the current Node alone accepts unsupported optional chains.
    for (const render of [result.render, ...result.staticRenderFns]) {
      assert.doesNotThrow(() => transpileTemplate('function render(){' + render + '}'), name)
    }
  }
  const source = fs.readFileSync(path.join(__dirname, '../src/services/catalog.js'), 'utf8')
  const catalog = new Function(source.replace(/export /g, '') + '\nreturn catalog')()
  assert.equal(catalog.myProjects.component, 'eos/recruitment/myProjects/index')
  assert.equal(catalog.myProjects.page, 'projects')
  assert.equal(catalog.myProjects.detailPage, 'project')
  const listTemplate = compiler.parseComponent(fs.readFileSync(path.join(__dirname, '../src/pages/projects/index.vue'), 'utf8')).template.content
  const detailTemplate = compiler.parseComponent(fs.readFileSync(path.join(__dirname, '../src/pages/project/index.vue'), 'utf8')).template.content
  assert.doesNotMatch(listTemplate, /projectBuckets|最近跟进|statusInfo\(project\.status\)/)
  assert.doesNotMatch(detailTemplate, /登记跟进|formMode === 'followup'|statusInfo\(project\.status\)/)
})

test('mobile project action visibility focuses on acceptance and recruitment progress', () => {
  const service = projects(['accept', 'jobs', 'followup'])
  const project = { status: 'pending', canAccept: true, canManageJobs: true }
  assert(service.canProjectAction(project, 'accept'))
  assert(!service.canProjectAction(project, 'jobs'))
  assert(!service.canProjectAction({ ...project, canAccept: false }, 'accept'))
  assert(!service.canProjectAction({ ...project, canManageJobs: false }, 'jobs'))
  assert(!service.canProjectAction(project, 'unlink_job'))
  assert(!service.canProjectAction(project, 'assign_job'))
  assert(!service.canProjectAction(project, 'followup'))
  assert(!service.canProjectAction({ ...project, workflowStatus: 'running' }, 'accept'))
  assert(!service.canProjectAction({ ...project, status: 'completed' }, 'jobs'))
})

test('mobile cannot submit project followup even if an old permission remains', async () => {
  const service = projects(['followup'])
  const project = { id: 8, revision: 3, name: '招聘交付项目', status: 'active' }
  await assert.rejects(service.saveProjectAction(project, 'followup', { content: '进展' }), /没有此项目的操作权限/)
  assert.equal(service.calls.length, 0)
  await assert.rejects(service.saveProjectAction(project, 'assign_job', {}), /没有此项目的操作权限/)
  assert.equal(service.calls.length, 0)
})
