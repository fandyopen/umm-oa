<template>
  <div class="project-row-actions">
    <a-button v-if="menu.primary" size="small" type="primary" :loading="opening" @click.stop="run(menu.primary)">{{ menu.primary.label }}</a-button>
    <a-dropdown v-if="menu.more.length" :trigger="['click']" placement="bottomRight">
      <button type="button" class="project-more" aria-haspopup="menu" @click.stop>更多 <a-icon type="down" /></button>
      <a-menu slot="overlay" @click="select">
        <a-menu-item v-for="item in menu.more" :key="item.key">
          <span :class="{ 'project-danger': item.danger }">{{ item.label }}</span>
        </a-menu-item>
      </a-menu>
    </a-dropdown>
    <span v-if="!menu.primary && !menu.more.length">—</span>
  </div>
</template>

<script>
import request from '/src/utils/axios/request.js'
import { projectRowActions } from '../projectRowActions.js'

export default {
  name: 'ProjectRowActions',
  props: {
    row: { type: Object, required: true },
    personal: Boolean,
    expanded: Boolean,
    operations: { type: Array, default: () => [] }
  },
  data: () => ({ opening: false }),
  computed: {
    menu() {
      return projectRowActions(this.row, {
        userId: this.$store.getters.userInfo?.userId, personal: this.personal,
        expanded: this.expanded, operations: this.operations
      })
    }
  },
  methods: {
    select({ key }) { this.run(this.menu.more.find(item => item.key === key)) },
    async run(item) {
      if (!item || this.opening) return
      if (item.tab) return this.$emit('open', item.tab, item.intent)
      if (!item.taskId && !item.todoId) return this.$emit('action', item.key)
      this.opening = true
      try {
        const execution = !!item.todoId
        const { data: task } = await request(execution
          ? { url: '/workflow/executions/' + item.todoId, method: 'get' }
          : { url: '/workflow/projects/' + this.row.id + '/pending-task', method: 'get', params: { taskId: item.taskId } })
        if (execution ? !task?.canCompleteExecution : !task?.canHandle && !task?.canApprove)
          throw new Error('当前任务已变化，正在刷新项目列表')
        const { default: BusDetail } = await import('/src/views/eos/todoItem/todo/busDetail.vue')
        this.$createAntdDrawer({
          stopPropagation: true,
          drawerProps: { title: execution ? '项目执行' : task.canHandle ? '项目办理' : '项目审批', width: 'min(1200px,96vw)' },
          content: {
            template: BusDetail,
            props: { todoItem: task, row: task.form || {}, detailCompName: 'WorkflowActionTodoDetail', isOnlyShowProcess: execution },
            on: { getList: () => this.$emit('changed') }
          }
        })
      } catch (error) {
        if (!error.notified) this.$message.error(error.message || '待办加载失败，请重试')
        this.$emit('changed')
      } finally {
        this.opening = false
      }
    }
  }
}
</script>

<style>
/* Keep the header and each body cell in the same table, including expandable personal rows. */
.project-action-table .ant-table-body { overflow-x: auto; }
.project-action-table .ant-table-thead > tr > th.project-actions-cell,
.project-action-table .ant-table-tbody > tr > td.project-actions-cell {
  position: sticky;
  right: 0;
  z-index: 2;
  min-width: 172px;
  width: 172px;
  padding: 10px 8px;
  white-space: nowrap;
  box-shadow: -5px 0 8px -6px rgba(21, 58, 76, .28);
  border-left: 1px solid var(--umm-border, #e7ebee);
}
.project-action-table .ant-table-tbody > tr > td.project-actions-cell { background: var(--umm-card-bg, #fff); }
.project-action-table .ant-table-thead > tr > th.project-actions-cell { background: var(--umm-primary-soft, #eaf8f6); }
.project-row-actions { display: flex; align-items: center; justify-content: center; gap: 10px; }
.project-row-actions .project-more { padding: 2px 0; background: none; color: var(--umm-link, #08796f); cursor: pointer; border: none; white-space: nowrap; }
.project-row-actions .project-more .anticon { font-size: 10px; }
.project-danger { color: #d4380d; }
@media (max-width: 680px) {
  .project-action-table .ant-table-thead > tr > th.project-actions-cell,
  .project-action-table .ant-table-tbody > tr > td.project-actions-cell { min-width: 116px; width: 116px; }
  .project-row-actions { flex-direction: column; gap: 4px; }
}
</style>
