<template>
  <div><pending-workflow :record="todoItem" />
    <template v-if="isApplication && !todoItem.approvalInbox">
      <a-descriptions :title="todoItem.nodeType === 'notify' ? '业务提醒' : '申请信息'" bordered :column="{ xs: 1, sm: 2 }" size="small" class="approval-summary">
        <a-descriptions-item label="申请事项" :span="2">{{ detailRow.title || todoItem.processName || '—' }}</a-descriptions-item>
        <a-descriptions-item label="发起人">{{ todoItem.applyUserName || '—' }}</a-descriptions-item>
        <a-descriptions-item label="推送时间">{{ pushTime }}</a-descriptions-item>
        <a-descriptions-item label="当前节点" :span="2">{{ todoItem.taskName || '—' }}</a-descriptions-item>
      </a-descriptions>
      <a-alert v-if="todoItem.businessType === 'workflowAction'" type="info" show-icon message="以下为本次提交时保存的申请内容，后续修改按钮配置不会改变本次申请。" class="approval-snapshot-hint" />
    </template>
    <workflow-handling-form v-if="todoItem.nodeType === 'handling' && todoItem.businessPage === 'business_form'" :task="todoItem" :row="detailRow" :detail-comp-name="detailCompName" :readonly="isOnlyShowProcess" @changed="handleGetList" @close="handleClose" />
    <component v-else :is="detailCompName" :row="detailRow" :formId="formId" :formKey="formKey" :todo-item="todoItem" :readonly="isOnlyShowProcess" @approval-fields-change="handleApprovalFieldsChange" @changed="handleGetList" @close="handleClose" />
    <a-space v-if="todoItem.nodeType === 'execution' && todoItem.canCompleteExecution" class="approval-summary"><a-button type="primary" :loading="executionCompleting" @click="completeExecution">确认本次办理完成</a-button><a-button :disabled="executionCompleting" @click="handleClose">取消</a-button></a-space>
    <a-descriptions v-for="(record,index) in todoItem.handlingHistory || []" :key="'handling-' + index" :title="record.taskName + ' · ' + record.assigneeName" bordered :column="1" size="small" class="approval-summary"><a-descriptions-item label="办理时间">{{ record.completeTime }}</a-descriptions-item><a-descriptions-item v-for="field in record.fields" :key="field.label" :label="field.label"><span style="white-space:pre-wrap">{{ field.value }}</span></a-descriptions-item></a-descriptions>
    <template v-if="!['crmRisk', 'crmContractApproval', 'crmCustomerFollowup', 'crmOpportunityFollowup'].includes(todoItem.businessType)">
      <a-divider>{{ isOnlyShowProcess || todoItem.nodeType === 'handling' || todoItem.nodeType === 'notify' ? '流程记录' : '流程记录与审批' }}</a-divider>
      <view-verify :isOnlyShowProcess="isOnlyShowProcess" :isShowReApply="false" :todoItem="todoItem" :approval-fields="approvalFields" :allowDelegate="!(todoItem.businessType === 'workflowAction' && detailRow.contractId)" @getList="handleGetList" @delegateTask="handleDelegateTask" @close="handleClose" />
    </template>
  </div>
</template>

<script>
import moment from 'moment'
import { approvalPayload } from '/src/utils/workflowApproval.js'
import ViewVerify from '/src/components/Activiti/ViewVerify/index.vue'
import UserSelect from '/src/components/Activiti/UserSelect'
import LowCodeTodoDetail from '/src/views/lowCode/todoDetail.vue'
import WorkflowActionTodoDetail from '/src/views/workflow/todoDetail.vue'
import CrmTodoDetail from '/src/views/eos/crm/contract/modules/CrmTodoDetail.vue'
import WorkflowHandlingForm from '/src/views/workflow/HandlingForm.vue'
import request from '/src/utils/axios/request.js'

export default {
  props: {
    // 待办项
    todoItem: {
      type: Object,
      default: () => {}
    },
    // 是否只展示流程
    isOnlyShowProcess: {
      type: Boolean,
      default: false
    },
    detailCompName: {
      type: String,
      required: true
    },
    row: {
      type: Object,
      default: () => {}
    },
    formId: {
      type: Number,
      default: null
    },
    formKey: {
      type: String,
      default: null
    }
  },
  components: {
    ViewVerify,
    LowCodeTodoDetail,
    WorkflowActionTodoDetail,
    WorkflowHandlingForm,
    CrmTodoDetail
  },
  data() { return { approvalFields: {}, executionCompleting: false } },
  computed: {
    isApplication() {
      return ['workflowAction', 'lowcode'].includes(this.todoItem.businessType)
    },
    detailRow() {
      return this.isApplication ? approvalPayload(this.todoItem, this.row) : this.row
    },
    pushTime() {
      const time = this.todoItem.createTime ? moment(this.todoItem.createTime) : null
      return time && time.isValid() ? time.format('YYYY-MM-DD HH:mm:ss') : '—'
    }
  },
  methods: {
    async completeExecution() { if (this.executionCompleting) return; this.executionCompleting = true; try { await request({ url: `/workflow/executions/${this.todoItem.executionTodoId}/complete`, method: 'post' }); this.$message.success('本次办理已完成，项目状态保持不变'); this.handleGetList(); this.handleClose() } catch (error) { this.$message.error(error.message || '提交失败') } finally { this.executionCompleting = false } },
    handleApprovalFieldsChange(fields) { this.approvalFields = { ...fields } },
    handleGetList() {
      this.$emit('getList')
    },
    handleDelegateTask() {
      this.handleViewUserList()
    },
    handleClose() {
      this.$emit('close')
    },
    handleViewUserList() {
      this.$createAntdDrawer({
        stopPropagation: true,
        drawerProps: {
          title: '选择转办的人员',
          width: '50%',
          maskClosable: true
        },
        content: {
          template: UserSelect,
          props: {
            taskId: this.todoItem.taskId,
            dataId: this.todoItem.formId,
            businessType: this.todoItem.businessType
          },
          on: {
            getList: () => {
              this.$emit('getList')
              this.$emit('close')
              this.$emit('ok')
            }
            // 注意，这里的close事件内部组件传递不出来
            // close: () => {}
          }
        }
      })
    }
  }
}
</script>

<style scoped>
.approval-summary { margin-bottom: 16px; }
.approval-snapshot-hint { margin-bottom: 16px; }
</style>
