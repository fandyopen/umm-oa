<template>
  <a-drawer title="基础设置" :width="'min(520px, 100vw)'" :visible="true" :mask-closable="!saving" @close="close">
    <a-form-model layout="vertical" class="settings">
      <h3>基本信息</h3>
      <a-form-model-item label="流程名称" required><a-input v-model="form.flowName" :max-length="120" /></a-form-model-item>
      <a-row :gutter="16">
        <a-col :span="16">
          <a-form-model-item label="流程分类" required>
            <a-auto-complete v-model="form.category" :data-source="choices" placeholder="选择或输入分类" :filter-option="filterCategory" />
          </a-form-model-item>
        </a-col>
        <a-col :span="8"><a-form-model-item label="排序"><a-input-number v-model="form.sortOrder" :min="0" :max="999999" :precision="0" style="width:100%" /></a-form-model-item></a-col>
      </a-row>
      <a-form-model-item label="流程说明"><a-textarea v-model="form.description" :max-length="500" :rows="2" placeholder="告诉员工什么时候使用这项申请" /></a-form-model-item>
      <h3>发起设置</h3>
      <div class="setting-line">
        <div>{{ row.entryOnly ? '开启合同签署申请入口' : '开启流程' }}
          <small>{{ row.entryOnly ? '沿用签署生效的节点和业务权限，关闭入口不影响原签署操作。' : '关闭后不能新发起，已提交的申请照常流转。' }}</small>
        </div>
        <a-switch v-model="form.startEnabled" checked-children="开启" un-checked-children="关闭" />
      </div>
      <div v-if="!row.hasApplicationEntry" class="setting-line">
        <div>展示在「发起申请」<small>开启流程后生效。关闭展示仅隐藏申请中心的入口。</small></div>
        <a-switch v-model="form.showCenter" />
      </div>
      <p v-else class="muted">申请中心的展示和分类请在关联的合同签署申请入口中设置。</p>
      <a-alert show-icon :type="form.startEnabled ? 'info' : 'warning'" :message="hint" />
      <h3>可见范围</h3>
      <a-radio-group v-model="form.scopeType">
        <a-radio value="all">全员可见</a-radio>
        <a-radio value="departments">指定部门</a-radio>
      </a-radio-group>
      <div v-if="form.scopeType === 'departments'" class="scope">
        <a-tree-select
          v-model="selection" style="width:100%" tree-checkable tree-check-strictly allow-clear show-search
          tree-node-filter-prop="title" :tree-data="tree" placeholder="搜索并选择一个或多个部门"
          :dropdown-style="{ maxHeight: '300px', overflow: 'auto' }"
        />
        <a-checkbox v-model="form.includeChildren">包含所选部门的下级部门</a-checkbox>
      </div>
      <p class="muted">范围仅限制谁可以发起，不影响审批、办理和历史记录。业务操作仍需相应权限。</p>
    </a-form-model>
    <div class="footer"><a-button :disabled="saving" @click="close">取消</a-button><a-button type="primary" :loading="saving" @click="save">保存</a-button></div>
  </a-drawer>
</template>

<script>
import { saveWorkflowSettings } from '/src/api/system/workflow.js'

export default {
  name: 'WorkflowSettings',
  props: { row: { type: Object, required: true }, departments: { type: Array, required: true }, categories: { type: Array, required: true } },
  data() {
    const row = this.row
    return {
      saving: false,
      form: {
        key: row.key, expectedName: row.flowName, flowName: row.flowName, settingRevision: row.settingRevision,
        category: row.category, description: row.description, sortOrder: row.sortOrder,
        startEnabled: row.startEnabled, showCenter: row.showCenter, scopeType: row.scopeType,
        includeChildren: row.includeChildren, deptIds: [...row.deptIds]
      }
    }
  },
  computed: {
    hint() {
      if (!this.form.startEnabled) return this.row.state === 'unconfigured' ? '当前待配置。可先保存基础设置和设计节点，手动开启后才允许发起。' : '当前未开启，员工无法发起新申请。'
      if (this.row.hasDraft) return '有未发布的草稿。新申请仍使用已发布的版本，请确认节点后再开启。'
      if (this.row.mode === '自动通过' || (this.row.entryOnly && !this.row.published)) return '流程只有开始和结束，提交即自动通过，并在「我的发起」保留记录。'
      if (this.row.state !== 'active' && !this.row.startEnabled && this.row.published) return '开启后按已发布的节点流转。'
      return this.row.state === 'active' ? '当前流转方式为' + this.row.mode + '。' : '还需完成流程发布、关联或业务接入，才能在申请中心展示。'
    },
    choices() { return [...new Set([...this.categories, '行政办公', '人事管理', '招聘管理', '薪酬管理', '客户管理', '合同管理', '项目管理', '财务管理'])] },
    tree() {
      const nodes = new Map(this.departments.map(d => [d.deptId, { key: String(d.deptId), value: String(d.deptId), title: d.deptName, children: [] }]))
      const roots = []
      this.departments.forEach(d => {
        const parent = nodes.get(d.parentId)
        if (parent && d.parentId !== d.deptId) parent.children.push(nodes.get(d.deptId))
        else roots.push(nodes.get(d.deptId))
      })
      return roots
    },
    selection: {
      get() {
        return this.form.deptIds.map(id => ({ value: String(id), label: this.departments.find(d => d.deptId === id)?.deptName || '失效部门 #' + id }))
      },
      set(items) { this.form.deptIds = (items || []).map(item => Number(item.value)) }
    }
  },
  methods: {
    filterCategory(input, option) { return String(option.componentOptions.propsData.value).includes(input) },
    close() { if (!this.saving) this.$emit('close') },
    async save() {
      if (this.saving) return
      if (!this.form.flowName.trim() || !this.form.category?.trim()) return this.$message.warning('请填写流程名称和分类')
      if (this.form.scopeType === 'departments' && !this.form.deptIds.length) return this.$message.warning('请至少选择一个部门')
      this.saving = true
      try {
        await saveWorkflowSettings({ ...this.form, flowName: this.form.flowName.trim(), category: this.form.category.trim() })
        this.$message.success('基础设置已保存')
        this.$emit('saved')
      } finally { this.saving = false }
    }
  }
}
</script>

<style scoped>
.settings { padding-bottom: 66px; }
.settings h3 { font-size: 15px; font-weight: 600; margin: 22px 0 14px; }
.settings h3:first-child { margin-top: 0; }
.settings .ant-form-item { margin-bottom: 12px; }
.setting-line { display: flex; align-items: center; justify-content: space-between; margin: 0 0 16px; gap: 18px; }
.setting-line small,.muted { display: block; color: #69798a; line-height: 1.65; font-size: 13px; margin: 5px 0; }
.scope { display: grid; gap: 12px; margin: 14px 0; }
.footer { position: absolute; bottom: 0; right: 0; width: 100%; display: flex; justify-content: flex-end; gap: 10px; padding: 14px 24px; background: white; border-top: 1px solid #e9edf2; }
</style>
