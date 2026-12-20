import Vue from 'vue'
import App from './App'
import { go, toast } from './services/runtime'
Vue.config.productionTip = false
Vue.prototype.$go = go
Vue.prototype.$toast = toast
App.mpType = 'app'
new Vue({ ...App }).$mount()
