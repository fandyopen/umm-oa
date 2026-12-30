<template>
  <page-header-wrapper :breadcrumb="$store.getters.breadcrumb">
    <a-card :bordered="false" title="系统设置">
      <a-alert v-if="!canManage" type="warning" show-icon message="系统设置仅限超级管理员维护。" />
      <template v-else>
        <a-alert type="info" show-icon message="设置保存在当前连接的数据库中，切换数据库后会读取对应数据库的设置。页面中的修改需点击“保存系统设置”后生效。" class="tw-mb-4" />
        <a-spin :spinning="loading">
          <a-tabs v-model="activeTab">
            <a-tab-pane key="account" tab="账号与登录">
              <a-form-model layout="vertical" class="settings-form">
                <a-form-model-item label="成员默认登录密码">
                  <div v-if="loaded" class="current-password">
                    <template v-if="passwordViewable">
                      <span>{{ passwordConfigured ? '当前默认密码' : '系统内置密码' }}</span>
                      <code>{{ visiblePassword || '••••••••' }}</code>
                      <a-button type="link" size="small" :icon="visiblePassword ? 'eye-invisible' : 'eye'" :loading="!!passwordRequest" :disabled="saving" @click="togglePassword">
                        {{ visiblePassword ? '隐藏' : '查看密码' }}
                      </a-button>
                    </template>
                    <span v-else>已设置默认密码。旧版保存的密码无法显示，重新输入并保存后即可查看。</span>
                  </div>
                  <a-input-password v-model="form.initialPassword" autocomplete="new-password" :disabled="!loaded || saving" :max-length="20" placeholder="输入新默认密码，留空保持不变" />
                  <div class="setting-help">8–20 位，字母、数字、符号至少包含两种，不能包含中文或空格。</div>
                  <div class="setting-help">仅用于新增成员和未指定新密码的密码重置。修改默认密码不会更改已有成员的密码。</div>
                </a-form-model-item>
                <a-form-model-item label="登录有效期">
                  <a-input-number v-model="form.sessionDays" :min="1" :max="30" :precision="0" /> 天
                  <div class="setting-help">1–30天，保存后对新登录生效，覆盖 Web、H5 和小程序；已登录会话保持原到期时间。</div>
                </a-form-model-item>
                <a-alert type="info" show-icon message="新成员默认不开通登录。设置初始密码不会自动开放登录权限，请在成员列表“编辑信息”中单独开启。" />
              </a-form-model>
            </a-tab-pane>
            <a-tab-pane key="company" tab="公司与显示">
              <a-form-model layout="vertical" class="settings-form">
                <a-form-model-item label="系统名称" required>
                  <a-input v-model="form.siteName" :max-length="60" placeholder="例如：UMM 加木企服" />
                  <div class="setting-help">用于登录页及浏览器页面标题；组织架构中的公司、部门名称仍在组织架构维护。</div>
                </a-form-model-item>
                <a-form-model-item label="管理员联系方式">
                  <a-input v-model="form.adminContact" :max-length="100" placeholder="例如：人事部内线或管理员手机号（选填）" />
                  <div class="setting-help">展示在登录页的找回密码提示旁，请填写可公开的联系方式。</div>
                </a-form-model-item>
              </a-form-model>
            </a-tab-pane>
            <a-tab-pane key="upload" tab="文件上传">
              <a-form-model layout="vertical" class="settings-form">
                <a-form-model-item label="单个文件上传上限">
                  <a-input-number v-model="form.uploadMaxMb" :min="1" :max="50" :precision="0" /> MB
                  <div class="setting-help">1–50MB，保存后对后续上传立即生效。头像等有独立限制的功能继续采用两者中较小的上限。</div>
                </a-form-model-item>
              </a-form-model>
            </a-tab-pane>
            <a-tab-pane key="notice" tab="通知与入口">
              <a-form-model layout="vertical" class="settings-form">
                <a-form-model-item label="登录页公告">
                  <a-textarea v-model="form.loginNotice" :max-length="300" :auto-size="{ minRows: 3, maxRows: 6 }" placeholder="例如系统维护时间、账号开通方式（选填，最多300字）" />
                  <div class="setting-help">公告会公开显示在登录页。业务审批、办理提醒仍在审批流程和业务提醒中配置。</div>
                </a-form-model-item>
                <a-form-model-item label="显示顶部主题选择入口">
                  <a-switch v-model="form.themeSwitcherEnabled" :disabled="!themeSwitcherSupported || !loaded || saving" checked-children="显示" un-checked-children="隐藏" />
                  <div v-if="loaded && !themeSwitcherSupported" class="setting-help" role="status">
                    当前后端版本暂不支持主题入口设置。更新后端后，请点击「重新加载」。其他设置可正常保存。
                  </div>
                  <div v-else class="setting-help">对所有成员生效。隐藏顶部的衣服图标后，成员已选的主题保持不变。</div>
                </a-form-model-item>
                <a-form-model-item label="显示顶部使用文档入口">
                  <a-switch v-model="form.docsEnabled" checked-children="显示" un-checked-children="隐藏" />
                  <div class="setting-help">控制顶部入口的显示，不改变成员已有的菜单权限。</div>
                </a-form-model-item>
                <a-form-model-item label="使用文档入口名称" required>
                  <a-input v-model="form.docsTitle" :max-length="60" placeholder="使用文档" />
                </a-form-model-item>
              </a-form-model>
            </a-tab-pane>
            <a-tab-pane key="departments" tab="业务部门配置">
              <a-alert v-if="!businessSupported" type="warning" show-icon message="当前后端暂不支持业务部门配置，请更新后端后重新加载。" />
              <a-form-model v-else layout="vertical" class="settings-form">
                <a-alert type="info" show-icon class="tw-mb-4" message="选择内部部门后，自动包含所有有效下级部门。部门改名不影响关联，重复选择不会重复统计。"
                  description="设置用于部门统计与相应负责人选项。成员可查看的数据仍受角色权限限制。清空某项后，该业务范围内将没有人员。" />
                <a-form-model-item v-for="area in businessAreas" :key="area.key" :label="area.label">
                  <a-tree-select
                    style="width:100%" tree-checkable tree-check-strictly show-search allow-clear
                    :value="departmentSelection(area.key)" :disabled="!loaded || saving"
                    :tree-data="departmentTree" tree-node-filter-prop="title"
                    :dropdown-style="{ maxHeight: '320px', overflow: 'auto' }"
                    placeholder="搜索并选择一个或多个内部部门" @change="items => changeDepartments(area.key, items)"
                  />
                  <div class="setting-help">{{ area.help }}</div>
                  <div v-if="departmentSelection(area.key).some(item => item.invalid)" class="invalid-department">
                    有部门已停用、删除或不再属于内部部门，已从统计中排除。请移除失效项并重新选择。
                  </div>
                  <div v-else-if="!businessSelected[area.key].length" class="invalid-department">未选择部门，该模块暂无可统计人员。</div>
                </a-form-model-item>
              </a-form-model>
            </a-tab-pane>
            <a-tab-pane key="advanced" tab="高级参数">
              <a-alert type="warning" show-icon message="保留原有参数管理。常用设置请在前面的分类维护，这些内置参数不能在此修改或删除。" class="tw-mb-4" />
              <raw-parameters />
            </a-tab-pane>
          </a-tabs>
          <div v-if="activeTab !== 'advanced'" class="tw-mt-5 tw-flex tw-gap-3">
            <a-button type="primary" :loading="saving" :disabled="!loaded || loading" @click="save">保存系统设置</a-button>
            <a-button :disabled="saving || loading" @click="load">重新加载</a-button>
          </div>
        </a-spin>
      </template>
    </a-card>
  </page-header-wrapper>
</template>

<script>
import { getInitialPassword, getSystemSettings, saveSystemSettings } from '/src/api/system/config.js'
import { setSiteName, setDocumentTitle } from '/src/utils/common/domUtil.js'

const editableFields = ['sessionDays', 'siteName', 'adminContact', 'uploadMaxMb', 'loginNotice', 'themeSwitcherEnabled', 'docsEnabled', 'docsTitle']
export default {
  name: 'Config',
  components: { RawParameters: () => import('./RawParameters.vue') },
  data() {
    return {
      businessAreas: [
        { key: 'customer', label: '客户与合同管理', help: '按客户当前销售负责人统计关联项目，用于客户、商机负责人选择及销售排行。' },
        { key: 'delivery', label: '项目管理', help: '用于项目人员统计、交接承办人员及项目负责人选择。' },
        { key: 'recruitment', label: '招聘管理', help: '用于招聘看板、交付提成排行及交付人员选择。指派人员仍须具备相应操作权限。' }
      ],
      businessSupported: false, businessOptions: [], businessSelected: {}, businessOriginal: {},
      activeTab: 'account', loading: false, loaded: false, saving: false, revision: 0, themeSwitcherSupported: false,
      passwordConfigured: false, passwordViewable: false, visiblePassword: '', passwordRequest: null,
      form: { initialPassword: '', sessionDays: 7, siteName: '', adminContact: '', uploadMaxMb: 50, loginNotice: '', themeSwitcherEnabled: true, docsEnabled: true, docsTitle: '使用文档' }
    }
  },
  computed: {
    departmentTree() {
      const nodes = new Map(this.businessOptions.map(d => [d.id, { key: String(d.id), value: String(d.id), title: d.name, children: [] }]))
      const roots = []
      for (const dept of this.businessOptions) {
        const parent = nodes.get(dept.parentId)
        if (parent && dept.parentId !== dept.id) parent.children.push(nodes.get(dept.id))
        else roots.push(nodes.get(dept.id))
      }
      return roots
    },
    canManage() { return (this.$store.getters.roles || []).includes('admin') }
  },
  watch: {
    activeTab() { this.hidePassword() }
  },
  mounted() { if (this.canManage) this.load() },
  deactivated() { this.hidePassword() },
  beforeDestroy() { this.hidePassword() },
  methods: {
    hidePassword() {
      this.visiblePassword = ''
      this.passwordRequest = null
    },
    async togglePassword() {
      if (this.visiblePassword) return this.hidePassword()
      if (!this.canManage || !this.loaded || !this.passwordViewable || this.saving || this.passwordRequest) return
      const request = getInitialPassword(this.revision)
      this.passwordRequest = request
      try {
        const { data } = await request
        if (this.passwordRequest === request && this.canManage) this.visiblePassword = data
      } catch (_) { /* 拦截器显示查看失败的原因。 */ }
      finally { if (this.passwordRequest === request) this.passwordRequest = null }
    },
    departmentSelection(key) {
      return this.businessSelected[key].map(id => {
        const dept = this.businessOptions.find(d => d.id === id)
        return { value: String(id), label: dept ? dept.name : '失效部门 #' + id, invalid: !dept }
      })
    },
    changeDepartments(key, items) {
      this.$set(this.businessSelected, key, (items || []).map(item => Number(item.value)))
    },
    apply(data) {
      const business = data.businessDepartments
      this.businessSupported = !!business
      this.businessOptions = business?.options || []
      this.businessOriginal = business?.selected || {}
      this.businessSelected = Object.fromEntries(this.businessAreas.map(({ key }) => [key, [...(this.businessOriginal[key] || [])]]))
      this.themeSwitcherSupported = typeof data.themeSwitcherEnabled === 'boolean'
      for (const field of editableFields) this.$set(this.form, field, data[field])
      if (!this.themeSwitcherSupported) this.form.themeSwitcherEnabled = true
      this.form.initialPassword = ''
      this.revision = data.revision
      this.passwordConfigured = data.initialPasswordConfigured
      this.passwordViewable = data.initialPasswordViewable
      this.loaded = true
    },
    async load() {
      if (this.loading || this.saving || !this.canManage) return
      this.hidePassword()
      this.loading = true
      this.loaded = false
      try { const { data } = await getSystemSettings(); this.apply(data) }
      catch (_) { /* 拦截器显示错误，未加载完成时禁止保存。 */ }
      finally { this.loading = false }
    },
    async save() {
      if (!this.loaded || this.loading || this.saving || !this.canManage) return
      this.hidePassword()
      this.saving = true
      try {
        const values = Object.fromEntries(editableFields.map(field => [field, this.form[field]]))
        if (!this.themeSwitcherSupported) delete values.themeSwitcherEnabled
        if (this.businessSupported) {
          const changes = {}
          for (const { key } of this.businessAreas) {
            if (JSON.stringify(this.businessSelected[key]) !== JSON.stringify(this.businessOriginal[key] || [])) {
              changes[key] = this.businessSelected[key]
            }
          }
          if (Object.keys(changes).length) values.businessDepartments = changes
        }
        if (this.form.initialPassword) values.initialPassword = this.form.initialPassword
        const { data } = await saveSystemSettings({ revision: this.revision, values })
        this.apply(data)
        setSiteName(data.siteName)
        setDocumentTitle('系统设置 - ' + data.siteName)
        this.$store.commit('SET_DOCS_CONFIG', { enabled: data.docsEnabled, title: data.docsTitle })
        this.$store.commit('SET_THEME_SWITCHER_ENABLED', data.themeSwitcherEnabled)
        this.$message.success('系统设置已保存；其他已打开的页面刷新或重新登录后更新显示')
      } catch (_) { /* 保留本次输入；拦截器显示具体错误。 */ }
      finally { this.saving = false }
    }
  }
}
</script>

<style scoped>
.invalid-department { color: #ad4e00; margin-top: 4px; line-height: 1.6; }
.settings-form { max-width: 680px; padding: 12px 0; }
.current-password { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin-bottom: 8px; line-height: 1.6; color: #595959; }
.current-password code { color: #262626; user-select: all; overflow-wrap: anywhere; }
.setting-help { color: #8c8c8c; line-height: 1.8; margin-top: 6px; font-size: 12px; }
</style>
