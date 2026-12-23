import { handoverRequest } from '/src/api/eos/delivery/index.js'

export async function confirmProjectRecordDeletion(vm, path, reload) {
  const { data: plan } = await handoverRequest(path + '/deletion-preview')
  const related = (plan.references || []).map(row => `${row.table}（${row.count}条）`).join('、')
  vm.$antdconfirm({
    title: plan.mode === 'physical' ? '确认永久删除这条记录？' : '确认删除并保留业务历史？',
    content: plan.mode === 'physical' ? '该记录没有关联业务及审批历史，删除后无法恢复。' : `记录将从日常列表隐藏，审批及关联业务历史保留。${related ? '关联记录：' + related : '已有流程历史。'}`,
    okText: '确认删除',
    okType: 'danger',
    onOk: async () => {
      await handoverRequest(path + '/remove', 'post', { revision: plan.revision, mode: plan.mode })
      vm.$message.success(plan.mode === 'physical' ? '已永久删除' : '已删除，业务历史已保留')
      await reload()
    }
  })
}
