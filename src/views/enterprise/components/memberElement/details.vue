<template>
  <div>
    <a-form-model ref="memberForm" :model="form" :rules="rules" layout="vertical">
      <a-form-model-item label="员工编号"><a-input :value="row.employeeNo || '—'" disabled /></a-form-model-item>
      <a-form-model-item label="部门"><a-input :value="row.deptName || row.dept?.deptName || '公司直属'" disabled /></a-form-model-item>
      <a-form-model-item label="部门身份">
        <a-auto-complete v-model="form.departmentIdentity" :data-source="identityOptions" :filter-option="filterIdentity" :disabled="!canEdit || saving" placeholder="选择角色名称，也可自行输入" style="width:100%" @focus="loadIdentityOptions"><a-input :max-length="64" :disabled="!canEdit || saving" /></a-auto-complete>
        <small>{{ identityLoading ? '正在加载角色名称…' : '部门身份为独立称谓，实际角色授权单独配置。' }}</small>
      </a-form-model-item>
      <a-form-model-item label="姓名" prop="nickName"><a-input v-model="form.nickName" :max-length="64" :disabled="!canEdit || saving" /></a-form-model-item>
      <a-form-model-item label="手机" prop="phonenumber"><a-input v-model="form.phonenumber" :max-length="21" :disabled="!canEdit || saving" /></a-form-model-item>
      <a-form-model-item label="邮箱" prop="email"><a-input v-model="form.email" :max-length="128" :disabled="!canEdit || saving" /></a-form-model-item>
      <a-form-model-item label="性别"><a-radio-group v-model="form.sex" :disabled="!canEdit || saving"><a-radio value="0">男</a-radio><a-radio value="1">女</a-radio><a-radio value="2">未知</a-radio></a-radio-group></a-form-model-item>
      <a-form-model-item label="允许账号登录"><a-switch v-model="form.loginEnabled" checked-children="是" un-checked-children="否" :disabled="!canManageLogin || saving" /><p class="member-login-hint">开启后可登录 Web、H5 和小程序；关闭后已有登录会话也会失效。</p></a-form-model-item>
      <a-form-model-item label="备注"><a-textarea v-model="form.remark" :max-length="500" :rows="3" :disabled="!canEdit || saving" /></a-form-model-item>
    </a-form-model>
    <a-space><a-button v-if="canEdit || canManageLogin" type="primary" :loading="saving" @click="save">保存</a-button><a-button :disabled="saving" @click="$emit('close')">{{ canEdit || canManageLogin ? '取消' : '关闭' }}</a-button></a-space>
  </div>
</template>

<script>
import { editUser, getMemberIdentityOptions } from '/src/api/system/user.js'
export default {
  props: {
    row: { type: Object, default: () => ({}) },
    canManageLogin: { type: Boolean, default: false },
    canEdit: { type: Boolean, default: false },
    moduleId: { type: [Number, String], default: null }
  },
  data() {
    return {
      saving: false,
      identityOptions: [], identityLoading: false,
      form: { nickName: this.row.nickName || '', phonenumber: this.row.phonenumber || '', email: this.row.email || '', sex: String(this.row.sex ?? '2'), remark: this.row.remark || '', departmentIdentity: this.row.departmentIdentity || (Number(this.row.deptPrincipal) === 1 ? '部门主管' : '成员'), loginEnabled: Number(this.row.loginEnabled) === 1 },
      rules: {
        nickName: [{ required: true, whitespace: true, message: '请输入姓名', trigger: 'blur' }],
        phonenumber: [{ required: true, pattern: /^\+?[0-9]{6,20}$/, message: '请输入有效手机号', trigger: 'blur' }],
        email: [{ type: 'email', message: '请输入有效邮箱', trigger: 'blur' }]
      }
    }
  },
  methods: {
    filterIdentity(input, option) {
      const name = option.componentOptions?.propsData?.value || option.componentOptions?.children?.[0]?.text || ''
      return String(name).toLowerCase().includes(String(input).toLowerCase())
    },
    async loadIdentityOptions() {
      if (!this.canEdit || this.identityLoading) return
      this.identityLoading = true
      try { const response = await getMemberIdentityOptions(this.moduleId); this.identityOptions = response.data || [] }
      catch (error) { this.$message.error('角色名称加载失败，仍可自行输入部门身份') }
      finally { this.identityLoading = false }
    },
    async save() {
      if ((!this.canEdit && !this.canManageLogin) || this.saving) return
      this.saving = true
      try {
        const valid = !this.canEdit || await this.$refs.memberForm.validate().catch(() => false)
        if (!valid) return
        const { departmentIdentity, loginEnabled, ...information } = this.form
        const payload = { userId: this.row.userId, ...(this.canEdit ? information : {}) }
        if (this.canEdit && departmentIdentity.trim() !== (this.row.departmentIdentity || (Number(this.row.deptPrincipal) === 1 ? '部门主管' : '成员'))) payload.departmentIdentity = departmentIdentity.trim()
        if (this.canManageLogin && loginEnabled !== (Number(this.row.loginEnabled) === 1)) {
          payload.loginEnabled = loginEnabled ? 1 : 0
          payload.expectedLoginEnabled = Number(this.row.loginEnabled) === 1 ? 1 : 0
        }
        if (Object.keys(payload).length === 1) return this.$emit('close')
        await editUser(payload, this.moduleId)
        this.$message.success('成员信息已修改')
        this.$emit('ok')
        this.$emit('close')
      } finally { this.saving = false }
    }
  }
}
</script>

<style scoped>
.member-login-hint { margin: 6px 0 0; color: #8c8c8c; font-size: 12px; }
</style>
