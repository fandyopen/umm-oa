<template>
  <docs-page>
    <section class="docs-page">
      <header class="docs-page-header">
        <div>
          <h2>模板与报表下载</h2>
          <p>集中下载当前系统使用的固定模板和业务报表格式。</p>
        </div>
        <a-button icon="reload" @click="load" :loading="loading">刷新</a-button>
      </header>
      <a-alert type="info" show-icon message="模板用于导入数据，报表用于查看或回传业务数据；下载内容会随当前系统版本更新。" class="tw-mb-4" />
      <a-tabs v-model="tab">
        <a-tab-pane key="templates" tab="模板"
          ><a-table row-key="key" size="small" :columns="columns" :data-source="templates" :pagination="false"
            ><template slot="kind" slot-scope="v"
              ><a-tag color="cyan">{{ v }}</a-tag></template
            ><template slot="action" slot-scope="_, row"><a-button type="link" icon="download" @click="download(row)">下载</a-button></template></a-table
          ></a-tab-pane
        >
        <a-tab-pane key="reports" tab="报表"
          ><a-table row-key="key" size="small" :columns="columns" :data-source="reports" :pagination="false"
            ><template slot="kind" slot-scope="v"
              ><a-tag color="blue">{{ v }}</a-tag></template
            ><template slot="action" slot-scope="_, row"><a-button type="link" icon="download" @click="download(row)">下载</a-button></template></a-table
          ></a-tab-pane
        >
      </a-tabs>
    </section>
  </docs-page>
</template>
<script>
import DocsPage from '../index.vue'
import { downloadFixedTemplate, getHrTemplateCatalog } from '/src/api/system/templates.js'
const reportType = type => /Report$|Summary$|payslip|departmentPayroll|paymentDetail|^payment$/.test(type)
export default {
  name: 'DocsTemplateLibrary',
  components: { DocsPage },
  data: () => ({
    loading: false,
    tab: 'templates',
    items: [],
    columns: [
      { title: '名称', dataIndex: 'name', width: 160 },
      { title: '类型', dataIndex: 'kind', scopedSlots: { customRender: 'kind' }, width: 100 },
      { title: '说明', dataIndex: 'note' },
      { title: '操作', key: 'action', scopedSlots: { customRender: 'action' }, width: 100 }
    ]
  }),
  computed: {
    templates() {
      return this.items.filter(item => item.kind === '模板')
    },
    reports() {
      return this.items.filter(item => item.kind === '报表')
    }
  },
  created() {
    this.load()
  },
  methods: {
    async load() {
      this.loading = true
      try {
        const hr = await getHrTemplateCatalog()
        const business = await fetch('/templates/business/catalog.json', { cache: 'no-store' }).then(response => response.json())
        const finance = await fetch('/templates/finance/catalog.json', { cache: 'no-store' }).then(response => response.json())
        const items = []
        Object.entries(hr.data.templates).forEach(([key, schema]) => items.push({ key, name: schema.name, note: schema.note || '', kind: reportType(key) ? '报表' : '模板', path: 'hr/' + key }))
        Object.entries(business.templates).forEach(([key, schema]) => items.push({ key: 'business-' + key, name: schema.name, note: schema.note || '', kind: '模板', path: 'business/' + key }))
        Object.entries(finance.templates).forEach(([key, schema]) => items.push({ key: 'finance-' + key, name: schema.name, note: schema.note || '', kind: '模板', path: 'finance/' + key }))
        this.items = items
      } catch (error) {
        this.$message.error(error.message || '模板目录加载失败')
      } finally {
        this.loading = false
      }
    },
    async download(row) {
      try {
        await downloadFixedTemplate(row.path, row.name)
      } catch (error) {
        this.$message.error(error.message || '下载失败')
      }
    }
  }
}
</script>
