import assert from 'node:assert/strict'
import test from 'node:test'
import { dictionaryOptions } from '../../src/utils/dictionaryOptions.js'

test('dictionary API names become visible labels while retaining stored codes', () => {
  const rows = [{ dictLabel: '互联网', dictValue: 'internet', dictCode: 23 }]
  assert.deepEqual(dictionaryOptions(rows), [{ ...rows[0], label: '互联网', value: 'internet' }])
  assert.equal(rows[0].label, undefined)
})

test('existing label/value, zero and empty values remain compatible', () => {
  assert.deepEqual(dictionaryOptions([{ label: '零', value: 0 }, { label: '空', value: '' }]), [{ label: '零', value: 0 }, { label: '空', value: '' }])
  assert.deepEqual(dictionaryOptions(null), [])
  assert.deepEqual(dictionaryOptions([{ dictLabel: '缺少编码' }]), [])
})
