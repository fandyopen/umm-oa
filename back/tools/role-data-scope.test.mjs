import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import { createRequire } from 'node:module'
const require = createRequire(import.meta.url)
const Vue = require('vue')
const compiler = require('vue-template-compiler')
const source = fs.readFileSync(new URL('../../src/components/RoleDataScope/index.vue', import.meta.url), 'utf8')
const parsed = compiler.parseComponent(source)
const options = new Function(parsed.script.content.replace('export default', 'return'))()

test('ordinary roles default to self and department selectors emit the stored scope codes', () => {
  assert.deepEqual(compiler.compile(parsed.template.content).errors, [])
  const vm = new Vue(options)
  assert.equal(vm.value, '5')
  assert.match(vm.hint, /默认仅查看本人/)
  const emitted = []
  vm.$on('input', value => emitted.push(value))
  for(const scope of ['3','4','1','5','invalid'])vm.change(scope)
  assert.deepEqual(emitted, ['3','4','1','5'])
  vm.$destroy()
})

test('super-admin explains unconditional access; legacy department scopes remain distinguishable', () => {
  const admin = new Vue({ ...options, propsData: { superAdmin: true, value: '5' } })
  assert.match(admin.hint, /最高权限，无需配置/)
  const department = new Vue({ ...options, propsData: { value: '4' } })
  assert.match(department.hint, /查看范围不会授予修改权限/)
  admin.$destroy()
  department.$destroy()
})
