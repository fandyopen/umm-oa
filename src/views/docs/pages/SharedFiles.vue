<template>
  <docs-page>
    <section class="docs-page">
      <header class="docs-page-header"><div><h2>共享资料</h2><p>上传和下载团队共享的制度、说明和业务资料。</p></div><a-upload v-if="showModuleAction('sharedFiles', 'upload')" :show-upload-list="false" :before-upload="upload"><a-button type="primary" icon="upload" :loading="uploading">上传资料</a-button></a-upload></header>
      <a-alert type="info" show-icon message="单个文件最大 50MB。资料仅对已授权的共享资料页面成员可见。" class="tw-mb-4" />
      <a-table row-key="id" size="small" :loading="loading" :columns="columns" :data-source="files" :pagination="{ pageSize: 15 }"><template slot="size" slot-scope="v">{{ formatSize(v) }}</template><template slot="createTime" slot-scope="v">{{ v || '—' }}</template><template slot="action" slot-scope="_, row"><a-button v-if="showModuleAction('sharedFiles', 'download')" type="link" icon="download" @click="download(row)">下载</a-button><a-popconfirm v-if="showModuleAction('sharedFiles', 'remove')" title="确定删除这份资料吗？" @confirm="remove(row)"><a-button type="link" icon="delete" class="danger-link">删除</a-button></a-popconfirm></template></a-table>
      <a-empty v-if="!loading && !files.length" description="暂无共享资料" />
    </section>
  </docs-page>
</template>
<script>
import DocsPage from '../index.vue'
import request from '/src/utils/axios/request.js'
import { saveAs } from 'file-saver'
import { withModuleContexts } from '/src/utils/moduleContext.js'
export default {
  name: 'DocsSharedFiles', components: { DocsPage }, mixins: [withModuleContexts({ sharedFiles: { component: 'docs/pages/SharedFiles', label: '共享资料' } })], data: () => ({ loading: false, uploading: false, files: [], columns: [{ title: '文件名', dataIndex: 'originalName' }, { title: '类型', dataIndex: 'contentType', width: 190 }, { title: '大小', dataIndex: 'fileSize', scopedSlots: { customRender: 'size' }, width: 110 }, { title: '上传人', dataIndex: 'creatorName', width: 120 }, { title: '上传时间', dataIndex: 'createTime', scopedSlots: { customRender: 'createTime' }, width: 180 }, { title: '操作', key: 'action', scopedSlots: { customRender: 'action' }, width: 150 }]}),
  created() { this.load() }, methods: {
    async load() { this.loading = true; try { this.files = (await request({ url: '/system/shared-files' })).data || [] } finally { this.loading = false } },
    formatSize(size) { const value = Number(size || 0); return value > 1024 * 1024 ? (value / 1024 / 1024).toFixed(2) + ' MB' : (value / 1024).toFixed(1) + ' KB' },
    async upload(file) { if (!(await this.checkModuleAction({ module: 'sharedFiles', action: 'upload', label: '上传资料' }))) return false; this.uploading = true; try { const data = new FormData(); data.append('file', file); await request({ url: '/system/shared-files', method: 'post', data }); this.$message.success('资料已上传'); await this.load() } catch (error) { this.$message.error(error.message || '上传失败') } finally { this.uploading = false } return false },
    async download(row) { if (!(await this.checkModuleAction({ module: 'sharedFiles', action: 'download', label: '下载资料' }))) return; const blob = await request({ url: '/system/shared-files/' + row.id + '/download', responseType: 'blob' }); saveAs(blob, row.originalName) },
    async remove(row) { if (!(await this.checkModuleAction({ module: 'sharedFiles', action: 'remove', label: '删除资料' }))) return; try { await request({ url: '/system/shared-files/' + row.id, method: 'delete' }); this.$message.success('资料已删除'); await this.load() } catch (error) { this.$message.error(error.message || '删除失败') } }
  }
}
</script>
<style scoped>.danger-link { color: #d4380d; }</style>
