<template>
  <div class="library">
    <header>
      <div>
        <h2>资料库</h2>
        <span>公司统一资料 · 按目录查阅和下载 · 单个文件最大 50MB</span>
      </div>
      <a-space
        ><a-button v-if="can('categories')" icon="folder-add" @click="editCategory()">管理目录</a-button><a-button v-if="can('upload')" type="primary" icon="upload" @click="openUpload()">上传资料</a-button
        ><a-button :loading="loading" icon="reload" @click="load"
      /></a-space>
    </header>
    <div class="library-body">
      <aside>
        <h3>目录</h3>
        <a-input-search v-model="categorySearch" placeholder="搜索目录" allow-clear class="category-search" />
        <div class="all" :class="{ active: !selected }" @click="selected = 0">
          全部资料 <span>{{ files.length }}</span>
        </div>
        <a-tree :tree-data="tree" :selected-keys="selected ? [String(selected)] : []" :expanded-keys="expanded" @expand="expanded = $event" @select="select"
          ><template slot="category" slot-scope="node"
            ><span class="category-name">{{ node.name }}</span
            ><small>{{ count(node.id) }}</small></template
          ></a-tree
        >
        <div v-if="selected && can('categories')" class="directory-actions">
          <a @click="editCategory(currentCategory)">修改目录</a><a @click="editCategory(null, selected)">新增子目录</a><a-popconfirm title="确认删除这个空目录？" @confirm="removeCategory"><a>删除目录</a></a-popconfirm>
        </div>
      </aside>
      <main ref="filePanel">
        <div class="list-heading">
          <strong
            >{{ currentCategory?.name || '全部资料' }} <small>{{ filtered.length }} 个文件</small></strong
          ><a-input-search v-model="search" allow-clear placeholder="搜索文件名或备注" style="width: 260px" />
        </div>
        <section v-for="group in groups" :key="group.id">
          <div class="group-heading">
            <strong>{{ group.name }}</strong
            ><a v-if="can('upload')" @click="openUpload(group.id)"><a-icon type="plus" /> 上传</a>
          </div>
          <a-table :data-source="group.files" :columns="columns" row-key="id" :loading="loading" size="small" :pagination="{ pageSize: 15, hideOnSinglePage: true }" :scroll="tableWidth ? { x: tableWidth } : undefined"
            ><template slot="index" slot-scope="_, r, i">{{ i + 1 }}</template
            ><template slot="name" slot-scope="_, r"
              ><a v-if="can('download')" @click="preview(r)">{{ r.originalName }}</a
              ><span v-else>{{ r.originalName }}</span></template
            ><template slot="type" slot-scope="_, r"
              ><a-tag color="blue">{{ fileType(r) }}</a-tag></template
            ><template slot="size" slot-scope="v">{{ size(v) }}</template
            ><template slot="time" slot-scope="v">{{
              String(v || '')
                .replace('T', ' ')
                .slice(0, 19)
            }}</template
            ><template slot="remark" slot-scope="v"
              ><a-tooltip :title="v">{{ v || '—' }}</a-tooltip></template
            ><template slot="actions" slot-scope="_, r"
              ><a-space size="small"
                ><a v-if="can('download')" @click="preview(r)">预览</a><a v-if="can('download')" @click="download(r)">下载</a
                ><a
                  v-if="can('edit')"
                  @click="
                    update = r
                    openUpload(r.categoryId)
                  "
                  >更新</a
                ><a v-if="can('edit')" @click="metadata = clone(r)">备注／分类</a><a-popconfirm v-if="can('remove')" title="确认删除这份资料？" @confirm="remove(r)"><a class="danger">删除</a></a-popconfirm></a-space
              ></template
            ></a-table
          >
        </section>
        <a-empty v-if="!loading && !groups.length" description="当前目录暂无资料" />
      </main>
    </div>
    <a-modal
      :visible="uploadVisible"
      :title="update ? '更新资料文件' : '上传资料'"
      :footer="null"
      @cancel="
        uploadVisible = false
        update = null
      "
      ><a-form-model layout="vertical"
        ><a-form-model-item label="目录"><a-tree-select v-model="uploadCategory" :tree-data="plainTree" tree-default-expand-all style="width: 100%" placeholder="选择资料目录" /></a-form-model-item
        ><a-form-model-item label="备注说明"><a-textarea v-model="uploadRemark" :max-length="2000" :rows="3" /></a-form-model-item
        ><a-upload :before-upload="upload" :show-upload-list="false"
          ><a-button type="primary" :loading="uploading" icon="upload">{{ update ? '选择新文件并替换' : '选择文件并上传' }}</a-button></a-upload
        ></a-form-model
      ></a-modal
    >
    <a-modal :visible="!!metadata" title="修改备注与目录" :confirm-loading="uploading" @cancel="metadata = null" @ok="saveMetadata"
      ><template v-if="metadata"
        ><a-tree-select v-model="metadata.categoryId" :tree-data="plainTree" tree-default-expand-all style="width: 100%" /><a-textarea v-model="metadata.remark" :rows="3" :max-length="2000" class="remark-input" /></template
    ></a-modal>
    <a-modal :visible="!!categoryForm" :title="categoryForm?.id ? '修改目录' : '新增目录'" @cancel="categoryForm = null" @ok="saveCategory"
      ><a-form-model v-if="categoryForm" layout="vertical"
        ><a-form-model-item label="目录名称" required><a-input v-model="categoryForm.name" :max-length="100" /></a-form-model-item
        ><a-form-model-item label="上级目录"><a-tree-select v-model="categoryForm.parentId" :tree-data="plainTree" allow-clear tree-default-expand-all style="width: 100%" placeholder="留空为一级目录" /></a-form-model-item
        ><a-form-model-item label="排序"><a-input-number v-model="categoryForm.sortNo" :min="0" /></a-form-model-item></a-form-model
    ></a-modal>
    <a-modal :visible="!!previewing" :title="previewing?.originalName" width="min(1100px,96vw)" :footer="null" @cancel="closePreview"
      ><a-spin :spinning="previewLoading"
        ><iframe v-if="previewUrl && previewType === 'pdf'" :src="previewUrl" class="preview-frame" /><img v-else-if="previewUrl && previewType === 'image'" :src="previewUrl" class="preview-image" />
        <pre v-else-if="previewText" class="preview-text">{{ previewText }}</pre>
        <template v-else-if="sheets.length"
          ><a-tabs v-model="sheet"
            ><a-tab-pane v-for="name in sheets" :key="name" :tab="name"
              ><div class="sheet-wrap">
                <table>
                  <tbody>
                    <tr v-for="(row, i) in sheetRows[name]" :key="i">
                      <td v-for="(cell, j) in row" :key="j">{{ cell }}</td>
                    </tr>
                  </tbody>
                </table>
              </div></a-tab-pane
            ></a-tabs
          >
          <p>最多预览每张表前200行、30列，完整内容请下载。</p></template
        ><a-empty v-else-if="!previewLoading" description="此格式请下载后查看"><a-button type="primary" @click="download(previewing)">下载文件</a-button></a-empty></a-spin
      ></a-modal
    >
  </div>
</template>
<script>
import request from '/src/utils/axios/request.js'
import { saveAs } from 'file-saver'
import * as XLSX from 'xlsx'
import { withModuleContexts } from '/src/utils/moduleContext.js'
export default {
  name: 'DocsSharedFiles',
  mixins: [withModuleContexts({ sharedFiles: { component: 'docs/pages/SharedFiles', label: '公司资料库' } })],
  data: () => ({
    loading: false,
    uploading: false,
    files: [],
    categories: [],
    selected: 0,
    expanded: [],
    search: '',
    categorySearch: '',
    uploadVisible: false,
    uploadCategory: undefined,
    uploadRemark: '',
    update: null,
    metadata: null,
    categoryForm: null,
    previewing: null,
    previewLoading: false,
    previewUrl: '',
    previewType: '',
    previewText: '',
    sheets: [],
    sheet: '',
    sheetRows: {},
    width: 0,
    columns: [
      { title: '序号', key: 'index', width: 62, scopedSlots: { customRender: 'index' } },
      { title: '文件名', key: 'name', scopedSlots: { customRender: 'name' } },
      { title: '类型', key: 'type', width: 80, scopedSlots: { customRender: 'type' } },
      { title: '大小', dataIndex: 'fileSize', width: 95, scopedSlots: { customRender: 'size' } },
      { title: '更新时间', dataIndex: 'updateTime', width: 170, scopedSlots: { customRender: 'time' } },
      { title: '更新人', dataIndex: 'updaterName', width: 100 },
      { title: '操作', key: 'actions', width: 270, scopedSlots: { customRender: 'actions' } },
      { title: '备注说明', dataIndex: 'remark', ellipsis: true, scopedSlots: { customRender: 'remark' } }
    ]
  }),
  computed: {
    currentCategory() {
      return this.categories.find(c => c.id === this.selected)
    },
    plainTree() {
      const build = parent => this.categories.filter(c => Number(c.parentId || 0) === parent).map(c => ({ key: String(c.id), value: c.id, title: c.name, children: build(c.id) }))
      return build(0)
    },
    tree() {
      const match = this.categorySearch.trim()
      const build = parent =>
        this.categories
          .filter(c => Number(c.parentId || 0) === parent)
          .map(c => {
            const children = build(c.id)
            return { key: String(c.id), id: c.id, name: c.name, scopedSlots: { title: 'category' }, children, match: !match || c.name.includes(match) || children.length > 0 }
          })
          .filter(c => c.match)
      return build(0)
    },
    filtered() {
      const ids = this.descendants(this.selected),
        q = this.search.trim().toLowerCase()
      return this.files.filter(
        f =>
          (!this.selected || ids.has(f.categoryId)) &&
          (!q ||
            [f.originalName, f.remark].some(v =>
              String(v || '')
                .toLowerCase()
                .includes(q)
            ))
      )
    },
    groups() {
      const groups = new Map()
      if (this.selected) {
        for (const c of this.categories.filter(c => Number(c.parentId) === this.selected)) groups.set(c.id, { id: c.id, name: c.name, files: [] })
      }
      for (const f of this.filtered) {
        let id = f.categoryId,
          name = this.categories.find(c => c.id === id)?.name || '未分类资料'
        if (this.selected) {
          let parent = this.categories.find(c => c.id === id)
          while (parent && Number(parent.parentId) !== this.selected && parent.id !== this.selected) {
            const next = this.categories.find(c => c.id === parent.parentId)
            if (!next) break
            parent = next
          }
          if (parent && parent.id !== this.selected) {
            id = parent.id
            name = parent.name
          }
        }
        if (!groups.has(id)) groups.set(id, { id, name, files: [] })
        groups.get(id).files.push(f)
      }
      return [...groups.values()].sort((a, b) => (this.categories.find(c => c.id === a.id)?.sortNo || 0) - (this.categories.find(c => c.id === b.id)?.sortNo || 0))
    },
    tableWidth() {
      return this.width > 0 && this.width < 1120 ? 1120 : 0
    }
  },
  mounted() {
    this.load()
    this.resize()
    this.panelObserver = new ResizeObserver(this.resize)
    this.panelObserver.observe(this.$refs.filePanel)
  },
  beforeDestroy() {
    this.closePreview()
    this.panelObserver?.disconnect()
  },
  methods: {
    can(action) {
      return this.showModuleAction('sharedFiles', action)
    },
    clone(v) {
      return JSON.parse(JSON.stringify(v))
    },
    resize() {
      this.width = Math.max(0, (this.$refs.filePanel?.clientWidth || 0) - 32)
    },
    descendants(id) {
      const set = new Set([Number(id)])
      let previous = -1
      while (previous !== set.size) {
        previous = set.size
        for (const c of this.categories) if (set.has(Number(c.parentId))) set.add(c.id)
      }
      return set
    },
    count(id) {
      const ids = this.descendants(id)
      return this.files.filter(f => ids.has(f.categoryId)).length
    },
    select(keys) {
      this.selected = Number(keys[0] || 0)
      this.search = ''
    },
    async load() {
      this.loading = true
      try {
        const [files, categories] = await Promise.all([request({ url: '/system/shared-files' }), request({ url: '/system/shared-files/categories' })])
        this.files = files.data || []
        this.categories = categories.data || []
        if (this.selected && !this.categories.some(c => c.id === this.selected)) this.selected = 0
        if (!this.expanded.length) this.expanded = this.categories.map(c => String(c.id))
      } finally {
        this.loading = false
      }
    },
    fileType(row) {
      const ext = row.originalName?.split('.').pop().toLowerCase()
      return { doc: 'Word', docx: 'Word', xls: 'Excel', xlsx: 'Excel', ppt: 'PPT', pptx: 'PPT', pdf: 'PDF', png: '图片', jpg: '图片', jpeg: '图片', gif: '图片' }[ext] || ext?.toUpperCase() || '文件'
    },
    size(n) {
      return n >= 1048576 ? (n / 1048576).toFixed(2) + ' MB' : (n / 1024).toFixed(1) + ' KB'
    },
    openUpload(category) {
      this.uploadCategory = category || this.selected || this.categories.find(c => c.categoryKey === 'uncategorized')?.id
      this.uploadRemark = this.update?.remark || ''
      this.uploadVisible = true
    },
    async upload(file) {
      if (this.uploading) return false
      if (file.size > 50 * 1024 * 1024) {
        this.$message.warning('文件不能超过50MB')
        return false
      }
      this.uploading = true
      try {
        const data = new FormData()
        data.append('file', file)
        if (this.uploadCategory) data.append('categoryId', this.uploadCategory)
        data.append('remark', this.uploadRemark)
        await request({ url: '/system/shared-files' + (this.update ? '/' + this.update.id + '/replace' : ''), method: 'post', data })
        this.uploadVisible = false
        this.update = null
        await this.load()
        this.$message.success('资料已保存')
      } finally {
        this.uploading = false
      }
      return false
    },
    async download(row) {
      const blob = await request({ url: '/system/shared-files/' + row.id + '/download', responseType: 'blob' })
      saveAs(blob, row.originalName)
    },
    async remove(row) {
      await request({ url: '/system/shared-files/' + row.id, method: 'delete' })
      await this.load()
      this.$message.success('资料已删除')
    },
    async saveMetadata() {
      this.uploading = true
      try {
        await request({ url: '/system/shared-files/' + this.metadata.id + '/metadata', method: 'put', data: { categoryId: this.metadata.categoryId, remark: this.metadata.remark } })
        this.metadata = null
        await this.load()
      } finally {
        this.uploading = false
      }
    },
    editCategory(row, parent) {
      this.categoryForm = row ? this.clone(row) : { name: '', parentId: parent || undefined, sortNo: 0 }
    },
    async saveCategory() {
      if (!this.categoryForm.name.trim()) return this.$message.warning('请填写目录名称')
      await request({ url: '/system/shared-files/categories' + (this.categoryForm.id ? '/' + this.categoryForm.id : ''), method: this.categoryForm.id ? 'put' : 'post', data: this.categoryForm })
      this.categoryForm = null
      await this.load()
    },
    async removeCategory() {
      await request({ url: '/system/shared-files/categories/' + this.selected, method: 'delete' })
      this.selected = 0
      await this.load()
    },
    closePreview() {
      this.previewTicket = (this.previewTicket || 0) + 1
      if (this.previewUrl) URL.revokeObjectURL(this.previewUrl)
      this.previewUrl = ''
      this.previewing = null
      this.previewText = ''
      this.sheets = []
      this.sheetRows = {}
    },
    async preview(row) {
      if (!this.can('download')) return
      this.closePreview()
      this.previewing = row
      const ticket = this.previewTicket
      this.previewLoading = true
      try {
        const ext = row.originalName.split('.').pop().toLowerCase()
        if (ext === 'docx') {
          const result = await request({ url: '/system/shared-files/' + row.id + '/preview-text' })
          if (ticket === this.previewTicket) this.previewText = result.data.text
          return
        }
        if (!['pdf', 'png', 'jpg', 'jpeg', 'gif', 'webp', 'bmp', 'txt', 'csv', 'xlsx', 'xls'].includes(ext)) return
        const blob = await request({ url: '/system/shared-files/' + row.id + '/preview', responseType: 'blob' })
        if (ticket !== this.previewTicket) return
        if (['xlsx', 'xls', 'csv'].includes(ext)) {
          const book = XLSX.read(await blob.arrayBuffer(), { type: 'array', sheetRows: 200 })
          if (ticket !== this.previewTicket) return
          this.sheets = book.SheetNames
          this.sheet = this.sheets[0]
          this.sheetRows = Object.fromEntries(this.sheets.map(name => [name, XLSX.utils.sheet_to_json(book.Sheets[name], { header: 1, defval: '' }).map(row => row.slice(0, 30))]))
          return
        }
        if (ext === 'txt') {
          const value = await blob.text()
          if (ticket === this.previewTicket) this.previewText = value.slice(0, 500000)
          return
        }
        this.previewType = ext === 'pdf' ? 'pdf' : 'image'
        this.previewUrl = URL.createObjectURL(new Blob([blob], { type: ext === 'pdf' ? 'application/pdf' : 'image/' + (ext === 'jpg' ? 'jpeg' : ext) }))
      } finally {
        if (ticket === this.previewTicket) this.previewLoading = false
      }
    }
  }
}
</script>
<style scoped>
.library {
  background: #f3f8fa;
  padding: 18px;
  min-height: 80vh;
}
.library header {
  display: flex;
  justify-content: space-between;
  gap: 15px;
  align-items: center;
  padding: 18px;
  background: #fff;
  border: 1px solid #dfe9ef;
  border-radius: 10px;
}
.library header > div {
  display: flex;
  align-items: baseline;
  gap: 12px;
}
.library h2 {
  margin: 0;
  font-size: 20px;
}
.library header span,
small {
  color: #8094ad;
}
.library-body {
  display: grid;
  grid-template-columns: 240px minmax(0, 1fr);
  gap: 14px;
  margin-top: 14px;
}
.library aside,
.library main {
  background: #fff;
  border: 1px solid #dfe9ef;
  border-radius: 10px;
  padding: 16px;
  min-width: 0;
}
.library aside {
  max-height: calc(100vh - 230px);
  overflow: auto;
  position: sticky;
  top: 14px;
}
.all {
  cursor: pointer;
  padding: 9px 8px;
  font-weight: 600;
}
.all span {
  float: right;
  color: #8094ad;
}
.all.active {
  background: #e7f5f2;
  color: #08aa9b;
}
.category-search {
  margin-bottom: 12px;
}
.category-name {
  white-space: normal;
  overflow-wrap: anywhere;
}
.library aside small {
  margin-left: auto;
  padding-left: 8px;
}
.library aside /deep/ .ant-tree-node-content-wrapper {
  width: calc(100% - 24px);
}
.library aside /deep/ .ant-tree-title {
  display: inline-flex;
  width: 100%;
  align-items: baseline;
}
.library /deep/ .ant-table-tbody td {
  overflow-wrap: anywhere;
}
.directory-actions {
  display: flex;
  gap: 12px;
  flex-wrap: wrap;
  border-top: 1px solid #e8eef3;
  padding-top: 14px;
  margin-top: 18px;
}
.list-heading {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  align-items: center;
  margin-bottom: 15px;
}
.group-heading {
  background: #ecf3fb;
  color: #337ac0;
  display: flex;
  justify-content: space-between;
  padding: 8px 12px;
}
.library section {
  margin-bottom: 20px;
}
.danger {
  color: #e65745;
}
.remark-input {
  margin-top: 16px;
}
.preview-frame {
  width: 100%;
  height: 68vh;
  border: 0;
}
.preview-image {
  max-width: 100%;
  max-height: 70vh;
  display: block;
  margin: auto;
}
.preview-text {
  max-height: 68vh;
  overflow: auto;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.sheet-wrap {
  overflow: auto;
  max-height: 60vh;
}
.sheet-wrap td {
  border: 1px solid #dfe5ec;
  padding: 6px;
  min-width: 80px;
  max-width: 300px;
  overflow-wrap: anywhere;
}
@media (max-width: 900px) {
  .library-body {
    grid-template-columns: 190px minmax(0, 1fr);
  }
  .library header {
    align-items: flex-start;
    flex-wrap: wrap;
  }
  .library header > div {
    flex-wrap: wrap;
  }
}
@media (max-width: 600px) {
  .library-body {
    grid-template-columns: 1fr;
  }
  .library aside {
    position: static;
    max-height: 300px;
  }
  .list-heading {
    flex-wrap: wrap;
  }
}
</style>
