import Vue from 'vue'
import App from './App'
import PendingWorkflow from './components/pending-workflow/pending-workflow.vue'
Vue.component('pending-workflow', PendingWorkflow)
import { go, toast } from './services/runtime'
Vue.config.productionTip = false
Vue.prototype.$go = go
Vue.prototype.$toast = toast
App.mpType = 'app'
new Vue({ ...App }).$mount()
