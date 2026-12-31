<template>
  <div>
    <div v-if="!readonly" class="file-buttons">
      <a-select v-if="!draft" v-model="category" style="width:138px" size="small">
        <a-select-option v-for="name in labels" :key="name">{{ name }}</a-select-option>
      </a-select>
      <a-upload :action="url" :headers="headers" :show-upload-list="false" :disabled="busy" @change="change">
        <a-button size="small" :loading="busy" icon="upload">{{ draft ? '上传商务合同草案' : '上传客户资料' }}</a-button>
      </a-upload>
    </div>
    <div v-for="(file, i) in files" :key="file.url" class="file-item">
      <a-tag>{{ file.category }}</a-tag>
      <a :href="file.url" target="_blank" rel="noopener noreferrer">{{ file.name }}</a>
      <a :href="file.url" :download="file.name">下载</a>
      <a-popconfirm v-if="!readonly" title="从当前商机移除此资料？" @confirm="remove(i)"><a>移除</a></a-popconfirm>
    </div>
    <span v-if="readonly && !files.length">—</span>
  </div>
</template>
<script>
import storage from 'store'
import { ACCESS_TOKEN } from '/src/store/mutation-types'
export default {
  props: { value: Array, draft: Boolean, readonly: Boolean },
  data: () => ({
    labels:['营业执照','客户需求资料','报价单','招投标资料','其他资料'], category:'营业执照', busy:false,
    url: import.meta.env.VITE_APP_BASE_API + '/common/upload', headers:{ Authorization: 'Bearer ' + storage.get(ACCESS_TOKEN) }
  }),
  computed:{ files() { return (this.value || []).filter(item => item.url?.startsWith('/profile/')) } },
  methods:{
    remove(i) { this.$emit('input',this.files.filter((_,index) => i !== index)) },
    change({file}) {
      this.busy = file.status === 'uploading'
      this.$emit('busy',this.busy)
      if (this.busy) return
      if (!file.response?.url?.startsWith('/profile/')) return this.$message.error('附件上传失败，请重新上传')
      this.$emit('input',[...this.files,{name:file.name,url:file.response.url,category:this.draft ? '商务合同草案' : this.category}])
    }
  }
}
</script>
<style scoped>
.file-buttons,.file-item { display:flex; flex-wrap:wrap; align-items:center; gap:10px; margin:5px 0; line-height:1.6; overflow-wrap:anywhere }
</style>
