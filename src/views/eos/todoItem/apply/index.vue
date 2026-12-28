<template>
  <page-header-wrapper :breadcrumb="$store.getters.breadcrumb">
    <a-card :bordered="false" class="center">
      <div class="heading">
        <div><h2>发起申请</h2><p>选择申请填写资料，提交后可在「我的发起」跟进进度。</p></div>
        <div class="actions">
          <a-input-search v-model.trim="keyword" allow-clear placeholder="搜索申请名称或用途" />
          <a-button icon="history" @click="history">我的发起</a-button>
        </div>
      </div>
      <a-spin :spinning="loading">
        <a-alert v-if="error" type="error" show-icon :message="error"><a-button slot="description" size="small" @click="load">重新加载</a-button></a-alert>
        <template v-else>
          <section v-if="favorites.length && !keyword" class="frequent">
            <h3><a-icon type="star" theme="filled" /> 我的常用</h3>
            <div class="shortcuts">
              <a-button v-for="item in favorites" :key="item.key" :icon="icon(item)" @click="open(item)">{{ item.flowName }}</a-button>
            </div>
          </section>
          <a-tabs v-if="rows.length" v-model="category">
            <a-tab-pane key="*" tab="全部" />
            <a-tab-pane v-for="name in categories" :key="'category:' + name" :tab="name" />
          </a-tabs>
          <section v-for="group in groups" :key="group.name" class="group">
            <h3>{{ group.name }} <small>{{ group.rows.length }}</small></h3>
            <div class="grid">
              <div v-for="item in group.rows" :key="item.key" class="entry">
                <button type="button" class="open" @click="open(item)">
                  <span class="symbol" :class="'tone-' + (categories.indexOf(group.name) % 4)"><a-icon :type="icon(item)" /></span>
                  <span class="summary"><b>{{ item.flowName }}</b><span>{{ item.description || item.actionName }}</span></span>
                </button>
                <a-tooltip :title="item.favorite ? '取消常用' : '加入常用'">
                  <a-button type="link" class="star" :class="{ selected: item.favorite }" :aria-label="item.favorite ? '取消常用' : '加入常用'" :loading="saving === item.key" @click="favorite(item)">
                    <a-icon type="star" :theme="item.favorite ? 'filled' : 'outlined'" />
                  </a-button>
                </a-tooltip>
              </div>
            </div>
          </section>
          <a-empty v-if="!loading && !groups.length" class="empty" :description="rows.length ? '未找到匹配的申请' : '暂无可发起的申请'">
            <a-button v-if="rows.length" @click="keyword = ''; category = '*'">清除筛选</a-button>
            <template v-else>
              <p v-if="workflowRoute" class="empty-help">待配置的流程不会显示在这里。请到「审批流程 → 基础设置」检查「开启流程」「展示在发起申请」和可见范围。</p>
              <p v-else class="empty-help">请联系管理员确认流程已开启，并且对你的部门可见。</p>
              <a-space>
                <a-button v-if="workflowRoute" type="primary" icon="setting" @click="$router.push({ name: workflowRoute })">前往审批流程</a-button>
                <a-button icon="reload" @click="load">刷新</a-button>
              </a-space>
            </template>
          </a-empty>
        </template>
      </a-spin>
      <application-form v-if="current" :entry="current" :applicant="applicant" :department="department" @close="current = null" @submitted="submitted" />
    </a-card>
  </page-header-wrapper>
</template>

<script>
import { getApplicationCenter, setApplicationFavorite } from '/src/api/system/workflow.js'
import ApplicationForm from './ApplicationForm.vue'

const icons = { seal: 'form', purchase: 'shopping-cart', offer_salary: 'account-book', offer_issue: 'mail', regular: 'user-add', training: 'read', expense: 'wallet', advance: 'pay-circle', sign: 'file-done' }
export default {
  name: 'ApplicationCenter',
  components: { ApplicationForm },
  data: () => ({ rows: [], loading: false, saving: '', error: '', category: '*', keyword: '', current: null, applicant: '', department: '' }),
  computed: {
    workflowRoute() {
      const route = this.$router.getRoutes().find(item => Number(item.meta?.moduleId) === 340773 || item.name === 'WorkflowManage')
      return route?.name || ''
    },
    categories() { return [...new Set(this.rows.map(row => row.category))] },
    favorites() { return this.rows.filter(row => row.favorite) },
    groups() {
      const word = this.keyword.toLowerCase()
      return this.categories.filter(name => this.category === '*' || this.category === 'category:' + name)
        .map(name => ({ name, rows: this.rows.filter(row => row.category === name && [row.flowName, row.description, row.actionName, name].join(' ').toLowerCase().includes(word)) }))
        .filter(group => group.rows.length)
    }
  },
  created() { this.load() },
  activated() { this.load() },
  methods: {
    icon(row) { return icons[row.actionCode] || 'file-text' },
    history() { this.$router.push('/todoItem/my-process-start') },
    async load() {
      if (this.loading) return
      this.loading = true
      this.error = ''
      try {
        const { data } = await getApplicationCenter()
        this.rows = data.rows
        this.applicant = data.applicant
        this.department = data.department
        if (!this.categories.some(name => this.category === 'category:' + name)) this.category = '*'
      } catch (error) { this.error = error.message || '申请列表加载失败' }
      finally { this.loading = false }
    },
    async favorite(row) {
      if (this.saving) return
      this.saving = row.key
      try {
        await setApplicationFavorite({ key: row.key, selected: !row.favorite })
        row.favorite = !row.favorite
      } finally { this.saving = '' }
    },
    open(row) {
      if (row.kind !== 'module') { this.current = row; return }
      const target = { name: row.routeName }
      if (!this.$router.resolve(target).route.matched.length) return this.$message.warning('未找到业务入口，请刷新并确认访问权限')
      this.$message.info('请在业务页选择对应记录，点击「' + row.actionName + '」发起')
      this.$router.push(target)
    },
    submitted() { this.current = null; this.load() }
  }
}
</script>

<style lang="less" scoped>
.center { min-height: 520px; color: #29394c; }
.heading, .actions, .shortcuts, .entry, .open { display: flex; align-items: center; gap: 12px; }
.heading { justify-content: space-between; flex-wrap: wrap; margin-bottom: 22px; }
.heading h2 { font-size: 20px; margin: 0 0 6px; }
.heading p { margin: 0; color: #778498; }
.actions { width: 100%; max-width: 410px; }
h3 { margin: 0 0 14px; font-size: 16px; font-weight: 600; }
h3 small { color: #7c8b9d; font-weight: 400; margin-left: 6px; }
.frequent { padding: 18px 20px; background: #f6f9fc; border-radius: 8px; margin-bottom: 20px; }
.frequent h3 i, .star.selected { color: #efa51b; }
.shortcuts { flex-wrap: wrap; }
.group { margin: 20px 0 26px; }
.grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px 20px; }
.entry { padding-right: 14px; border: 1px solid #e7edf2; border-radius: 8px; transition: background .15s, border-color .15s; }
.entry:hover, .entry:focus-within { border-color: #6fcac2; background: #f8fdfc; }
.open { background: none; border: 0; cursor: pointer; padding: 18px; text-align: left; flex: 1; min-width: 0; }
.symbol { width: 44px; height: 44px; border-radius: 12px; flex: none; display: grid; place-items: center; font-size: 21px; }
.tone-0 { color: #008c81; background: #e2f7f3; }
.tone-1 { color: #3974cc; background: #eaf2ff; }
.tone-2 { color: #bd781c; background: #fff4df; }
.tone-3 { color: #7754bf; background: #f3edff; }
.summary { min-width: 0; overflow-wrap: anywhere; }
.summary b { display: block; font-size: 15px; margin-bottom: 4px; font-weight: 500; color: #27384d; }
.summary span { color: #738093; font-size: 13px; line-height: 1.6; }
.star { color: #a1adbc; font-size: 17px; }
.empty { margin: 76px 0; }
.empty-help { max-width: 520px; margin: 0 auto 18px; line-height: 1.8; color: #677889; }
@media (max-width: 920px) { .grid { grid-template-columns: minmax(0,1fr); } }
</style>
