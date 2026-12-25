import test from 'node:test'
import assert from 'node:assert/strict'
import { deliveryCompatibilityRoutes } from '../src/utils/deliveryNavigation.js'
import { changePermissionSelection, permissionTreeState } from '../src/utils/modulePermissionTree.js'

test('a space-only grant supplies its hidden route without creating overview routes', () => {
  const routes = deliveryCompatibilityRoutes([{ moduleId: 341800, path: '/delivery', children: [
    { moduleId: 341808, path: 'space-permissions', hidden: true }
  ] }])
  assert.deepEqual(routes.map(r => r.path), ['/delivery/projects/:id/space'])
  assert.equal(routes[0].hidden, true)
  assert.equal(routes[0].moduleId, 341808)
  assert.deepEqual(deliveryCompatibilityRoutes([]), [])
})

test('personal boards and genuine overview routes retain the same project space URL', () => {
  for (const moduleId of [341804, 341207, 341306, 341802]) {
    const routes = deliveryCompatibilityRoutes([{ moduleId, path: '/existing-entry' }])
    assert.equal(routes.filter(r => r.name === 'DeliveryProjectSpace').length, 1)
    assert.equal(routes[0].path, '/delivery/projects/:id/space')
    assert.equal(routes.some(r => r.path === '/delivery/overview'), moduleId === 341802)
  }
})

test('linked permission selection grants the space group without granting its overview sibling', () => {
  const tree = [{ id: 341800, children: [
    { id: 341802, children: [{ id: 'action:341802:view_projects' }] },
    { id: 341808, children: [{ id: 'action:341802:workforce' }] }
  ] }]
  const selected = changePermissionSelection(tree, [], 'action:341802:workforce', true, true)
  assert.ok(selected.includes(341808))
  assert.ok(!selected.includes(341802))
  assert.ok(!selected.includes('action:341802:view_projects'))
  assert.deepEqual(permissionTreeState(tree, selected).checked, selected)
})
