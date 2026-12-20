const fs=require('node:fs'),path=require('node:path'),test=require('node:test'),assert=require('node:assert/strict')
const compiler=require('vue-template-compiler')
const helper=fs.readFileSync(path.join(__dirname,'../src/services/navigationLayout.js'),'utf8')
const layout=new Function(helper.replace(/export /g,'')+'\nreturn {miniProgramNavigationLayout,readNavigationLayout}')()
const shell=compiler.parseComponent(fs.readFileSync(path.join(__dirname,'../src/components/app-shell/app-shell.vue'),'utf8'))

test('notched iPhones reserve the actual status bar and keep the custom navigation left of the WeChat capsule',()=>{
 const menu={left:296,top:51,height:32}
 const result=layout.miniProgramNavigationLayout({windowWidth:393,statusBarHeight:47},menu)
 assert.equal(result.statusBarHeight,47);assert(result.barHeight>=44)
 assert(393-result.rightInset<=menu.left-12)
 assert(result.statusBarHeight+result.barHeight>=menu.top+menu.height)
})
test('Android and full-screen layouts use device dimensions rather than a fixed iPhone offset',()=>{
 const android=layout.miniProgramNavigationLayout({windowWidth:360,statusBarHeight:24},{left:263,top:28,height:32})
 assert.equal(android.statusBarHeight,24);assert.equal(android.barHeight,44)
 const full=layout.miniProgramNavigationLayout({windowWidth:800,statusBarHeight:0},{left:700,top:8,height:32})
 assert.equal(full.statusBarHeight,0);assert.equal(full.barHeight,48)
})
test('missing or failing platform APIs keep a usable navigation row and still reserve the capsule',()=>{
 const fallback=layout.readNavigationLayout({getWindowInfo(){throw Error('old base library')},getSystemInfoSync:()=>({windowWidth:375,statusBarHeight:20}),getMenuButtonBoundingClientRect:()=>({})})
 assert.deepEqual(fallback,{statusBarHeight:20,barHeight:48,rightInset:104})
 for(const menu of [{},{left:280,height:32},{left:0,height:0,top:0}])for(const value of Object.values(layout.miniProgramNavigationLayout({},menu)))assert(Number.isFinite(value)&&value>=0)
})
test('new window APIs avoid the deprecated system API and resize updates the shell geometry',()=>{
 let width=393,resize
 const api={getWindowInfo:()=>({windowWidth:width,statusBarHeight:47}),getSystemInfoSync(){assert.fail('new API already provides the required dimensions')},getMenuButtonBoundingClientRect:()=>({left:width-97,top:51,height:32}),onWindowResize:callback=>resize=callback,offWindowResize:callback=>assert.equal(callback,resize)}
 const options=new Function('state','readNavigationLayout','uni',shell.script.content.replace(/^import .*$/gm,'').replace('export default','return'))({},layout.readNavigationLayout,api)
 const vm=options.data();vm.updateNavigationLayout=options.methods.updateNavigationLayout.bind(vm)
 options.mounted.call(vm);width=844;resize();assert.equal(vm.navigation.rightInset,109)
 assert.equal(options.computed.topStyle.call(vm).paddingTop,'47px');options.beforeDestroy.call(vm)
 assert.deepEqual(compiler.compile(shell.template.content).errors,[])
})
test('the shared return control preserves both the page-stack return and a direct-link home fallback',()=>{
 const calls=[],api={navigateBack:()=>calls.push('back'),reLaunch:route=>calls.push(route.url)}
 let pages=[{},{}]
 const options=new Function('state','readNavigationLayout','uni','getCurrentPages',shell.script.content.replace(/^import .*$/gm,'').replace('export default','return'))({},()=>null,api,()=>pages)
 options.methods.backPage();pages=[{}];options.methods.backPage()
 assert.deepEqual(calls,['back','/pages/home/index'])
})
