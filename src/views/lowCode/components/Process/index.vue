<template>
  <div class="process-designer">
    <div class="process-toolbar">
      <button v-if="!notificationOnly" type="button" @click="addNode('approval')">+ 审批节点</button>
      <button v-if="!notificationOnly" type="button" @click="addNode('handling')">+ 办理节点</button>
      <button type="button" @click="addNode('notify')">+ 提醒节点</button>
      <button v-if="!handoverMode && !notificationOnly" type="button" @click="addNode('condition')">+ 条件分支</button>
      <span class="toolbar-divider"></span>
      <button type="button" :disabled="!canMove(-1)" @click="moveNode(-1)">上移</button>
      <button type="button" :disabled="!canMove(1)" @click="moveNode(1)">下移</button>
      <button type="button" class="danger" :disabled="!canDelete" @click="removeNode">删除节点</button>
    </div>
    <p class="property-hint">流程开启后，仅保留开始和结束节点时显示「待配置」，提交即自动通过。审批节点作出决定；办理节点仍需填写业务表单并提交；提醒节点仅发送业务提醒，发送后继续流转。</p>
    <div class="process-body">
      <div class="process-canvas">
        <div class="canvas-title">审批流程</div>
        <div class="flow-list">
          <template v-for="(node, index) in nodes">
            <div :key="node.id" class="flow-node" :class="[node.type, { selected: selectedId === node.id }]" @click="selectedId = node.id">
              <div class="node-icon">{{ nodeIcon(node.type) }}</div>
              <div class="node-content">
                <strong>{{ node.name }}</strong>
                <span>{{ nodeTypeName(node.type) }}<template v-if="node.type === 'notify' || (node.completionNotice?.enabled && noticeTiming(node.type))"> · {{ noticeTiming(node.type) }}</template></span>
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
          <input v-model.trim="selectedNode.name" />
          <p v-if="selectedNode.type === 'start'" class="property-hint">这里表示当前操作的发起人。名称可修改，在开始和结束之间添加并配置业务节点。</p>
          <p v-if="selectedNode.type === 'end'" class="property-hint">所有中间节点完成后结束本条流程。结束节点名称可修改。</p>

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
              <p class="property-hint">
                {{ handoverMode ? '人员选择放在同一张交接表内：项目经理填写项目负责人，中后台填写办事负责人；其他节点只读。选择与同意一起提交，通过后生效。' : '仅当前节点审批人可填写；审批通过后才写入业务记录。' }}
              </p>
            </template>
          </template>

          <template v-if="selectedNode.type === 'notify'">
            <reminder-recipients v-model="selectedNode.notice" always-enabled :roles="roles" :roles-loading="rolesLoading" :linked-projects="handoverMode" :label="noticeTiming(selectedNode.type)" />
            <div v-if="rolesError" class="roles-error">角色加载失败，<a @click="loadRoles">点击重试</a></div>
            <p class="property-hint">到达此节点时发送抄送，流程继续流转，无需接收人办理。</p>
          </template>
          <template v-if="selectedNode.type === 'condition'">
            <label>条件表达式</label>
            <textarea v-model="selectedNode.condition" rows="4" placeholder="例如：amount > 10000"></textarea>
          </template>
          <template v-if="selectedNode.type === 'handling'">
            <label>办理角色</label>
            <a-select :value="approverValue" :loading="rolesLoading" show-search allow-clear :filter-option="filterRole" style="width: 100%" placeholder="请选择办理角色，例如中后台" @change="selectRole"
              ><a-select-option v-if="legacyApprover" :value="legacyApprover" disabled>{{ legacyApprover }}（原配置）</a-select-option
              ><a-select-option v-for="role in roleOptions" :key="role.value" :value="role.value">{{ role.label }}</a-select-option></a-select
            >
            <div v-if="rolesError" class="roles-error">角色加载失败，<a @click="loadRoles">点击重试</a></div>
            <div class="handling-permission"><a-checkbox v-model="selectedNode.assignExecutor">办理时指定执行人</a-checkbox></div>
            <p class="property-hint">角色成员共享待办，任一人提交后完成本节点。勾选后，办理人须选择具体执行人；整个流程通过后生效。</p>
          </template>
          <template v-if="['start', 'approval', 'handling', 'end'].includes(selectedNode.type)">
            <reminder-recipients v-model="selectedNode.completionNotice" :roles="roles" :roles-loading="rolesLoading" :linked-projects="handoverMode" :label="noticeTiming(selectedNode.type) + '（CC）'">
              <p v-if="selectedNode.type === 'start'" class="property-hint">提交成功后立即通知。保存草稿或提交失败时不发送。请选择发起时已经确定的人员。</p>
              <p v-else-if="selectedNode.type === 'end'" class="property-hint">整个流程成功结束后通知，自动通过也会发送。退回、拒绝或撤回时不发送。</p>
              <p v-else class="property-hint">退回时不发送。若要提交成功时立即通知，请在发起节点设置抄送。</p>
            </reminder-recipients>
            <div v-if="rolesError && ['start', 'end'].includes(selectedNode.type)" class="roles-error">角色加载失败，<a @click="loadRoles">点击重试</a></div>
          </template>
          <template v-if="['approval', 'handling'].includes(selectedNode.type)">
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
import ReminderRecipients from '/src/views/system/workflow/ReminderRecipients.vue'

let sequence = 1

export default {
  name: 'ProcessDesigner',
  components: { ReminderRecipients },
  props: {
    notificationOnly: Boolean,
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
    const nodes = this.normalize(this.conf)
    return {
      selectedId: nodes[0].id,
      nodes,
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
    const focus = this.$route?.query?.nodeId
    if (this.nodes.some(node => node.id === focus)) this.selectedId = focus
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
      if (['approval', 'handling'].includes(this.selectedNode?.type)) this.$set(this.selectedNode, 'approver', value || '')
    },
    normalize(conf) {
      if (Array.isArray(conf?.nodes) && conf.nodes.length >= 2) {
        return conf.nodes.map(node => {
          const copy = { ...node, completionNotice: { enabled: false, recipientFields: [], userIds: [], ...(node.completionNotice || {}) }, editableFields: Array.isArray(node.editableFields) ? [...node.editableFields] : [] }
          if (this.handoverMode && this.handoverAction === 'submit') {
            if (node.type === 'start' && node.name === '销售提交') copy.name = '发起人'
            if (node.type === 'end' && node.name === '审批结束') copy.name = '流程结束'
          }
          if (node.type === 'notify') {
            const notice = node.notice || node
            copy.notice = { enabled: true, recipientFields: [...(notice.recipientFields || [])], userIds: [...(notice.userIds || [])], roleIds: [...(notice.roleIds || [])] }
            delete copy.completionNotice
            delete copy.recipientFields
            delete copy.userIds
            delete copy.roleIds
          }
          if (node.type === 'handling') {
            copy.businessPage = 'business_form'
            copy.assigneeSource = 'role'
            copy.handlingConfigVersion = 2
            copy.assignExecutor = node.assignExecutor === true || (!Object.prototype.hasOwnProperty.call(node, 'assignExecutor') && (node.editableFields || []).includes('handlerUserId'))
            copy.editableFields = []
            delete copy.assigneeField
            delete copy.handlingAction
            delete copy.handlingFields
          }
          return copy
        })
      }
      return [
        { id: 'start', type: 'start', name: '发起人', completionNotice: { enabled: false, recipientFields: [], userIds: [], roleIds: [] } },
        { id: 'end', type: 'end', name: '流程结束', completionNotice: { enabled: false, recipientFields: [], userIds: [], roleIds: [] } }
      ]
    },
    addNode(type) {
      const node = {
        id: `${type}_${Date.now()}_${sequence++}`,
        type,
        completionNotice: { enabled: false, recipientFields: [], userIds: [] },
        name: type === 'approval' ? '新审批节点' : '新条件分支',
        approver: type === 'approval' ? '' : undefined,
        approvalMode: type === 'approval' ? 'any' : undefined,
        condition: type === 'condition' ? '' : undefined
      }
      if (type === 'approval') this.$set(node, 'editableFields', [])
      if (type === 'handling') {
        node.name = '业务办理'
        node.assigneeSource = 'role'
        node.approver = ''
        node.businessPage = 'business_form'
        node.editableFields = []
        node.handlingConfigVersion = 2
        node.assignExecutor = false
      }
      const endIndex = this.nodes.findIndex(item => item.type === 'end')
      if (type === 'notify') {
        node.name = '业务提醒'
        node.notice = { enabled: true, recipientFields: [], userIds: [], roleIds: [] }
        delete node.completionNotice
        delete node.approver
        delete node.approvalMode
      }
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
      return { start: '发', approval: '审', handling: '办', notify: '知', condition: '判', end: '结' }[type] || '流'
    },
    nodeTypeName(type) {
      return { start: '发起节点', approval: '审批节点', handling: '办理节点', notify: '提醒节点', condition: '条件分支', end: '结束节点' }[type] || type
    },
    noticeTiming(type) {
      return { start: '发起成功后抄送', approval: '审批通过后抄送', handling: '办理完成后抄送', notify: '到达节点立即通知', end: '流程成功结束后抄送' }[type]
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
.handling-permission {
  margin-top: 18px;
}

.process-designer {
  display: flex;
  flex-direction: column;
  min-height: 0;
  height: 100%;
  background: #f4f6f8;
  color: #26323d;
}

.process-toolbar {
  flex-shrink: 0;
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
  flex: 1;
  min-height: 0;
  display: grid;
  grid-template-columns: minmax(0, 1fr) 300px;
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
  min-height: 0;
  overflow-y: auto;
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
