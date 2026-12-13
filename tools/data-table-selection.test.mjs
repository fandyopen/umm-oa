import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import vm from 'node:vm'
import Vue from 'vue'

const source = readFileSync(new URL('../src/views/system/dataTable/index.vue', import.meta.url), 'utf8')
const script = source.match(/<script>([\s\S]*?)<\/script>/)[1]
  .replace(/^import .*$/gm, '')
  .replace('export default', 'component =')

function createComponent() {
  const requests = []
  const context = {
    component: null, Empty: {},
    previewDataTableClearCascade: async (...args) => {
      requests.push(args)
      return { data: { canDelete: true, total: 2, tables: { oa_recruit_version: 2 }, blocked: [] } }
    }
  }
  vm.runInNewContext(script, context)
  const options = { ...context.component }
  delete options.created
  delete options.beforeDestroy
  return { instance: new Vue(options), requests }
}

const row = id => ({ key: { id }, version: 'version-' + id, relationColumn: 'job_id', values: { id, job_id: 4 }, maintenanceBlock: '' })

test('related rows use callable stable keys and support select all, deselect, and locked rows', () => {
  const { instance } = createComponent()
  const first = row(8), second = row(9), locked = { ...row(10), maintenanceBlock: 'locked' }
  instance.clearRelatedRows = [first, second, locked]
  assert.equal(typeof instance.clearRelatedKey, 'function')
  assert.equal(instance.clearRelatedKey(first), instance.clearRelatedKey({ ...first, version: 'updated' }))
  instance.clearRelatedRowSelection.onChange([instance.clearRelatedKey(first), instance.clearRelatedKey(second)])
  assert.deepEqual(Array.from(instance.clearRelatedSelectedRows, r => r.key.id), [8, 9])
  assert.equal(instance.clearRelatedRowSelection.getCheckboxProps(locked).props.disabled, true)
  instance.clearRelatedRowSelection.onChange([])
  assert.equal(instance.clearRelatedSelectedRows.length, 0)
  instance.$destroy()
})

test('batch preview sends all selected records and single preview uses the same path', async () => {
  const { instance, requests } = createComponent()
  instance.clearRelatedTable = 'oa_recruit_version'
  instance.clearRelatedSourceTable = 'oa_recruit_job'
  instance.clearRelatedSource = { filters: [{ field: 'id', op: 'eq', value: 4 }] }
  const first = row(8), second = row(9)
  await instance.openClearRelatedBatch([first, second])
  assert.equal(requests.length, 1)
  assert.equal(requests[0][0], 'oa_recruit_job')
  assert.equal(requests[0][1], 'oa_recruit_version')
  assert.deepEqual(Array.from(requests[0][2].records, r => r.key.id), [8, 9])
  assert.equal(instance.cascadeError, '')
  assert.equal(instance.cascadeCanDelete, true)
  assert.equal(instance.cascadeLoading, false)
  await instance.openClearRelatedDelete(first)
  assert.equal(requests.length, 2)
  assert.equal(requests[1][2].records.length, 1)
  assert.equal(instance.pendingRow.key.id, 8)
  instance.$destroy()
})
