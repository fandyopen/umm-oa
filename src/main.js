import Vue from 'vue'
import { runAction } from './utils/actionPending.js'
import './assets/style/actionPending.css'
import './assets/style/tailwind.css'
import App from './App.vue'
import router from './router/index.js'
import store from './store/index.js'
import i18n from './locales/index.js'
import bootstrap from './plugins/global/bootstrap.js'
import { loadApplicationRuntime } from './plugins/runtime/application.js'
import storage from 'store'
import { ACCESS_TOKEN } from './store/mutation-types.js'

Vue.config.productionTip = false
Vue.prototype.$runAction = runAction

async function startApplication() {
  const isLoginPage = /\/user\/login(?:\/|$)/.test(window.location.pathname)
  const hasSessionToken = Boolean(storage.get(ACCESS_TOKEN))
  if (!isLoginPage && hasSessionToken) {
    await loadApplicationRuntime()
  }

  await import('./router/permission.js')

  new Vue({
    router,
    store,
    i18n,
    created: bootstrap,
    render: h => h(App)
  }).$mount('#app')
}

startApplication()
