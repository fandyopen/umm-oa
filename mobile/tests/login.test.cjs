const fs = require('node:fs')
const path = require('node:path')
const test = require('node:test')
const assert = require('node:assert/strict')
const compiler = require('vue-template-compiler')
const source = compiler.parseComponent(fs.readFileSync(path.join(__dirname,'../src/pages/login/index.vue'),'utf8'))
function create(request) {
  const options = new Function('AppShell','request','login',source.script.content.replace(/^import .*$/gm,'').replace('export default','return'))({},request,async()=>{})
  const page = options.data()
  for(const [key,method] of Object.entries(options.methods))page[key]=method.bind(page)
  return page
}
test('captcha images returned by the platform are shown even when captchaEnabled is omitted',async()=>{
  const page=create(async()=>({code:200,img:'base64-image',uuid:'new-id'}))
  page.form.code='previous-code';await page.loadCaptcha()
  assert.equal(page.captcha.enabled,true);assert.equal(page.captcha.image,'data:image/png;base64,base64-image');assert.equal(page.form.uuid,'new-id');assert.equal(page.form.code,'')
  assert.deepEqual(compiler.compile(source.template.content).errors,[])
})
test('explicitly disabled or absent captcha images do not produce a broken image',async()=>{
  const disabled=create(async()=>({captchaEnabled:false,img:'unused'}));await disabled.loadCaptcha();assert.equal(disabled.captcha.enabled,false)
  const absent=create(async()=>({code:200}));await absent.loadCaptcha();assert.equal(absent.captcha.enabled,false);assert.equal(absent.captcha.image,'')
})
test('a recovered captcha clears its own old network error but retains an unrelated login error',async()=>{
  let fail=true;const page=create(async()=>{if(fail)throw new Error('API proxy error');return {img:'image',uuid:'id'}})
  await page.loadCaptcha();assert.equal(page.error,'API proxy error');fail=false;await page.loadCaptcha();assert.equal(page.error,'')
  page.error='登录密码错误';await page.loadCaptcha();assert.equal(page.error,'登录密码错误')
})
