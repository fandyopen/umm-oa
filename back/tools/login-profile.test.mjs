import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import compiler from 'vue-template-compiler'
import Vue from 'vue'

const read = file => fs.readFileSync(new URL('../../' + file, import.meta.url), 'utf8')
const component = (file, dependencies) => new Function(...Object.keys(dependencies), compiler.parseComponent(read(file)).script.content.replace(/^import .*$/gm, '').replace('export default', 'return'))(...Object.values(dependencies))

test('permission errors keep the server explanation, with a fallback for missing messages', async () => {
  let responseHandler
  const instance = { interceptors: { request: { use() {} }, response: { use(handler) { responseHandler = handler } } } }
  const source = read('src/utils/axios/request.js').replace(/^import .*$/gm, '')
    .replace(/const notifyError = options => \{[\s\S]*?\n\}/, 'const notifyError = () => {}')
    .replace(/import.meta.env.VITE_APP_BASE_API/g, "'/api'").replace(/^export .*$/gm, '')
  new Function('axios', 'errorCode', source)({ create: () => instance }, { 403: '当前操作没有权限', default: '系统错误' })
  const message = '该账号尚未开通登录权限，请联系管理员开通'
  await assert.rejects(responseHandler({ config: { url: '/login' }, data: { code: 403, msg: message } }), error => error.message === message && error.code === 403)
  await assert.rejects(responseHandler({ config: { url: '/example' }, data: { code: 403 } }), { message: '当前操作没有权限' })
})

test('login form shows plain error text without the Error prefix', () => {
  const options = component('src/views/user/Login.vue', { VCode: {}, mapActions: () => ({}), mapGetters: () => ({}) })
  let shown = ''; let refreshed = 0
  const vm = { showError(message) { shown = message }, loginForm: { code: 'old' }, getCode() { refreshed++ } }
  const message = '该账号尚未开通登录权限，请联系管理员开通'
  options.methods.requestFailed.call(vm, new Error(message))
  assert.equal(shown, message); assert.equal(refreshed, 1); assert.equal(vm.loginForm.code, '')
})

test('the header renders the session department and job below the name without dangling separators', () => {
  const file = 'src/components/layouts/GlobalHeader/AvatarDropdown.vue'
  const options = component(file, { SettingDrawer: {}, mapGetters: () => ({}), mapState: () => ({}) })
  const template = compiler.parseComponent(read(file)).template.content
  assert.deepEqual(compiler.compile(template).errors, [])
  const { render } = compiler.compileToFunctions(template.match(/<span class="text">[\s\S]*?<\/span>\s*<\/span>/)[0])
  for (const [deptName, positionName, expected] of [
    [' 财务部 ', ' 会计 ', '（财务部-会计）'],
    ['财务部', '', '（财务部）'],
    [null, '会计', '（会计）'],
    [null, ' ', '']
  ]) {
    const vm = new Vue({
      data: { nickname: '李明', userInfo: { dept: deptName ? { deptName } : null, positionName } },
      computed: { departmentPosition: options.computed.departmentPosition }
    })
    const lines = render.call(vm).children.filter(node => node.tag === 'span')
    assert.equal(lines[0].children[0].text, '李明')
    assert.equal(lines[1]?.children[0].text || '', expected)
    assert.equal(lines[1]?.data.attrs.title || '', expected)
    vm.$destroy()
  }
})

test('personal settings templates compile', () => {
  for (const name of ['BaseSetting', 'Security', 'UpdatePassword', 'AvatarModal']) {
    const parsed = compiler.parseComponent(read(`src/views/user/account/settings/${name}.vue`))
    assert.deepEqual(compiler.compile(parsed.template.content).errors, [], name)
  }
})

test('profile saves only editable fields and updates the displayed identity', async () => {
  const calls = []; const commits = []
  const options = component('src/views/user/account/settings/BaseSetting.vue', {
    AvatarModal: {}, defaultAvatar: '', mapGetters: () => ({}), getUserProfile: async () => ({ data: { userId: 4, userName: 'account', nickName: '李明', email: 'real@example.com', sex: '2' } }),
    updateUserProfile: async data => { calls.push(data); return { data } }
  })
  const vm = { ...options.data(), ...options.methods, $refs: { form: { validate: async () => true } }, $store: { commit: (...args) => commits.push(args) }, $message: { success() {} } }
  await vm.submit(); assert.equal(calls.length, 0)
  await vm.getUser(); assert.equal(vm.user.email, 'real@example.com'); assert.equal(vm.user.sex, '2')
  vm.user.roleIds = [1]; vm.user.loginEnabled = 1; vm.user.nickName = '王芳'
  await vm.submit()
  assert.deepEqual(calls, [{ nickName: '王芳', phonenumber: '', email: 'real@example.com', sex: '2' }])
  assert.deepEqual(commits, [['SET_NAME', '王芳'], ['SET_SEX', '2']]); assert.equal(vm.saving, false)
})

test('a failed profile load cannot overwrite real account data', async () => {
  let saved = false
  const options = component('src/views/user/account/settings/BaseSetting.vue', {
    AvatarModal: {}, defaultAvatar: '', mapGetters: () => ({}), getUserProfile: async () => { throw new Error('failed') }, updateUserProfile: async () => { saved = true }
  })
  const vm = { ...options.data(), ...options.methods }
  await vm.getUser(); await vm.submit()
  assert.equal(vm.loaded, false); assert.equal(vm.loading, false); assert.equal(saved, false)
})

test('profile prevents repeated saves while validation is pending', async () => {
  let finish; let validations = 0; let saved = 0
  const options = component('src/views/user/account/settings/BaseSetting.vue', {
    AvatarModal: {}, defaultAvatar: '', mapGetters: () => ({}), getUserProfile() {}, updateUserProfile: async data => { saved++; return { data } }
  })
  const vm = { ...options.data(), ...options.methods, loaded: true, $refs: { form: { validate() { validations++; return new Promise(resolve => { finish = resolve }) } } }, $store: { commit() {} }, $message: { success() {} } }
  const pending = vm.submit(); await vm.submit()
  assert.equal(validations, 1); assert.equal(saved, 0)
  finish(); await pending
  assert.equal(saved, 1); assert.equal(vm.saving, false)
})

test('password changes send secrets in the request body', () => {
  let request
  const source = read('src/api/system/user.js').replace(/^import .*$/gm, '').replace(/export /g, '')
  const update = new Function('request', source + ';return updateUserPwd')(options => { request = options })
  update('old-pass', 'new-pass')
  assert.deepEqual(request.data, { oldPassword: 'old-pass', newPassword: 'new-pass' })
  assert.equal(request.params, undefined)
})
