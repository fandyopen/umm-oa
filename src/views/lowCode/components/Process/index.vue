<template>
  <div class="process-designer">
    <div class="process-toolbar">
      <button type="button" @click="addNode('approval')">+ 审批节点</button>
      <button v-if="handoverMode && handoverAction === 'assign'" type="button" @click="addNode('handling')">+ 办理节点</button>
      <button v-if="handoverMode && handoverAction === 'assign'" type="button" @click="addNode('notify')">+ 业务提醒</button>
      <button v-if="!handoverMode" type="button" @click="addNode('condition')">+ 条件分支</button>
      <span class="toolbar-divider"></span>
      <button type="button" :disabled="!canMove(-1)" @click="moveNode(-1)">上移</button>
      <button type="button" :disabled="!canMove(1)" @click="moveNode(1)">下移</button>
      <button type="button" class="danger" :disabled="!canDelete" @click="removeNode">删除节点</button>
    </div>
    <p v-if="handoverMode" class="property-hint">{{ handoverAction === 'assign' ? '流程二由项目经理确认分配后启动：指定负责人确认 → 中后台办理并指定执行人 → 业务提醒。办理打开业务表单，提醒只读且不阻塞。' : '流程一仅审批交接单：销售提交 → 项目经理审批 → 待分配。审批通过后不会自动启动流程二。' }}</p>
    <div class="process-body">
      <div class="process-canvas">
        <div class="canvas-title">审批流程</div>
        <div class="flow-list">
          <template v-for="(node, index) in nodes">
            <div :key="node.id" class="flow-node" :class="[node.type, { selected: selectedId === node.id }]" @click="selectedId = node.id">
              <div class="node-icon">{{ nodeIcon(node.type) }}</div>
              <div class="node-content">
                <strong>{{ node.name }}</strong>
                <span>{{ nodeTypeName(node.type) }}</span>
              </div>
            </div>
            <div v-if="index < nodes.length - 1" :key="`${node.id}-line`" class="flow-line">
              <span></span>
            </div>
          </template>
        </div>
      </div>

      <aside class="property-panel">
        <div class="panel-title">节点属性</div>
        <template v-if="selectedNode">
          <label>节点名称</label>
          <input v-model.trim="selectedNode.name" :disabled="selectedNode.type === 'start' || selectedNode.type === 'end'" />

          <label>节点类型</label>
          <input :value="nodeTypeName(selectedNode.type)" disabled />

          <template v-if="selectedNode.type === 'approval'">
            <label>审批角色</label>
            <a-select
              :key="selectedNode.id"
              :value="approverValue"
              show-search
              allow-clear
              :loading="rolesLoading"
              :filter-option="filterRole"
              placeholder="输入角色名称或编码搜索，也可下拉选择"
              style="width: 100%"
              @change="selectRole"
            >
              <a-select-option v-if="legacyApprover" :value="legacyApprover" disabled>{{ legacyApprover }}（原配置）</a-select-option>
              <a-select-option v-for="role in roleOptions" :key="role.value" :value="role.value">{{ role.label }}</a-select-option>
            </a-select>
            <div v-if="rolesError" class="roles-error">角色加载失败，<a @click="loadRoles">点击重试</a></div>
            <label>审批方式</label>
            <select v-model="selectedNode.approvalMode">
              <option value="any">或签</option>
              <option value="all">会签</option>
            </select>
            <template v-if="editableFieldOptions.length && !handoverMode">
              <label>{{ handoverMode ? '交接表单本节点可填写项' : '审批时可编辑字段' }}</label>
              <a-checkbox-group v-model="selectedNode.editableFields" :options="editableFieldOptions" />
              <p class="property-hint">{{ handoverMode ? '人员选择放在同一张交接表内：项目经理填写项目负责人，中后台填写办事负责人；其他节点只读。选择与同意一起提交，通过后生效。' : '仅当前节点审批人可填写；审批通过后才写入业务记录。' }}</p>
            </template>
          </template>

          <template v-if="selectedNode.type === 'condition'">
            <label>条件表达式</label>
            <textarea v-model="selectedNode.condition" rows="4" placeholder="例如：amount > 10000"></textarea>
          </template>
          <template v-if="selectedNode.type === 'handling'">
            <label>业务办理页面</label><a-select v-model="selectedNode.businessPage" style="width:100%" placeholder="请选择已接入的业务页面"><a-select-option value="project_handover">项目交接表单</a-select-option></a-select>
            <label>办理事项</label><a-select :value="selectedNode.handlingAction" style="width:100%" @change="selectHandlingAction"><a-select-option value="confirm_project">项目负责人确认并提交中后台</a-select-option><a-select-option value="assign_executor">中后台指定执行人并提交</a-select-option></a-select>
            <label>办理人来源</label><a-select v-model="selectedNode.assigneeSource" style="width:100%"><a-select-option value="field">交接表单中的具体人员</a-select-option><a-select-option value="role">指定办理角色</a-select-option></a-select>
            <template v-if="selectedNode.assigneeSource === 'role'"><label>办理角色</label><a-select :value="approverValue" :loading="rolesLoading" show-search :filter-option="filterRole" style="width:100%" placeholder="请选择办理角色，例如中后台" @change="selectRole"><a-select-option v-for="role in roleOptions" :key="role.value" :value="role.value">{{ role.label }}</a-select-option></a-select></template>
            <template v-else><label>人员字段</label><a-select v-model="selectedNode.assigneeField" style="width:100%"><a-select-option value="projectOperatorUserId">项目负责人（项目经理分配的人）</a-select-option></a-select></template>
            <p class="property-hint">项目负责人确认环节读取表单中的具体人选；中后台环节选择办理角色。提交业务表单后才继续，不记录为审批同意。</p>
          </template>
          <template v-if="selectedNode.type === 'notify'">
            <label>提醒接收人</label
            ><a-checkbox-group
              v-model="selectedNode.recipientFields"
              :options="[
                { label: '对应销售人员', value: 'salesUserId' },
                { label: '申请提交人', value: 'submitterId' },
                { label: '最终办事人员', value: 'handlerUserId' },
                { label: '项目承办人员', value: 'projectOperatorUserId' }
              ]"
            />
            <p class="property-hint">到达节点自动发送，不等待已读，不要求审批。同一节点的同一接收人仅提醒一次。</p>
          </template>
          <template v-if="handoverMode && ['approval', 'handling'].includes(selectedNode.type)">
            <label>退回到</label
            ><a-select style="width: 100%" v-model="selectedNode.rejectTo" allow-clear placeholder="退回销售修改，重新提交"
              ><a-select-option v-for="node in nodes.filter(n => n.id !== selectedNode.id && ['approval', 'handling'].includes(n.type))" :key="node.id" :value="node.id">{{ node.name }}</a-select-option></a-select
            >
          </template>
        </template>
        <div v-else class="empty-property">选择左侧节点后配置属性</div>
      </aside>
    </div>
  </div>
</template>

<script>
import { getWorkflowRoles } from '/src/api/workflow/action.js'

let sequence = 1

export default {
  name: 'ProcessDesigner',
  props: {
    handoverMode: { type: Boolean, default: false },
    handoverAction: { type: String, default: 'submit' },
    tabName: {
      type: String,
      default: 'processDesign'
    },
    conf: {
      type: Object,
      default: () => ({})
    },
    editableFieldOptions: {
      type: Array,
      default: () => []
    }
  },
  data() {
    return {
      selectedId: 'start',
      nodes: this.normalize(this.conf),
      roles: [],
      rolesLoading: false,
      rolesError: false
    }
  },
  computed: {
    selectedNode() {
      return this.nodes.find(node => node.id === this.selectedId) || null
    },
    roleOptions() {
      return this.roles.filter(role => String(role.status ?? '0') === '0' && String(role.delFlag ?? '0') === '0' && role.roleName && role.roleKey).map(role => ({ label: role.roleName, value: role.roleKey }))
    },
    approverValue() {
      const value = this.selectedNode?.approver
      const role = this.roleOptions.find(item => item.value === value || item.label === value)
      return role ? role.value : value || undefined
    },
    legacyApprover() {
      const value = this.selectedNode?.approver
      return value && !this.roleOptions.some(item => item.value === value || item.label === value) ? value : ''
    },
    canDelete() {
      return this.selectedNode && !['start', 'end'].includes(this.selectedNode.type)
    }
  },
  mounted() {
    this.loadRoles()
  },
  methods: {
    async loadRoles() {
      if (this.rolesLoading) return
      this.rolesLoading = true
      this.rolesError = false
      try {
        const response = await getWorkflowRoles()
        this.roles = response.data || []
      } catch (error) {
        this.rolesError = true
      } finally {
        this.rolesLoading = false
      }
    },
    filterRole(input, option) {
      const value = option.componentOptions.propsData.value
      const role = this.roleOptions.find(item => item.value === value)
      return !!role && (role.label + ' ' + role.value).toLowerCase().includes(input.trim().toLowerCase())
    },
    selectRole(value) {
      if (['approval','handling'].includes(this.selectedNode?.type)) this.$set(this.selectedNode, 'approver', value || '')
    },
    selectHandlingAction(value) { const n=this.selectedNode; this.$set(n,'handlingAction',value); this.$set(n,'businessPage','project_handover'); this.$set(n,'assigneeSource',value==='confirm_project'?'field':'role'); this.$set(n,'assigneeField',value==='confirm_project'?'projectOperatorUserId':'') },
    normalize(conf) {
      if (Array.isArray(conf?.nodes) && conf.nodes.length >= 2) {
        return conf.nodes.map(node => ({ ...node, ...(node.type === 'approval' ? { editableFields: Array.isArray(node.editableFields) ? [...node.editableFields] : [] } : {}) }))
      }
      return [
        { id: 'start', type: 'start', name: '发起人' },
        { id: 'approval_1', type: 'approval', name: '审批节点', approver: '', approvalMode: 'any' },
        { id: 'end', type: 'end', name: '流程结束' }
      ]
    },
    addNode(type) {
      const node = {
        id: `${type}_${Date.now()}_${sequence++}`,
        type,
        name: type === 'approval' ? '新审批节点' : '新条件分支',
        approver: type === 'approval' ? '' : undefined,
        approvalMode: type === 'approval' ? 'any' : undefined,
        condition: type === 'condition' ? '' : undefined
      }
      if (type === 'approval') this.$set(node, 'editableFields', [])
      if (type === 'handling') {
        node.name = '项目人员办理'
        node.assigneeField = 'projectOperatorUserId'
        node.assigneeSource = 'field'
        node.businessPage = 'project_handover'
        node.handlingAction = 'confirm_project'
      }
      if (type === 'notify') {
        node.name = '业务提醒'
        node.recipientFields = ['handlerUserId', 'salesUserId']
      }
      const endIndex = this.nodes.findIndex(item => item.type === 'end')
      this.nodes.splice(endIndex < 0 ? this.nodes.length : endIndex, 0, node)
      this.selectedId = node.id
    },
    removeNode() {
      if (!this.canDelete) return
      const index = this.nodes.findIndex(node => node.id === this.selectedId)
      this.nodes.splice(index, 1)
      this.selectedId = this.nodes[Math.max(0, index - 1)]?.id || 'start'
    },
    canMove(direction) {
      if (!this.selectedNode || ['start', 'end'].includes(this.selectedNode.type)) return false
      const index = this.nodes.findIndex(node => node.id === this.selectedId)
      const target = index + direction
      return target > 0 && target < this.nodes.length - 1
    },
    moveNode(direction) {
      if (!this.canMove(direction)) return
      const index = this.nodes.findIndex(node => node.id === this.selectedId)
      const [node] = this.nodes.splice(index, 1)
      this.nodes.splice(index + direction, 0, node)
    },
    nodeIcon(type) {
      return { start: '发', approval: '审', handling: '办', notify: '铃', condition: '判', end: '结' }[type] || '流'
    },
    nodeTypeName(type) {
      return { start: '发起节点', approval: '审批节点', handling: '办理节点', notify: '业务提醒', condition: '条件分支', end: '结束节点' }[type] || type
    },
    getData() {
      const nodes = this.nodes.map(node => ({ ...node }))
      const edges = nodes.slice(0, -1).map((node, index) => ({
        source: node.id,
        target: nodes[index + 1].id
      }))
      return Promise.resolve({ formData: { nodes, edges }, target: this.tabName })
    }
  }
}
</script>

<style lang="less" scoped>
.process-designer {
  height: 100%;
  background: #f4f6f8;
  color: #26323d;
}

.process-toolbar {
  height: 52px;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 0 18px;
  border-bottom: 1px solid #dde3e8;
  background: #fff;
}

.process-toolbar button {
  height: 32px;
  padding: 0 14px;
  border: 1px solid #c8d2dc;
  border-radius: 4px;
  background: #fff;
  color: #2b3b4a;
  cursor: pointer;
}

.process-toolbar button:hover:not(:disabled) {
  border-color: #348ee4;
  color: #348ee4;
}

.process-toolbar button:disabled {
  cursor: not-allowed;
  opacity: 0.45;
}

.process-toolbar .danger {
  color: #d4380d;
}

.toolbar-divider {
  width: 1px;
  height: 24px;
  margin: 0 6px;
  background: #e2e7ec;
}

.process-body {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 300px;
  height: calc(100% - 52px);
}

.process-canvas {
  overflow: auto;
  padding: 28px;
}

.canvas-title {
  margin-bottom: 24px;
  font-size: 18px;
  font-weight: 600;
}

.flow-list {
  width: 340px;
  margin: 0 auto;
}

.flow-node {
  display: flex;
  align-items: center;
  min-height: 64px;
  padding: 10px 14px;
  border: 1px solid #cfd8e1;
  border-left: 4px solid #348ee4;
  border-radius: 6px;
  background: #fff;
  box-shadow: 0 2px 8px rgba(31, 45, 61, 0.06);
  cursor: pointer;
}

.flow-node.selected {
  border-color: #348ee4;
  box-shadow: 0 0 0 3px rgba(52, 142, 228, 0.12);
}

.flow-node.start,
.flow-node.end {
  border-left-color: #52c41a;
}

.flow-node.condition {
  border-left-color: #faad14;
}

.node-icon {
  width: 34px;
  height: 34px;
  margin-right: 12px;
  border-radius: 50%;
  background: #edf5ff;
  color: #348ee4;
  font-weight: 700;
  line-height: 34px;
  text-align: center;
}

.node-content {
  display: flex;
  flex-direction: column;
}

.node-content span {
  margin-top: 4px;
  color: #8795a3;
  font-size: 12px;
}

.flow-line {
  display: flex;
  justify-content: center;
  height: 32px;
}

.flow-line span {
  width: 2px;
  height: 100%;
  background: #bfcbd7;
}

.property-panel {
  padding: 20px;
  border-left: 1px solid #dde3e8;
  background: #fff;
}

.property-panel label {
  display: block;
  margin: 18px 0 8px;
  color: #536270;
  font-size: 13px;
}

.property-panel input,
.property-panel select,
.property-panel textarea {
  width: 100%;
  box-sizing: border-box;
  padding: 8px 10px;
  border: 1px solid #cfd8e1;
  border-radius: 4px;
  outline: none;
}

.property-panel input:focus,
.property-panel select:focus,
.property-panel textarea:focus {
  border-color: #348ee4;
}

.panel-title {
  padding-bottom: 14px;
  border-bottom: 1px solid #edf0f3;
  font-size: 16px;
  font-weight: 600;
}

.roles-error {
  margin-top: 8px;
  color: #d4380d;
  font-size: 12px;
}
.property-hint {
  margin: 6px 0 0;
  color: #778391;
  font-size: 12px;
  line-height: 1.5;
}

.empty-property {
  margin-top: 48px;
  color: #8b98a5;
  text-align: center;
}
</style>
