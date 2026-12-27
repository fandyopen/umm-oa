<template>
  <div class="account-settings-info-view">
    <a-row :gutter="16">
      <a-col :md="24" :lg="16">
        <a-form-model layout="vertical" :rules="rules" :model="user" ref="form">
          <a-form-model-item label="登录账号">
            <a-input :value="user.userName" disabled />
          </a-form-model-item>
          <a-form-model-item label="姓名" prop="nickName">
            <a-input v-model="user.nickName" placeholder="请输入姓名" :max-length="64" :disabled="!loaded" />
          </a-form-model-item>
          <a-form-model-item label="手机" prop="phonenumber">
            <a-input v-model="user.phonenumber" placeholder="请输入手机号码" :disabled="!loaded" />
          </a-form-model-item>
          <a-form-model-item label="电子邮件" prop="email">
            <a-input v-model="user.email" placeholder="请输入电子邮箱（选填）" :disabled="!loaded" />
          </a-form-model-item>
          <a-form-model-item label="性别">
            <a-radio-group v-model="user.sex">
              <a-radio value="0">男</a-radio>
              <a-radio value="1">女</a-radio>
              <a-radio value="2">未知</a-radio>
            </a-radio-group>
          </a-form-model-item>
          <a-form-model-item>
            <a-button type="primary" :loading="saving || loading" :disabled="!loaded" @click="submit">保存</a-button>
            <a-button v-if="!loaded && !loading" @click="getUser">重新加载</a-button>
          </a-form-model-item>
        </a-form-model>
      </a-col>
      <a-col :md="24" :lg="8" class="tw-min-h-[180px]">
        <div class="ant-upload-preview" @click="$refs.modal.edit(1)">
          <a-icon type="cloud-upload-o" class="upload-icon" />
          <div class="mask">
            <a-icon type="plus" />
          </div>
          <img :src="avatar || defaultAvatar" alt="个人头像" />
        </div>
      </a-col>
    </a-row>

    <avatar-modal ref="modal" @ok="setavatar" />
  </div>
</template>

<script>
import AvatarModal from './AvatarModal'
import { getUserProfile, updateUserProfile } from '/src/api/system/user.js'
import { mapGetters } from 'vuex'
import defaultAvatar from '/src/assets/img/avatar.png'

export default {
  components: {
    AvatarModal
  },
  data() {
    return {
      defaultAvatar,
      loading: false,
      loaded: false,
      saving: false,
      user: { userName: '', nickName: '', phonenumber: '', email: '', sex: '2' },
      rules: {
        nickName: [
          { required: true, whitespace: true, message: '请输入姓名', trigger: 'blur' },
          { max: 64, message: '姓名不能超过64字', trigger: 'blur' }
        ],
        phonenumber: [{ pattern: /^\+?[0-9]{6,20}$/, message: '手机号码格式错误', trigger: 'blur' }],
        email: [{ type: 'email', message: '邮箱格式错误', trigger: 'blur' }, { max: 128, message: '邮箱不能超过128字', trigger: 'blur' }]
      }
    }
  },
  computed: {
    ...mapGetters(['nickname', 'avatar'])
  },
  mounted() {
    this.getUser()
  },
  methods: {
    async getUser() {
      this.loading = true
      this.loaded = false
      try {
        const { data } = await getUserProfile()
        this.user = { userName: data.userName || '', nickName: data.nickName || '', phonenumber: data.phonenumber || '', email: data.email || '', sex: ['0', '1'].includes(String(data.sex)) ? String(data.sex) : '2' }
        this.loaded = true
      } catch (_) { // 请求拦截器显示错误，加载失败时禁止保存空表单。
      } finally {
        this.loading = false
      }
    },
    setavatar(url) {
      this.$store.commit('SET_AVATAR', url)
    },
    async submit() {
      if (!this.loaded || this.saving) return
      this.saving = true
      try {
        await this.$refs.form.validate()
        const { nickName, phonenumber, email, sex } = this.user
        const { data } = await updateUserProfile({ nickName, phonenumber, email, sex })
        this.user = { ...this.user, ...data }
        this.$store.commit('SET_NAME', data.nickName)
        this.$store.commit('SET_SEX', data.sex)
        this.$message.success('修改成功')
      } catch (_) { // 字段校验或请求拦截器已显示错误。
      } finally {
        this.saving = false
      }
    }
  }
}
</script>

<style lang="less" scoped>
.avatar-upload-wrapper {
  height: 200px;
  width: 100%;
}

.ant-upload-preview {
  position: relative;
  margin: 0 auto;
  width: 100%;
  max-width: 180px;
  border-radius: 50%;
  box-shadow: 0 0 4px #ccc;

  .upload-icon {
    position: absolute;
    top: 0;
    right: 10px;
    font-size: 1.4rem;
    padding: 0.5rem;
    background: rgba(222, 221, 221, 0.7);
    border-radius: 50%;
    border: 1px solid rgba(0, 0, 0, 0.2);
  }
  .mask {
    opacity: 0;
    position: absolute;
    background: rgba(0, 0, 0, 0.4);
    cursor: pointer;
    transition: opacity 0.4s;

    &:hover {
      opacity: 1;
    }

    i {
      font-size: 2rem;
      position: absolute;
      top: 50%;
      left: 50%;
      margin-left: -1rem;
      margin-top: -1rem;
      color: #d6d6d6;
    }
  }

  img,
  .mask {
    width: 100%;
    max-width: 180px;
    height: 100%;
    border-radius: 50%;
    overflow: hidden;
  }
}
</style>
