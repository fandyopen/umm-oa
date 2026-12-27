<template>
  <a-modal title="修改头像" :visible="visible" :maskClosable="false" :confirmLoading="confirmLoading" @ok="save" @cancel="close">
    <div class="avatar-upload-preview">
      <img :src="preview || avatar || defaultAvatar" alt="头像预览" />
    </div>
    <a-upload accept="image/png,image/jpeg" :beforeUpload="beforeUpload" :showUploadList="false" :disabled="confirmLoading">
      <a-button icon="upload">选择图片</a-button>
    </a-upload>
    <p class="tw-mt-3 tw-text-gray-500">支持 PNG、JPG 格式，图片大小不超过 2MB。</p>
  </a-modal>
</template>

<script>
import { uploadAvatar } from '/src/api/system/user.js'
import { mapGetters } from 'vuex'
import defaultAvatar from '/src/assets/img/avatar.png'

export default {
  data() {
    return { visible: false, confirmLoading: false, file: null, preview: '', defaultAvatar }
  },
  computed: {
    ...mapGetters(['avatar'])
  },
  beforeDestroy() {
    this.clearPreview()
  },
  methods: {
    edit() {
      this.clearPreview()
      this.file = null
      this.visible = true
    },
    clearPreview() {
      if (this.preview) URL.revokeObjectURL(this.preview)
      this.preview = ''
    },
    close() {
      if (this.confirmLoading) return
      this.clearPreview()
      this.file = null
      this.visible = false
    },
    beforeUpload(file) {
      if (!['image/png', 'image/jpeg'].includes(file.type) || !file.size || file.size > 2 * 1024 * 1024) {
        this.$message.warning('请选择不超过2MB的PNG或JPG图片')
        return false
      }
      this.clearPreview()
      this.file = file
      this.preview = URL.createObjectURL(file)
      return false
    },
    async save() {
      if (this.confirmLoading) return
      if (!this.file) return this.$message.warning('请先选择图片')
      this.confirmLoading = true
      try {
        const data = new FormData()
        data.append('avatarfile', this.file, this.file.name)
        const response = await uploadAvatar(data)
        const url = import.meta.env.VITE_APP_BASE_API + response.imgUrl
        this.$store.commit('SET_AVATAR', url)
        this.$emit('ok', url)
        this.$message.success('头像已更新')
        this.confirmLoading = false
        this.close()
      } catch (_) { // 请求拦截器显示错误，保留已选择的图片方便重试。
      } finally {
        this.confirmLoading = false
      }
    }
  }
}
</script>

<style scoped>
.avatar-upload-preview { margin: 0 auto 24px; width: 180px; height: 180px; border-radius: 50%; overflow: hidden; background: #f5f5f5; }
.avatar-upload-preview img { width: 100%; height: 100%; object-fit: cover; }
</style>
