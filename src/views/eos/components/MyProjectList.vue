<template>
  <page-header-wrapper :breadcrumb="$store.getters.breadcrumb">
    <a-card :bordered="false" class="my-projects">
      <div class="heading"><div><h2>我的项目</h2><p>显示本人担任负责人、招聘顾问、协作人员或创建人所关联的项目，点击项目进入统一项目空间。</p></div><a-button icon="reload" :loading="loading" @click="load">刷新</a-button></div>
      <div class="filters">
        <a-input-search v-model="query.keyword" allow-clear placeholder="项目 / 客户 / 合同 / 负责人" @search="search" />
        <a-select v-model="query.status" @change="search"><a-select-option value="all">全部项目状态</a-select-option><a-select-option v-for="s in states" :key="s.value" :value="s.value">{{ s.label }}</a-select-option></a-select>
        <a-select v-model="query.myRole" allow-clear placeholder="我在项目中的职责" @change="search"><a-select-option v-for="r in roles" :key="r.code" :value="r.code">{{ r.label }}</a-select-option></a-select>
        <a-select v-model="query.recruitmentRequired" allow-clear placeholder="全部招聘服务" @change="search"><a-select-option value="1">需要招聘</a-select-option><a-select-option value="0">不需要招聘</a-select-option></a-select>
        <a-button @click="reset">重置</a-button>
      </div>
      <a-alert v-if="error" type="error" show-icon :message="error" class="notice" />
      <div class="table-wrap"><a-table :columns="columns" :data-source="rows" :loading="loading" :pagination="pagination" row-key="id" @change="changePage">
        <template slot="actions" slot-scope="_,r"><a @click="open(r)">进入项目空间<a-icon type="right" /></a></template>
      </a-table></div>
      <p class="note">默认显示履约中的项目，暂停、草稿、结案和取消记录可通过状态筛选查看。同一项目兼任多个职责时只显示一行；工资、收支和修改操作按原权限开放。</p>
    </a-card>
  </page-header-wrapper>
</template>
<script>
import { deliveryRequest } from '/src/api/eos/delivery/index.js'
import ProjectListCell from '../delivery/components/ProjectListCell.vue'
import { projectListColumns } from '../delivery/projectList.js'
import { projectStatuses } from '/src/views/eos/delivery/shared.js'
import { myProjectRoles, projectSpaceLocation } from '/src/utils/projectPortfolio.js'
export default {
  name: 'MyProjectList',
  props: { area: { type: String, required: true } },
  data: () => ({ rows: [], total: 0, loading: false, error: '', requestVersion: 0, query: { status: 'active', pageNum: 1, pageSize: 20 }, states: projectStatuses, roles: myProjectRoles }),
  computed: {
    pagination() { return { current: this.query.pageNum, pageSize: this.query.pageSize, total: this.total, showSizeChanger: true, showTotal: total => `共 ${total} 个关联项目` } },
    columns() { return projectListColumns(this.$createElement, ProjectListCell, { personal: true, open: row => this.open(row) }) }
  },
  mounted() { this.load(); if (this.$route.query.projectId) this.open({id:this.$route.query.projectId}, this.$route.query.tab) },
  beforeDestroy() { this.requestVersion++ },
  methods: {
    async load() { const version = ++this.requestVersion; this.loading = true; this.error = ''; try { const response = await deliveryRequest('/my-projects', this.query); if (version === this.requestVersion) { this.rows = response.rows || []; this.total = response.total || 0 } } catch (error) { if (version === this.requestVersion) { this.rows = []; this.total = 0; this.error = error.message || '加载项目失败，请重试' } } finally { if (version === this.requestVersion) this.loading = false } },
    search() { this.query.pageNum = 1; this.load() },
    reset() { this.query = {status:'active',pageNum:1,pageSize:20}; this.load() },
    changePage(page) { this.query.pageNum = page.current; this.query.pageSize = page.pageSize; this.load() },
    open(row, tab = 'overview') { return this.$router.push(projectSpaceLocation(row.id, this.area, tab)).catch(error => { if (error.name !== 'NavigationDuplicated') this.$message.error(error.message) }) }
  }
}
</script>
<style scoped>
.my-projects{min-width:0}.heading{display:flex;justify-content:space-between;gap:16px;align-items:flex-start}.heading h2{margin:0 0 8px}.heading p,.note,small{color:var(--umm-text-secondary,#86909c);font-size:12px}.filters{display:flex;flex-wrap:wrap;gap:12px;margin:18px 0}.filters .ant-input-search{width:280px}.filters .ant-select{min-width:160px}.table-wrap{max-width:100%;overflow-x:auto}.table-wrap /deep/ table{min-width:1100px}.table-wrap /deep/ th,.table-wrap /deep/ td{white-space:normal;overflow-wrap:anywhere}small{display:block}.ant-tag{margin-top:4px;white-space:normal}.notice{margin-bottom:16px}.note{margin:16px 0 0}@media(max-width:767px){.filters>*{width:100%!important}.heading{gap:8px}}
</style>
