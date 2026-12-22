<template>
  <a-row :gutter="20" class="handover-participants">
    <a-col v-for="role in responsibilities" :key="role.key" :xs="24" :sm="12" :lg="6" class="participant">
      <strong class="role-label">{{ role.title }}</strong>
      <div v-for="(person, index) in role.people" :key="person.key || index" class="person-line">
        <span class="person-avatar" :class="{ 'is-empty': !person.name }" :style="person.name ? { backgroundColor: role.color } : {}" role="img" :aria-label="person.name || '尚未指定'">
          <template v-if="person.name">{{ firstCharacter(person.name) }}</template
          ><a-icon v-else type="user" />
        </span>
        <div class="person-info">
          <p>{{ person.name || person.placeholder || '尚未指定' }}<a-tag v-if="person.delegated" color="orange">代审</a-tag></p>
          <small v-for="(line, i) in person.notes" :key="i">{{ line }}</small>
        </div>
      </div>
    </a-col>
  </a-row>
</template>
<script>
import moment from 'moment'
export default {
  name: 'HandoverParticipants',
  props: { handover: { type: Object, required: true }, project: { type: Object, default: () => ({}) } },
  computed: {
    responsibilities() {
      const h = this.handover
      const reviews = (h.backofficeApprovals || []).map(task => {
        const delegated = task.audit?.operatorId && String(task.audit.operatorId) !== String(task.assigneeId)
        return {
          key: task.taskId,
          name: task.audit?.operatorName || task.assigneeName,
          delegated,
          notes: [task.taskName + ' · ' + this.decision(task) + (task.completeTime ? ' · ' + this.time(task.completeTime) : ''), ...(delegated ? ['原指定：' + task.assigneeName] : [])]
        }
      })
      const executorNotes = h.executorName ? [h.status === 'confirmed' ? (h.assignmentRequestId ? '办理已完成，已发送业务提醒' : '审批已通过，已通知办理') : (h.assignmentRequestId ? '办理中已指定，确认提交后通知' : '审批中已指定，待通过后通知办理')] : ['由审批人选择办事负责人后确定']
      if (h.executorName && h.status === 'confirmed' && h.confirmedTime) executorNotes.unshift('生效于 ' + this.time(h.confirmedTime))
      return [
        { key: 'submit', title: '提交人', color: '#7e6bc4', people: [{ name: h.submitName, placeholder: '尚未提交', notes: [h.submitTime ? '提交于 ' + this.time(h.submitTime) : '待提交交接'] }] },
        {
          key: 'project',
          title: '项目负责人',
          color: '#0c9184',
          people: [
            {
              name: h.projectManagerName || h.data?.projectManagerName || this.project.managerName,
              notes: [!h.processInstanceId && h.confirmedTime ? (h.confirmedName || '项目接收人') + ' 已确认 · ' + this.time(h.confirmedTime) : '负责项目接收与履约统筹']
            }
          ]
        },
        {
          key: 'review',
          title: h.assignmentRequestId ? '中后台办理人' : '中后台审批人',
          color: '#487bbb',
          people: reviews.length ? reviews : [{ name: '', placeholder: h.processInstanceId ? '审批记录待加载' : '未启用审批流程', notes: [h.processInstanceId ? '请查看交接审批详情' : '由项目负责人直接确认接收'] }]
        },
        { key: 'execute', title: '执行负责人', color: '#ad712e', people: [{ name: h.executorName, notes: executorNotes }] }
      ]
    }
  },
  methods: {
    firstCharacter(name) {
      return Array.from(String(name || '').trim())[0] || ''
    },
    time(value) {
      return value && moment(value).isValid() ? moment(value).format('YYYY-MM-DD HH:mm:ss') : '—'
    },
    decision(task) {
      return task.audit?.decision === 'approved'
        ? '已同意'
        : task.audit?.decision === 'rejected'
        ? '已驳回'
        : task.status === 'done'
        ? '已办理'
        : task.status === 'todo' && ['approving', 'backoffice'].includes(this.handover.status)
        ? (this.handover.assignmentRequestId ? '待办理' : '待审批')
        : '已停止'
    }
  }
}
</script>
<style scoped>
.handover-participants {
  margin: 20px 0;
  padding: 20px 0 4px;
  border-top: 1px solid #e8edf2;
}
.participant {
  margin-bottom: 16px;
}
.role-label {
  display: block;
  margin-bottom: 12px;
  font-size: 13px;
}
.person-line {
  display: flex;
  align-items: flex-start;
  gap: 10px;
}
.person-line + .person-line {
  margin-top: 12px;
}
.person-avatar {
  width: 36px;
  height: 36px;
  flex: 0 0 36px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
  color: #fff;
  font-size: 16px;
  font-weight: 500;
  line-height: 1;
  user-select: none;
}
.person-avatar.is-empty {
  background: #f0f3f6;
  color: #8a96a3;
}
.person-info {
  flex: 1;
  min-width: 0;
  overflow-wrap: anywhere;
}
.person-info p {
  margin: 0 0 4px;
  font-size: 13px;
  line-height: 20px;
}
.person-info small {
  display: block;
  color: #7b8190;
  font-size: 12px;
  line-height: 1.7;
}
</style>
